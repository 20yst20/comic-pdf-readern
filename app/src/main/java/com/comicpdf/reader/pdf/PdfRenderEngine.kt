package com.comicpdf.reader.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.comicpdf.reader.model.CropStrength
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 线程安全的 PDF 渲染与缓存引擎：
 * - 使用 Mutex 串行化 PdfRenderer 操作（Android PdfRenderer 要求同时仅打开一页）
 * - 自动限制超大长图分辨率，防止 OOM 和 GPU 纹理超限崩溃
 * - 集成自动裁白边 + LRU 内存缓存
 */
class PdfRenderEngine {

    private val renderMutex = Mutex()
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var openedUri: String? = null

    @Volatile
    var pageCount: Int = 0
        private set

    private val bitmapCache: LruCache<String, Bitmap> = createMemoryCache()

    private fun createMemoryCache(): LruCache<String, Bitmap> {
        val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        // 使用约 1/4 堆内存，上限 128 MB，保证多页流畅滑动不 OOM
        val cacheSizeKb = min(maxMemoryKb / 4, 128 * 1024).coerceAtLeast(16 * 1024)
        return object : LruCache<String, Bitmap>(cacheSizeKb) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                return value.allocationByteCount / 1024
            }
        }
    }

    suspend fun open(context: Context, uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            try {
                if (openedUri == uri.toString() && renderer != null) {
                    return@withLock Result.success(pageCount)
                }
                closeInternal()
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: return@withLock Result.failure(IllegalStateException("无法打开 PDF 文件，请检查文件是否已被移动或删除"))
                val pdfRenderer = PdfRenderer(pfd)
                fileDescriptor = pfd
                renderer = pdfRenderer
                openedUri = uri.toString()
                pageCount = pdfRenderer.pageCount
                bitmapCache.evictAll()
                Result.success(pageCount)
            } catch (e: SecurityException) {
                closeInternal()
                Result.failure(IllegalStateException("没有权限读取该 PDF，请重新从书架导入", e))
            } catch (e: Exception) {
                closeInternal()
                Result.failure(e)
            }
        }
    }

    fun getCachedPage(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCrop: Boolean,
        cropStrength: CropStrength,
        tightVertical: Boolean
    ): Bitmap? {
        val key = cacheKey(pageIndex, targetWidthPx, autoCrop, cropStrength, tightVertical)
        val bmp = bitmapCache.get(key)
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCrop: Boolean,
        cropStrength: CropStrength,
        tightVertical: Boolean
    ): Bitmap? = withContext(Dispatchers.IO) {
        val key = cacheKey(pageIndex, targetWidthPx, autoCrop, cropStrength, tightVertical)
        bitmapCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        val renderResult = renderMutex.withLock {
            // 双重检查缓存
            bitmapCache.get(key)?.let { cached ->
                if (!cached.isRecycled) return@withLock (cached to true)
            }
            val currentRenderer = renderer ?: return@withLock null
            if (pageIndex !in 0 until currentRenderer.pageCount) return@withLock null

            currentRenderer.openPage(pageIndex).use { page ->
                val pdfWidth = page.width.coerceAtLeast(1)
                val pdfHeight = page.height.coerceAtLeast(1)
                val aspect = pdfHeight.toFloat() / pdfWidth.toFloat()

                // 限制最大宽高，防止超长条漫 PDF 触发 OpenGL 纹理上限崩溃
                val safeTargetWidth = targetWidthPx.coerceIn(480, 2200)
                var renderW = safeTargetWidth
                var renderH = (renderW * aspect).roundToInt().coerceAtLeast(1)

                val maxDim = 4096
                if (renderH > maxDim) {
                    val downScale = maxDim.toFloat() / renderH.toFloat()
                    renderH = maxDim
                    renderW = (renderW * downScale).roundToInt().coerceAtLeast(360)
                }

                // 限制总像素在 1000 万像素以内，保证低内存手机也流畅
                val maxPixels = 10_000_000L
                val totalPixels = renderW.toLong() * renderH.toLong()
                if (totalPixels > maxPixels) {
                    val scale = kotlin.math.sqrt(maxPixels.toDouble() / totalPixels.toDouble())
                    renderW = (renderW * scale).roundToInt().coerceAtLeast(360)
                    renderH = (renderH * scale).roundToInt().coerceAtLeast(360)
                }

                val bmp = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp to false
            }
        } ?: return@withContext null

        val (rawBitmap, fromCache) = renderResult
        if (fromCache) {
            return@withContext rawBitmap
        }

        val finalBitmap = if (autoCrop) {
            MarginCropper.cropWhiteMargins(
                source = rawBitmap,
                threshold = cropStrength.threshold,
                keepTightVertical = tightVertical
            )
        } else {
            rawBitmap
        }

        bitmapCache.put(key, finalBitmap)
        finalBitmap
    }

    suspend fun getPageRawAspectRatio(pageIndex: Int): Float? = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            val currentRenderer = renderer ?: return@withLock null
            if (pageIndex !in 0 until currentRenderer.pageCount) return@withLock null
            currentRenderer.openPage(pageIndex).use { page ->
                val w = page.width.coerceAtLeast(1)
                val h = page.height.coerceAtLeast(1)
                h.toFloat() / w.toFloat()
            }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            closeInternal()
        }
    }

    private fun closeInternal() {
        bitmapCache.evictAll()
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        renderer = null
        fileDescriptor = null
        openedUri = null
        pageCount = 0
    }

    private fun cacheKey(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCrop: Boolean,
        cropStrength: CropStrength,
        tightVertical: Boolean
    ): String {
        return "$pageIndex:$targetWidthPx:$autoCrop:${cropStrength.threshold}:$tightVertical"
    }

    companion object {
        /**
         * 导入 PDF 时快速读取页数并生成裁切后的封面缩略图（不占用阅读器实例）
         */
        suspend fun extractPageCountAndCover(
            context: Context,
            uri: Uri,
            coverFile: File
        ): Pair<Int, String?> = withContext(Dispatchers.IO) {
            var pfd: ParcelFileDescriptor? = null
            var pdfRenderer: PdfRenderer? = null
            try {
                pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext (0 to null)
                pdfRenderer = PdfRenderer(pfd)
                val count = pdfRenderer.pageCount
                var savedCoverPath: String? = null
                if (count > 0) {
                    pdfRenderer.openPage(0).use { page ->
                        val w = page.width.coerceAtLeast(1)
                        val h = page.height.coerceAtLeast(1)
                        val thumbW = 420
                        val thumbH = ((thumbW.toFloat() * h / w).roundToInt()).coerceIn(200, 900)
                        val raw = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.ARGB_8888)
                        raw.eraseColor(Color.WHITE)
                        page.render(raw, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val cropped = MarginCropper.cropWhiteMargins(
                            source = raw,
                            threshold = CropStrength.STANDARD.threshold,
                            keepTightVertical = false
                        )
                        coverFile.parentFile?.mkdirs()
                        FileOutputStream(coverFile).use { fos ->
                            cropped.compress(Bitmap.CompressFormat.JPEG, 85, fos)
                        }
                        if (!cropped.isRecycled) cropped.recycle()
                        savedCoverPath = coverFile.absolutePath
                    }
                }
                count to savedCoverPath
            } catch (_: Exception) {
                0 to null
            } finally {
                try {
                    pdfRenderer?.close()
                } catch (_: Exception) {
                }
                try {
                    pfd?.close()
                } catch (_: Exception) {
                }
            }
        }
    }
}

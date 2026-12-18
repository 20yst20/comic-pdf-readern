package com.comicpdf.reader.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.comicpdf.reader.model.ComicBook
import com.comicpdf.reader.model.CropStrength
import com.comicpdf.reader.model.ReaderSettings
import com.comicpdf.reader.model.ReadingMode
import com.comicpdf.reader.model.SortOrder
import com.comicpdf.reader.pdf.PdfRenderEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 书架数据与设置仓库：
 * - 零第三方数据库依赖，使用原子写入 JSON 持久化书架记录（不复制原 PDF，省手机空间）
 * - 使用 SAF 持久化权限支持单文件/多文件/整个文件夹批量导入
 */
class ComicRepository(private val appContext: Context) {

    private val ioMutex = Mutex()
    private val libraryFile = File(appContext.filesDir, "comic_library.json")
    private val coversDir = File(appContext.filesDir, "covers")
    private val prefs = appContext.getSharedPreferences("comic_pdf_settings", Context.MODE_PRIVATE)

    private val _books = MutableStateFlow<List<ComicBook>>(emptyList())
    val books: StateFlow<List<ComicBook>> = _books.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    suspend fun loadLibrary() = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val loaded = readBooksFromDisk()
            _books.value = loaded
        }
    }

    fun updateSettings(transform: (ReaderSettings) -> ReaderSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        saveSettings(updated)
    }

    /**
     * 导入一个或多个 PDF 文件（返回成功新增的数量）
     */
    suspend fun importPdfUris(
        uris: List<Uri>,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Int = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext 0
        var addedCount = 0
        val existingUris = _books.value.map { it.uriString }.toMutableSet()
        val newBooks = mutableListOf<ComicBook>()

        uris.forEachIndexed { index, uri ->
            onProgress?.invoke(index + 1, uris.size)
            val uriStr = uri.toString()
            if (uriStr in existingUris) return@forEachIndexed

            takePersistableReadPermission(uri)
            val (displayName, sizeBytes) = queryFileMeta(uri)
            val cleanTitle = displayName
                .removeSuffix(".pdf")
                .removeSuffix(".PDF")
                .ifBlank { "未命名漫画" }

            val id = UUID.randomUUID().toString()
            val coverFile = File(coversDir, "$id.jpg")
            val (pageCount, coverPath) = PdfRenderEngine.extractPageCountAndCover(
                context = appContext,
                uri = uri,
                coverFile = coverFile
            )
            if (pageCount <= 0) return@forEachIndexed

            val book = ComicBook(
                id = id,
                title = cleanTitle,
                uriString = uriStr,
                pageCount = pageCount,
                lastPage = 0,
                addedAt = System.currentTimeMillis() + index,
                lastReadAt = 0L,
                fileSizeBytes = sizeBytes,
                coverPath = coverPath
            )
            newBooks.add(book)
            existingUris.add(uriStr)
            addedCount++
        }

        if (newBooks.isNotEmpty()) {
            ioMutex.withLock {
                val merged = newBooks + _books.value
                _books.value = merged
                writeBooksToDisk(merged)
            }
        }
        addedCount
    }

    /**
     * 扫描并导入所选文件夹下的全部 PDF 文件（支持最多 3 层子目录）
     */
    suspend fun importFolderUri(
        treeUri: Uri,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Int = withContext(Dispatchers.IO) {
        takePersistableReadPermission(treeUri)
        val root = DocumentFile.fromTreeUri(appContext, treeUri) ?: return@withContext 0
        val pdfUris = mutableListOf<Pair<String, Uri>>()

        fun collectPdfs(dir: DocumentFile, depth: Int) {
            if (depth > 3) return
            val children = dir.listFiles()
            for (doc in children) {
                if (doc.isDirectory) {
                    collectPdfs(doc, depth + 1)
                } else if (doc.isFile) {
                    val name = doc.name.orEmpty()
                    val isPdf = doc.type == "application/pdf" || name.endsWith(".pdf", ignoreCase = true)
                    if (isPdf) {
                        pdfUris.add(name to doc.uri)
                    }
                }
            }
        }

        collectPdfs(root, 0)
        // 按文件名自然排序导入
        val sortedUris = pdfUris
            .sortedWith(compareBy { naturalSortKey(it.first) })
            .map { it.second }

        importPdfUris(sortedUris, onProgress)
    }

    /**
     * 从外部应用（如文件管理器/微信/QQ）直接打开 PDF 时，查找或创建临时/书架记录
     */
    suspend fun resolveExternalPdf(uri: Uri): ComicBook? = withContext(Dispatchers.IO) {
        val uriStr = uri.toString()
        _books.value.find { it.uriString == uriStr }?.let { return@withContext it }

        val persisted = takePersistableReadPermission(uri)
        val (displayName, sizeBytes) = queryFileMeta(uri)
        val cleanTitle = displayName
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .ifBlank { "外部漫画 PDF" }

        val id = UUID.randomUUID().toString()
        val coverFile = File(coversDir, "$id.jpg")
        val (pageCount, coverPath) = PdfRenderEngine.extractPageCountAndCover(
            context = appContext,
            uri = uri,
            coverFile = coverFile
        )
        if (pageCount <= 0) return@withContext null

        val book = ComicBook(
            id = id,
            title = cleanTitle,
            uriString = uriStr,
            pageCount = pageCount,
            lastPage = 0,
            addedAt = System.currentTimeMillis(),
            lastReadAt = System.currentTimeMillis(),
            fileSizeBytes = sizeBytes,
            coverPath = coverPath
        )

        // 仅当系统允许持久化访问时自动加入书架，否则作为本次会话直接阅读
        if (persisted) {
            ioMutex.withLock {
                val merged = listOf(book) + _books.value
                _books.value = merged
                writeBooksToDisk(merged)
            }
        }
        book
    }

    suspend fun updateReadingProgress(bookId: String, pageIndex: Int) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val current = _books.value
            val index = current.indexOfFirst { it.id == bookId }
            if (index == -1) return@withLock
            val target = current[index]
            val clamped = pageIndex.coerceIn(0, (target.pageCount - 1).coerceAtLeast(0))
            val updated = target.copy(
                lastPage = clamped,
                lastReadAt = System.currentTimeMillis()
            )
            val newList = current.toMutableList().apply { set(index, updated) }
            _books.value = newList
            writeBooksToDisk(newList)
        }
    }

    suspend fun updateBookReaderConfig(
        bookId: String,
        readingMode: ReadingMode?,
        autoCrop: Boolean?
    ) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val current = _books.value
            val index = current.indexOfFirst { it.id == bookId }
            if (index == -1) return@withLock
            val updated = current[index].copy(
                readingMode = readingMode,
                autoCrop = autoCrop
            )
            val newList = current.toMutableList().apply { set(index, updated) }
            _books.value = newList
            writeBooksToDisk(newList)
        }
    }

    suspend fun resetProgress(bookId: String) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val current = _books.value
            val index = current.indexOfFirst { it.id == bookId }
            if (index == -1) return@withLock
            val updated = current[index].copy(lastPage = 0, lastReadAt = 0L)
            val newList = current.toMutableList().apply { set(index, updated) }
            _books.value = newList
            writeBooksToDisk(newList)
        }
    }

    suspend fun removeBook(bookId: String) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val target = _books.value.find { it.id == bookId }
            target?.coverPath?.let { path ->
                try {
                    File(path).delete()
                } catch (_: Exception) {
                }
            }
            val remaining = _books.value.filterNot { it.id == bookId }
            _books.value = remaining
            writeBooksToDisk(remaining)
        }
    }

    private fun takePersistableReadPermission(uri: Uri): Boolean {
        return try {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun queryFileMeta(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "未命名漫画"
        var size = 0L
        try {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return name to size
    }

    private fun naturalSortKey(input: String): String {
        return input.lowercase().replace(Regex("\\d+")) { match ->
            match.value.padStart(10, '0')
        }
    }

    private fun readBooksFromDisk(): List<ComicBook> {
        if (!libraryFile.exists()) return emptyList()
        return try {
            val text = libraryFile.readText(Charsets.UTF_8)
            val arr = JSONArray(text)
            val list = ArrayList<ComicBook>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val modeStr = obj.optString("readingMode", "")
                val mode = ReadingMode.entries.find { it.name == modeStr }
                val autoCrop = if (obj.has("autoCrop") && !obj.isNull("autoCrop")) {
                    obj.getBoolean("autoCrop")
                } else {
                    null
                }
                val coverPath = obj.optString("coverPath", "").takeIf { it.isNotBlank() }
                list.add(
                    ComicBook(
                        id = obj.getString("id"),
                        title = obj.getString("title"),
                        uriString = obj.getString("uriString"),
                        pageCount = obj.optInt("pageCount", 1).coerceAtLeast(1),
                        lastPage = obj.optInt("lastPage", 0).coerceAtLeast(0),
                        readingMode = mode,
                        autoCrop = autoCrop,
                        addedAt = obj.optLong("addedAt", 0L),
                        lastReadAt = obj.optLong("lastReadAt", 0L),
                        fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                        coverPath = coverPath
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeBooksToDisk(books: List<ComicBook>) {
        try {
            val arr = JSONArray()
            for (book in books) {
                val obj = JSONObject().apply {
                    put("id", book.id)
                    put("title", book.title)
                    put("uriString", book.uriString)
                    put("pageCount", book.pageCount)
                    put("lastPage", book.lastPage)
                    if (book.readingMode != null) put("readingMode", book.readingMode.name)
                    if (book.autoCrop != null) put("autoCrop", book.autoCrop)
                    put("addedAt", book.addedAt)
                    put("lastReadAt", book.lastReadAt)
                    put("fileSizeBytes", book.fileSizeBytes)
                    if (book.coverPath != null) put("coverPath", book.coverPath)
                }
                arr.put(obj)
            }
            val tmpFile = File(appContext.filesDir, "comic_library.json.tmp")
            tmpFile.writeText(arr.toString(), Charsets.UTF_8)
            if (libraryFile.exists()) libraryFile.delete()
            tmpFile.renameTo(libraryFile)
        } catch (_: Exception) {
        }
    }

    private fun loadSettings(): ReaderSettings {
        val modeName = prefs.getString("defaultReadingMode", ReadingMode.WEBTOON.name)
        val strengthName = prefs.getString("cropStrength", CropStrength.STANDARD.name)
        val sortName = prefs.getString("sortOrder", SortOrder.RECENT_READ.name)
        return ReaderSettings(
            defaultReadingMode = ReadingMode.entries.find { it.name == modeName } ?: ReadingMode.WEBTOON,
            autoCropMargins = prefs.getBoolean("autoCropMargins", true),
            cropStrength = CropStrength.entries.find { it.name == strengthName } ?: CropStrength.STANDARD,
            webtoonSeamless = prefs.getBoolean("webtoonSeamless", true),
            highQualityRender = prefs.getBoolean("highQualityRender", true),
            volumeKeyPaging = prefs.getBoolean("volumeKeyPaging", true),
            keepScreenOn = prefs.getBoolean("keepScreenOn", true),
            sortOrder = SortOrder.entries.find { it.name == sortName } ?: SortOrder.RECENT_READ
        )
    }

    private fun saveSettings(settings: ReaderSettings) {
        prefs.edit()
            .putString("defaultReadingMode", settings.defaultReadingMode.name)
            .putBoolean("autoCropMargins", settings.autoCropMargins)
            .putString("cropStrength", settings.cropStrength.name)
            .putBoolean("webtoonSeamless", settings.webtoonSeamless)
            .putBoolean("highQualityRender", settings.highQualityRender)
            .putBoolean("volumeKeyPaging", settings.volumeKeyPaging)
            .putBoolean("keepScreenOn", settings.keepScreenOn)
            .putString("sortOrder", settings.sortOrder.name)
            .apply()
    }
}

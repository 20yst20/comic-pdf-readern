package com.comicpdf.reader.pdf

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * 智能自动裁白边引擎：
 * 针对漫画/条漫扫描版 PDF，快速扫描四边空白像素并裁切多余白边，
 * 同时具备安全阈值保护，避免把纯白页、过渡页或居中标题文字过度放大。
 */
object MarginCropper {

    /**
     * 对渲染后的页面 Bitmap 执行自动裁白边。
     * 若裁切后生成新 Bitmap，会自动回收原 Bitmap（仅当返回新对象时）。
     *
     * @param source 原始渲染页面
     * @param threshold 判定白边像素的 RGB 阈值（越低越激进，默认 242）
     * @param keepTightVertical 条漫模式可保持极窄上下留白以实现无缝衔接
     */
    fun cropWhiteMargins(
        source: Bitmap,
        threshold: Int = 242,
        keepTightVertical: Boolean = true
    ): Bitmap {
        val width = source.width
        val height = source.height
        if (width < 32 || height < 32) return source

        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        // 采样步长：兼顾高精度与毫秒级速度
        val xStep = if (width >= 900) 2 else 1
        val yStep = if (height >= 900) 2 else 1

        // 抗扫描噪点：单行/单列至少出现若干非白像素才视为有效画面
        val minRowHits = max(2, (width / xStep) / 280)
        val minColHits = max(2, (height / yStep) / 280)

        var top = 0
        var foundTop = false
        var y = 0
        while (y < height) {
            if (rowHasContent(pixels, width, y, xStep, threshold, minRowHits)) {
                top = y
                foundTop = true
                break
            }
            y += yStep
        }
        if (!foundTop) {
            // 整页空白，直接返回原图
            return source
        }

        var bottom = height - 1
        y = height - 1
        while (y >= top) {
            if (rowHasContent(pixels, width, y, xStep, threshold, minRowHits)) {
                bottom = y
                break
            }
            y -= yStep
        }

        var left = 0
        var x = 0
        while (x < width) {
            if (colHasContent(pixels, width, x, top, bottom, yStep, threshold, minColHits)) {
                left = x
                break
            }
            x += xStep
        }

        var right = width - 1
        x = width - 1
        while (x >= left) {
            if (colHasContent(pixels, width, x, top, bottom, yStep, threshold, minColHits)) {
                right = x
                break
            }
            x -= xStep
        }

        // 安全留白像素，防止贴边切到漫画边框线
        val padX = (width * 0.005f).toInt().coerceIn(2, 8)
        val padY = if (keepTightVertical) {
            (height * 0.002f).toInt().coerceIn(0, 3)
        } else {
            (height * 0.005f).toInt().coerceIn(2, 8)
        }

        var cropLeft = max(0, left - padX)
        var cropRight = min(width - 1, right + padX)
        var cropTop = max(0, top - padY)
        var cropBottom = min(height - 1, bottom + padY)

        var cropW = cropRight - cropLeft + 1
        var cropH = cropBottom - cropTop + 1

        // 保护策略：如果横向有效区域过窄（如居中章节小标题），保留原宽度避免异常放大
        if (cropW < width * 0.35f) {
            cropLeft = 0
            cropRight = width - 1
            cropW = width
        }

        // 保护策略：如果纵向有效区域极小（<8%），保留原高度
        if (cropH < height * 0.08f) {
            cropTop = 0
            cropBottom = height - 1
            cropH = height
        }

        // 如果四边基本没有白边（裁掉不足 1.5%），直接复用原图减少内存分配
        if (cropW >= width * 0.985f && cropH >= height * 0.985f) {
            return source
        }

        if (cropW <= 0 || cropH <= 0 || (cropW == width && cropH == height)) {
            return source
        }

        val cropped = Bitmap.createBitmap(source, cropLeft, cropTop, cropW, cropH)
        if (cropped !== source) {
            source.recycle()
        }
        return cropped
    }

    private fun rowHasContent(
        pixels: IntArray,
        width: Int,
        row: Int,
        xStep: Int,
        threshold: Int,
        minHits: Int
    ): Boolean {
        val offset = row * width
        var hits = 0
        var x = 0
        while (x < width) {
            if (isContentPixel(pixels[offset + x], threshold)) {
                hits++
                if (hits >= minHits) return true
            }
            x += xStep
        }
        return false
    }

    private fun colHasContent(
        pixels: IntArray,
        width: Int,
        col: Int,
        top: Int,
        bottom: Int,
        yStep: Int,
        threshold: Int,
        minHits: Int
    ): Boolean {
        var hits = 0
        var y = top
        while (y <= bottom) {
            if (isContentPixel(pixels[y * width + col], threshold)) {
                hits++
                if (hits >= minHits) return true
            }
            y += yStep
        }
        return false
    }

    private fun isContentPixel(pixel: Int, threshold: Int): Boolean {
        val r = (pixel ushr 16) and 0xFF
        val g = (pixel ushr 8) and 0xFF
        val b = pixel and 0xFF
        return r < threshold || g < threshold || b < threshold
    }
}

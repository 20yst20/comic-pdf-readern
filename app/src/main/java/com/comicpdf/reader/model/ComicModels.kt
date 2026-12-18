package com.comicpdf.reader.model

enum class ReadingMode(val label: String) {
    WEBTOON("条漫滚动"),
    MANGA_RTL("日漫(右→左)"),
    PAGE_LTR("普通(左→右)")
}

enum class CropStrength(val label: String, val threshold: Int) {
    STANDARD("标准裁边", 242),
    STRONG("强力裁边", 226)
}

enum class SortOrder(val label: String) {
    RECENT_READ("最近阅读"),
    RECENT_ADDED("最近导入"),
    TITLE_ASC("名称排序")
}

data class ComicBook(
    val id: String,
    val title: String,
    val uriString: String,
    val pageCount: Int,
    val lastPage: Int = 0,
    val readingMode: ReadingMode? = null,
    val autoCrop: Boolean? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val coverPath: String? = null
) {
    val progressFraction: Float
        get() = if (pageCount <= 1) 0f else ((lastPage + 1).toFloat() / pageCount.toFloat()).coerceIn(0f, 1f)
}

data class ReaderSettings(
    val defaultReadingMode: ReadingMode = ReadingMode.WEBTOON,
    val autoCropMargins: Boolean = true,
    val cropStrength: CropStrength = CropStrength.STANDARD,
    val webtoonSeamless: Boolean = true,
    val highQualityRender: Boolean = true,
    val volumeKeyPaging: Boolean = true,
    val keepScreenOn: Boolean = true,
    val sortOrder: SortOrder = SortOrder.RECENT_READ
)

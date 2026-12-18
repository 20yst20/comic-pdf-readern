package com.comicpdf.reader.ui.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.comicpdf.reader.model.CropStrength
import com.comicpdf.reader.pdf.PdfRenderEngine
import com.comicpdf.reader.ui.theme.ComicAccent
import com.comicpdf.reader.ui.theme.ComicTextSecondary
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 条漫（上下连续滚动）阅读器：
 * - 支持无缝拼接（默认 0dp 间距）+ 自动裁白边，还原原生条漫观感
 * - 后台预加载相邻页，避免滑动闪白
 * - 支持双指缩放、双击放大/还原、点击上下翻屏、音量键翻屏
 */
@Composable
fun WebtoonReader(
    bookId: String,
    engine: PdfRenderEngine,
    pageCount: Int,
    initialPage: Int,
    autoCrop: Boolean,
    cropStrength: CropStrength,
    seamless: Boolean,
    highQuality: Boolean,
    jumpToPageTrigger: Pair<Int, Int>?,
    volumeKeyEvents: SharedFlow<Int>,
    onCurrentPageChanged: (Int) -> Unit,
    onToggleControls: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0)))

    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val targetWidthPx = remember(screenWidthPx, highQuality) {
        val factor = if (highQuality) 1.35f else 1.0f
        (screenWidthPx * factor).roundToInt().coerceIn(720, 2100)
    }

    // 记录每页渲染（含裁边）后的宽高比（width / height），避免回滑时跳动
    val widthOverHeightRatios = remember(bookId, autoCrop, cropStrength) {
        mutableStateMapOf<Int, Float>()
    }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    // 响应进度条跳页
    LaunchedEffect(jumpToPageTrigger) {
        jumpToPageTrigger?.let { (_, targetPage) ->
            val safePage = targetPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            listState.scrollToItem(safePage)
        }
    }

    // 监听当前可见页码并触发邻页预加载
    LaunchedEffect(listState, pageCount, autoCrop, cropStrength, targetWidthPx) {
        snapshotFlow {
            val visibleItems = listState.layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                listState.firstVisibleItemIndex
            } else {
                // 取屏幕中线最接近的页作为当前页
                val viewportCenter = (listState.layoutInfo.viewportStartOffset + listState.layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { item ->
                    val itemCenter = item.offset + item.size / 2
                    abs(itemCenter - viewportCenter)
                }?.index ?: listState.firstVisibleItemIndex
            }
        }
            .distinctUntilChanged()
            .collect { currentPage ->
                onCurrentPageChanged(currentPage)
                // 后台预加载接下来 2 页和前 1 页
                val prefetchList = listOf(currentPage + 1, currentPage + 2, currentPage - 1)
                for (idx in prefetchList) {
                    if (idx in 0 until pageCount) {
                        launch {
                            engine.renderPage(
                                pageIndex = idx,
                                targetWidthPx = targetWidthPx,
                                autoCrop = autoCrop,
                                cropStrength = cropStrength,
                                tightVertical = true
                            )
                        }
                    }
                }
            }
    }

    // 响应音量键翻屏
    LaunchedEffect(volumeKeyEvents) {
        volumeKeyEvents.collect { direction ->
            val stepPx = (containerSize.height * 0.78f).coerceAtLeast(300f)
            listState.animateScrollBy(if (direction > 0) stepPx else -stepPx)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            val newScale = 2.2f
                            scale = newScale
                            val centerX = containerSize.width / 2f
                            val maxX = (containerSize.width * (newScale - 1f)) / 2f
                            offsetX = ((centerX - tapOffset.x) * (newScale - 1f)).coerceIn(-maxX, maxX)
                            offsetY = 0f
                        }
                    },
                    onTap = { tapOffset ->
                        val h = containerSize.height.toFloat().coerceAtLeast(1f)
                        when {
                            tapOffset.y < h * 0.22f -> {
                                coroutineScope.launch {
                                    listState.animateScrollBy(-h * 0.75f)
                                }
                            }
                            tapOffset.y > h * 0.78f -> {
                                coroutineScope.launch {
                                    listState.animateScrollBy(h * 0.75f)
                                }
                            }
                            else -> onToggleControls()
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                val newScale = (scale * zoomChange).coerceIn(1f, 3.5f)
                                if (newScale <= 1.02f) {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    val maxX = (containerSize.width * (newScale - 1f)) / 2f
                                    val maxY = (containerSize.height * (newScale - 1f)) / 2f
                                    scale = newScale
                                    offsetX = (offsetX + panChange.x).coerceIn(-maxX, maxX)
                                    offsetY = (offsetY + panChange.y).coerceIn(-maxY, maxY)
                                }
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        } else if (pressedCount == 1 && scale > 1.02f) {
                            val panChange = event.calculatePan()
                            if (panChange != Offset.Zero) {
                                val maxX = (containerSize.width * (scale - 1f)) / 2f
                                val maxY = (containerSize.height * (scale - 1f)) / 2f
                                if (abs(panChange.x) > abs(panChange.y) * 0.6f) {
                                    offsetX = (offsetX + panChange.x).coerceIn(-maxX, maxX)
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                } else {
                                    val nextY = (offsetY + panChange.y).coerceIn(-maxY, maxY)
                                    if (nextY != offsetY) {
                                        offsetY = nextY
                                        event.changes.forEach { change ->
                                            if (change.positionChanged()) change.consume()
                                        }
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(if (seamless) 0.dp else 6.dp),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                }
        ) {
            items(
                count = pageCount,
                key = { index -> index }
            ) { pageIndex ->
                WebtoonPageItem(
                    engine = engine,
                    pageIndex = pageIndex,
                    targetWidthPx = targetWidthPx,
                    autoCrop = autoCrop,
                    cropStrength = cropStrength,
                    knownWidthOverHeight = widthOverHeightRatios[pageIndex],
                    onRatioResolved = { ratio ->
                        widthOverHeightRatios[pageIndex] = ratio
                    }
                )
            }
        }
    }
}

@Composable
private fun WebtoonPageItem(
    engine: PdfRenderEngine,
    pageIndex: Int,
    targetWidthPx: Int,
    autoCrop: Boolean,
    cropStrength: CropStrength,
    knownWidthOverHeight: Float?,
    onRatioResolved: (Float) -> Unit
) {
    var bitmap by remember(pageIndex, targetWidthPx, autoCrop, cropStrength) {
        mutableStateOf(
            engine.getCachedPage(
                pageIndex = pageIndex,
                targetWidthPx = targetWidthPx,
                autoCrop = autoCrop,
                cropStrength = cropStrength,
                tightVertical = true
            )
        )
    }

    LaunchedEffect(pageIndex, targetWidthPx, autoCrop, cropStrength) {
        if (bitmap == null || bitmap?.isRecycled == true) {
            val rendered = engine.renderPage(
                pageIndex = pageIndex,
                targetWidthPx = targetWidthPx,
                autoCrop = autoCrop,
                cropStrength = cropStrength,
                tightVertical = true
            )
            if (rendered != null && !rendered.isRecycled) {
                bitmap = rendered
                val ratio = (rendered.width.toFloat() / rendered.height.toFloat()).coerceIn(0.15f, 3.0f)
                onRatioResolved(ratio)
            }
        } else {
            bitmap?.let { bmp ->
                val ratio = (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.15f, 3.0f)
                onRatioResolved(ratio)
            }
        }
    }

    val currentBitmap = bitmap
    if (currentBitmap != null && !currentBitmap.isRecycled) {
        val ratio = (currentBitmap.width.toFloat() / currentBitmap.height.toFloat()).coerceIn(0.15f, 3.0f)
        Image(
            bitmap = currentBitmap.asImageBitmap(),
            contentDescription = "第 ${pageIndex + 1} 页",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
        )
    } else {
        val placeholderRatio = (knownWidthOverHeight ?: 0.70f).coerceIn(0.25f, 2.0f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(placeholderRatio)
                .background(Color(0xFF14141B)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = ComicAccent.copy(alpha = 0.7f)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "第 ${pageIndex + 1} 页",
                    color = ComicTextSecondary,
                    fontSize = 12.sp
                )
            }
        }
    }
}

package com.comicpdf.reader.ui.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.comicpdf.reader.model.ReadingMode
import com.comicpdf.reader.pdf.PdfRenderEngine
import com.comicpdf.reader.ui.theme.ComicAccent
import com.comicpdf.reader.ui.theme.ComicTextSecondary
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 分页阅读器（支持日漫右→左 RTL 和普通左→右 LTR）：
 * - 支持单页双指缩放、双击放大、放大后拖拽
 * - 点击屏幕左右两侧快捷翻页，点击中央呼出工具栏
 */
@Composable
fun PagedReader(
    engine: PdfRenderEngine,
    pageCount: Int,
    initialPage: Int,
    readingMode: ReadingMode,
    autoCrop: Boolean,
    cropStrength: CropStrength,
    highQuality: Boolean,
    jumpToPageTrigger: Pair<Int, Int>?,
    volumeKeyEvents: SharedFlow<Int>,
    onCurrentPageChanged: (Int) -> Unit,
    onToggleControls: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val isRtl = readingMode == ReadingMode.MANGA_RTL
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
        pageCount = { pageCount }
    )

    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val targetWidthPx = remember(screenWidthPx, highQuality) {
        val factor = if (highQuality) 1.4f else 1.0f
        (screenWidthPx * factor).roundToInt().coerceIn(720, 2100)
    }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    // 翻页时重置缩放
    LaunchedEffect(pagerState.currentPage) {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }

    // 响应进度条跳页
    LaunchedEffect(jumpToPageTrigger) {
        jumpToPageTrigger?.let { (_, targetPage) ->
            val safePage = targetPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            pagerState.scrollToPage(safePage)
        }
    }

    // 上报当前页并预加载相邻页
    LaunchedEffect(pagerState, pageCount, autoCrop, cropStrength, targetWidthPx) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { currentPage ->
                onCurrentPageChanged(currentPage)
                for (idx in listOf(currentPage + 1, currentPage - 1, currentPage + 2)) {
                    if (idx in 0 until pageCount) {
                        launch {
                            engine.renderPage(
                                pageIndex = idx,
                                targetWidthPx = targetWidthPx,
                                autoCrop = autoCrop,
                                cropStrength = cropStrength,
                                tightVertical = false
                            )
                        }
                    }
                }
            }
    }

    // 响应音量键翻页
    LaunchedEffect(volumeKeyEvents, pageCount) {
        volumeKeyEvents.collect { direction ->
            val target = (pagerState.currentPage + direction).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            if (target != pagerState.currentPage) {
                pagerState.animateScrollToPage(target)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
            .pointerInput(isRtl, pageCount) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            val newScale = 2.4f
                            scale = newScale
                            val centerX = containerSize.width / 2f
                            val centerY = containerSize.height / 2f
                            val maxX = (containerSize.width * (newScale - 1f)) / 2f
                            val maxY = (containerSize.height * (newScale - 1f)) / 2f
                            offsetX = ((centerX - tapOffset.x) * (newScale - 1f)).coerceIn(-maxX, maxX)
                            offsetY = ((centerY - tapOffset.y) * (newScale - 1f)).coerceIn(-maxY, maxY)
                        }
                    },
                    onTap = { tapOffset ->
                        val w = containerSize.width.toFloat().coerceAtLeast(1f)
                        when {
                            tapOffset.x < w * 0.28f -> {
                                val delta = if (isRtl) 1 else -1
                                val target = (pagerState.currentPage + delta).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                                coroutineScope.launch { pagerState.animateScrollToPage(target) }
                            }
                            tapOffset.x > w * 0.72f -> {
                                val delta = if (isRtl) -1 else 1
                                val target = (pagerState.currentPage + delta).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                                coroutineScope.launch { pagerState.animateScrollToPage(target) }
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
                                val newScale = (scale * zoomChange).coerceIn(1f, 4f)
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
                                offsetX = (offsetX + panChange.x).coerceIn(-maxX, maxX)
                                offsetY = (offsetY + panChange.y).coerceIn(-maxY, maxY)
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        HorizontalPager(
            state = pagerState,
            reverseLayout = isRtl,
            beyondViewportPageCount = 1,
            userScrollEnabled = scale <= 1.02f,
            modifier = Modifier.fillMaxSize()
        ) { pageIndex ->
            SingleComicPage(
                engine = engine,
                pageIndex = pageIndex,
                targetWidthPx = targetWidthPx,
                autoCrop = autoCrop,
                cropStrength = cropStrength,
                isCurrentPage = pageIndex == pagerState.currentPage,
                scale = scale,
                offsetX = offsetX,
                offsetY = offsetY
            )
        }
    }
}

@Composable
private fun SingleComicPage(
    engine: PdfRenderEngine,
    pageIndex: Int,
    targetWidthPx: Int,
    autoCrop: Boolean,
    cropStrength: CropStrength,
    isCurrentPage: Boolean,
    scale: Float,
    offsetX: Float,
    offsetY: Float
) {
    var bitmap by remember(pageIndex, targetWidthPx, autoCrop, cropStrength) {
        mutableStateOf(
            engine.getCachedPage(
                pageIndex = pageIndex,
                targetWidthPx = targetWidthPx,
                autoCrop = autoCrop,
                cropStrength = cropStrength,
                tightVertical = false
            )
        )
    }

    LaunchedEffect(pageIndex, targetWidthPx, autoCrop, cropStrength) {
        if (bitmap == null || bitmap?.isRecycled == true) {
            bitmap = engine.renderPage(
                pageIndex = pageIndex,
                targetWidthPx = targetWidthPx,
                autoCrop = autoCrop,
                cropStrength = cropStrength,
                tightVertical = false
            )
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val currentBitmap = bitmap
        if (currentBitmap != null && !currentBitmap.isRecycled) {
            Image(
                bitmap = currentBitmap.asImageBitmap(),
                contentDescription = "第 ${pageIndex + 1} 页",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (isCurrentPage) {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                            translationY = offsetY
                        }
                    }
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.dp,
                    color = ComicAccent
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "正在加载第 ${pageIndex + 1} 页...",
                    color = ComicTextSecondary,
                    fontSize = 13.sp
                )
            }
        }
    }
}

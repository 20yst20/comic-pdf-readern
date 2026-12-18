package com.comicpdf.reader.ui.reader

import android.app.Activity
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.comicpdf.reader.R
import com.comicpdf.reader.model.ComicBook
import com.comicpdf.reader.model.CropStrength
import com.comicpdf.reader.model.ReaderSettings
import com.comicpdf.reader.model.ReadingMode
import com.comicpdf.reader.pdf.PdfRenderEngine
import com.comicpdf.reader.ui.theme.ComicAccent
import com.comicpdf.reader.ui.theme.ComicSurface
import com.comicpdf.reader.ui.theme.ComicTextSecondary
import kotlinx.coroutines.flow.SharedFlow
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    book: ComicBook,
    settings: ReaderSettings,
    volumeKeyEvents: SharedFlow<Int>,
    onProgressChanged: (Int) -> Unit,
    onUpdateSettings: ((ReaderSettings) -> ReaderSettings) -> Unit,
    onUpdateBookConfig: (ReadingMode?, Boolean?) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val engine = remember(book.id) { PdfRenderEngine() }

    var isLoading by remember(book.id) { mutableStateOf(true) }
    var errorMessage by remember(book.id) { mutableStateOf<String?>(null) }
    var pageCount by remember(book.id) { mutableIntStateOf(book.pageCount) }
    var currentPage by remember(book.id) { mutableIntStateOf(book.lastPage.coerceAtLeast(0)) }
    var showControls by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }

    // 用于进度条拖动跳转的触发信号 (nonce, targetPage)
    var jumpTrigger by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var jumpNonce by remember { mutableIntStateOf(0) }

    // 优先使用本书独立设置，其次使用全局默认（默认：条漫 + 自动裁白边开启）
    val activeReadingMode = book.readingMode ?: settings.defaultReadingMode
    val activeAutoCrop = book.autoCrop ?: settings.autoCropMargins

    // 打开 PDF 并在退出时释放资源
    LaunchedEffect(book.uriString) {
        isLoading = true
        errorMessage = null
        val result = engine.open(context, Uri.parse(book.uriString))
        result.fold(
            onSuccess = { count ->
                pageCount = count
                currentPage = book.lastPage.coerceIn(0, (count - 1).coerceAtLeast(0))
                isLoading = false
            },
            onFailure = { err ->
                errorMessage = err.message ?: "无法读取 PDF 文件"
                isLoading = false
            }
        )
    }

    DisposableEffect(engine) {
        onDispose {
            // 同步关闭底层句柄交由独立线程安全执行，避免泄漏
            val closingEngine = engine
            Thread {
                kotlinx.coroutines.runBlocking {
                    closingEngine.close()
                }
            }.start()
        }
    }

    // 沉浸式全屏状态栏控制 + 屏幕常亮控制
    DisposableEffect(showControls, settings.keepScreenOn) {
        val window = (context as? Activity)?.window
        if (window != null) {
            if (settings.keepScreenOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (showControls) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    // 离开阅读器时恢复状态栏与常亮标记
    DisposableEffect(Unit) {
        onDispose {
            val window = (context as? Activity)?.window
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    BackHandler {
        if (showSettingsSheet) {
            showSettingsSheet = false
        } else {
            onBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when {
            isLoading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = ComicAccent)
                    Spacer(Modifier.height(12.dp))
                    Text("正在解析漫画 PDF...", color = ComicTextSecondary, fontSize = 14.sp)
                }
            }
            errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = errorMessage ?: "打开失败",
                        color = Color.White,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onBack) {
                        Text("返回书架")
                    }
                }
            }
            pageCount > 0 -> {
                if (activeReadingMode == ReadingMode.WEBTOON) {
                    WebtoonReader(
                        bookId = book.id,
                        engine = engine,
                        pageCount = pageCount,
                        initialPage = currentPage,
                        autoCrop = activeAutoCrop,
                        cropStrength = settings.cropStrength,
                        seamless = settings.webtoonSeamless,
                        highQuality = settings.highQualityRender,
                        jumpToPageTrigger = jumpTrigger,
                        volumeKeyEvents = volumeKeyEvents,
                        onCurrentPageChanged = { page ->
                            currentPage = page
                            onProgressChanged(page)
                        },
                        onToggleControls = { showControls = !showControls }
                    )
                } else {
                    PagedReader(
                        engine = engine,
                        pageCount = pageCount,
                        initialPage = currentPage,
                        readingMode = activeReadingMode,
                        autoCrop = activeAutoCrop,
                        cropStrength = settings.cropStrength,
                        highQuality = settings.highQualityRender,
                        jumpToPageTrigger = jumpTrigger,
                        volumeKeyEvents = volumeKeyEvents,
                        onCurrentPageChanged = { page ->
                            currentPage = page
                            onProgressChanged(page)
                        },
                        onToggleControls = { showControls = !showControls }
                    )
                }
            }
        }

        // 菜单隐藏时的右下角极简页码角标
        if (!showControls && !isLoading && errorMessage == null && pageCount > 0) {
            Text(
                text = "${currentPage + 1} / $pageCount",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 10.dp)
                    .background(Color.Black.copy(alpha = 0.48f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }

        // 顶部悬浮控制栏
        AnimatedVisibility(
            visible = showControls,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xE614141C))
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White
                    )
                }
                Text(
                    text = book.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                // 一键切换自动裁白边快捷胶囊
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (activeAutoCrop) ComicAccent else Color(0xFF2B2B3B))
                        .clickable {
                            val next = !activeAutoCrop
                            onUpdateBookConfig(activeReadingMode, next)
                            onUpdateSettings { it.copy(autoCropMargins = next) }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_crop),
                        contentDescription = "自动裁白边",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (activeAutoCrop) "裁边开" else "裁边关",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                IconButton(onClick = { showSettingsSheet = true }) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "阅读设置",
                        tint = Color.White
                    )
                }
            }
        }

        // 底部悬浮进度与模式栏
        AnimatedVisibility(
            visible = showControls && !isLoading && errorMessage == null && pageCount > 0,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xE614141C))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${currentPage + 1}",
                        color = ComicAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = " / $pageCount",
                        color = ComicTextSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.width(12.dp))
                    var sliderValue by remember(currentPage) {
                        mutableStateOf(currentPage.toFloat())
                    }
                    Slider(
                        value = sliderValue,
                        enabled = pageCount > 1,
                        onValueChange = { value -> sliderValue = value },
                        onValueChangeFinished = {
                            val target = sliderValue.roundToInt().coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                            currentPage = target
                            jumpNonce++
                            jumpTrigger = jumpNonce to target
                        },
                        valueRange = 0f..(pageCount - 1).coerceAtLeast(1).toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = ComicAccent,
                            activeTrackColor = ComicAccent
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReadingMode.entries.forEach { mode ->
                        val selected = mode == activeReadingMode
                        val iconRes = when (mode) {
                            ReadingMode.WEBTOON -> R.drawable.ic_scroll_vertical
                            ReadingMode.MANGA_RTL -> R.drawable.ic_page_rtl
                            ReadingMode.PAGE_LTR -> R.drawable.ic_page_ltr
                        }
                        val shortLabel = when (mode) {
                            ReadingMode.WEBTOON -> "条漫"
                            ReadingMode.MANGA_RTL -> "日漫RTL"
                            ReadingMode.PAGE_LTR -> "普通LTR"
                        }
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onUpdateBookConfig(mode, activeAutoCrop)
                                onUpdateSettings { it.copy(defaultReadingMode = mode) }
                            },
                            label = {
                                Text(
                                    text = shortLabel,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ComicAccent.copy(alpha = 0.25f),
                                selectedLabelColor = Color.White,
                                selectedLeadingIconColor = ComicAccent
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            sheetState = sheetState,
            containerColor = ComicSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "阅读设置",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                // 自动裁白边设置
                SettingSwitchRow(
                    title = "自动裁白边",
                    subtitle = "智能去除漫画扫描件四周空白，放大画面且消除条漫接缝白条",
                    checked = activeAutoCrop,
                    onCheckedChange = { enabled ->
                        onUpdateBookConfig(activeReadingMode, enabled)
                        onUpdateSettings { it.copy(autoCropMargins = enabled) }
                    }
                )

                if (activeAutoCrop) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CropStrength.entries.forEach { strength ->
                            FilterChip(
                                selected = settings.cropStrength == strength,
                                onClick = {
                                    onUpdateSettings { it.copy(cropStrength = strength) }
                                },
                                label = { Text(strength.label, fontSize = 13.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ComicAccent.copy(alpha = 0.25f),
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                SettingSwitchRow(
                    title = "条漫无缝拼接",
                    subtitle = "条漫模式下页面间距为 0，长图上下流畅衔接",
                    checked = settings.webtoonSeamless,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(webtoonSeamless = checked) }
                    }
                )

                SettingSwitchRow(
                    title = "高清超采样渲染",
                    subtitle = "放大查看台词更清晰（关闭可更省内存、翻页更快）",
                    checked = settings.highQualityRender,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(highQualityRender = checked) }
                    }
                )

                SettingSwitchRow(
                    title = "音量键翻页 / 滚屏",
                    subtitle = "按音量下键向下翻页，音量上键向上翻页",
                    checked = settings.volumeKeyPaging,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(volumeKeyPaging = checked) }
                    }
                )

                SettingSwitchRow(
                    title = "阅读时保持屏幕常亮",
                    subtitle = "避免看漫画时手机自动息屏",
                    checked = settings.keepScreenOn,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(keepScreenOn = checked) }
                    }
                )
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = ComicTextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

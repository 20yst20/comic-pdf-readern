package com.comicpdf.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.comicpdf.reader.data.ComicRepository
import com.comicpdf.reader.model.ComicBook
import com.comicpdf.reader.ui.library.LibraryScreen
import com.comicpdf.reader.ui.reader.ReaderScreen
import com.comicpdf.reader.ui.theme.ComicPdfTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var repository: ComicRepository
    private val volumeKeyEvents = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    private val incomingPdfUri = MutableStateFlow<Uri?>(null)

    @Volatile
    private var isReaderActive: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repository = ComicRepository(applicationContext)
        handleIncomingIntent(intent)

        setContent {
            ComicPdfTheme {
                val books by repository.books.collectAsState()
                val settings by repository.settings.collectAsState()
                val pendingExternalUri by incomingPdfUri.collectAsState()
                val scope = rememberCoroutineScope()
                val snackbarHostState = remember { SnackbarHostState() }

                var activeBook by remember { mutableStateOf<ComicBook?>(null) }
                var importProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

                // 同步当前是否处于阅读器页面，决定是否拦截音量键
                isReaderActive = activeBook != null

                LaunchedEffect(Unit) {
                    repository.loadLibrary()
                }

                // 当书架数据更新（如翻页进度或单本配置变更）时同步 activeBook
                LaunchedEffect(books) {
                    activeBook?.let { current ->
                        books.find { it.id == current.id }?.let { latest ->
                            activeBook = latest
                        }
                    }
                }

                // 处理从文件管理器/微信等外部直接“用 漫阅 PDF 打开”的 PDF
                LaunchedEffect(pendingExternalUri) {
                    val uri = pendingExternalUri ?: return@LaunchedEffect
                    incomingPdfUri.value = null
                    val resolved = repository.resolveExternalPdf(uri)
                    if (resolved != null) {
                        activeBook = resolved
                    } else {
                        snackbarHostState.showSnackbar("无法解析该 PDF 文件")
                    }
                }

                // 多选导入 PDF 文件
                val pdfPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenMultipleDocuments()
                ) { uris ->
                    if (uris.isNotEmpty()) {
                        scope.launch {
                            importProgress = 0 to uris.size
                            val added = repository.importPdfUris(uris) { current, total ->
                                importProgress = current to total
                            }
                            importProgress = null
                            val msg = if (added > 0) "成功导入 $added 本漫画 PDF" else "所选文件已在书架或无法读取"
                            snackbarHostState.showSnackbar(msg)
                        }
                    }
                }

                // 选择文件夹批量导入 PDF
                val folderPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree()
                ) { treeUri ->
                    if (treeUri != null) {
                        scope.launch {
                            importProgress = 0 to 1
                            val added = repository.importFolderUri(treeUri) { current, total ->
                                importProgress = current to total
                            }
                            importProgress = null
                            val msg = if (added > 0) "从文件夹导入了 $added 本漫画 PDF" else "该文件夹中未发现新的 PDF 文件"
                            snackbarHostState.showSnackbar(msg)
                        }
                    }
                }

                val currentBook = activeBook
                if (currentBook != null) {
                    ReaderScreen(
                        book = currentBook,
                        settings = settings,
                        volumeKeyEvents = volumeKeyEvents,
                        onProgressChanged = { pageIndex ->
                            scope.launch {
                                repository.updateReadingProgress(currentBook.id, pageIndex)
                            }
                        },
                        onUpdateSettings = { transform ->
                            repository.updateSettings(transform)
                        },
                        onUpdateBookConfig = { mode, autoCrop ->
                            activeBook = currentBook.copy(readingMode = mode, autoCrop = autoCrop)
                            scope.launch {
                                repository.updateBookReaderConfig(currentBook.id, mode, autoCrop)
                            }
                        },
                        onBack = { activeBook = null }
                    )
                } else {
                    LibraryScreen(
                        books = books,
                        sortOrder = settings.sortOrder,
                        importProgress = importProgress,
                        snackbarHostState = snackbarHostState,
                        onImportFiles = {
                            pdfPickerLauncher.launch(arrayOf("application/pdf"))
                        },
                        onImportFolder = {
                            folderPickerLauncher.launch(null)
                        },
                        onChangeSortOrder = { order ->
                            repository.updateSettings { it.copy(sortOrder = order) }
                        },
                        onOpenBook = { book ->
                            activeBook = book
                        },
                        onResetProgress = { book ->
                            scope.launch {
                                repository.resetProgress(book.id)
                                snackbarHostState.showSnackbar("已重置《${book.title}》的阅读进度")
                            }
                        },
                        onRemoveBook = { book ->
                            scope.launch {
                                repository.removeBook(book.id)
                                snackbarHostState.showSnackbar("已将《${book.title}》移出书架")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                incomingPdfUri.value = uri
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isReaderActive && repository.settings.value.volumeKeyPaging) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        volumeKeyEvents.tryEmit(1)
                    }
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        volumeKeyEvents.tryEmit(-1)
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

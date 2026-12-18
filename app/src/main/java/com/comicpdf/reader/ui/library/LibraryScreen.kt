package com.comicpdf.reader.ui.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.comicpdf.reader.R
import com.comicpdf.reader.model.ComicBook
import com.comicpdf.reader.model.SortOrder
import com.comicpdf.reader.ui.theme.ComicAccent
import com.comicpdf.reader.ui.theme.ComicBg
import com.comicpdf.reader.ui.theme.ComicSurface
import com.comicpdf.reader.ui.theme.ComicSurfaceVariant
import com.comicpdf.reader.ui.theme.ComicTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    books: List<ComicBook>,
    sortOrder: SortOrder,
    importProgress: Pair<Int, Int>?,
    snackbarHostState: SnackbarHostState,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onChangeSortOrder: (SortOrder) -> Unit,
    onOpenBook: (ComicBook) -> Unit,
    onResetProgress: (ComicBook) -> Unit,
    onRemoveBook: (ComicBook) -> Unit
) {
    var searchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var selectedBookForMenu by remember { mutableStateOf<ComicBook?>(null) }

    val displayedBooks = remember(books, sortOrder, searchQuery) {
        val filtered = if (searchQuery.isBlank()) {
            books
        } else {
            val q = searchQuery.trim().lowercase()
            books.filter { it.title.lowercase().contains(q) }
        }
        when (sortOrder) {
            SortOrder.RECENT_READ -> filtered.sortedWith(
                compareByDescending<ComicBook> { it.lastReadAt }
                    .thenByDescending { it.addedAt }
            )
            SortOrder.RECENT_ADDED -> filtered.sortedByDescending { it.addedAt }
            SortOrder.TITLE_ASC -> filtered.sortedBy { it.title.lowercase() }
        }
    }

    Scaffold(
        containerColor = ComicBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ComicBg,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    if (searchActive) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("搜索漫画名称...", fontSize = 14.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "漫阅 PDF",
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp
                            )
                            if (books.isNotEmpty()) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${books.size} 本",
                                    fontSize = 12.sp,
                                    color = ComicTextSecondary,
                                    modifier = Modifier
                                        .background(ComicSurfaceVariant, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = {
                        if (searchActive) {
                            searchActive = false
                            searchQuery = ""
                        } else {
                            searchActive = true
                        }
                    }) {
                        Icon(
                            imageVector = if (searchActive) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = "搜索"
                        )
                    }
                    IconButton(onClick = onImportFolder) {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = "导入文件夹"
                        )
                    }
                    Box {
                        IconButton(onClick = { sortMenuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "排序")
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false }
                        ) {
                            SortOrder.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (order == sortOrder) "✓ ${order.label}" else order.label,
                                            color = if (order == sortOrder) ComicAccent else MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    onClick = {
                                        sortMenuExpanded = false
                                        onChangeSortOrder(order)
                                    }
                                )
                            }
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onImportFiles,
                containerColor = ComicAccent,
                contentColor = Color.White,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("导入 PDF", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (importProgress != null) {
                val (current, total) = importProgress
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ComicSurface)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = "正在导入漫画 PDF ($current / $total)...",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { if (total > 0) current.toFloat() / total.toFloat() else 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = ComicAccent
                    )
                }
            }

            if (displayedBooks.isEmpty()) {
                EmptyLibraryView(
                    isSearching = searchQuery.isNotBlank(),
                    onImportFiles = onImportFiles,
                    onImportFolder = onImportFolder
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 108.dp),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 8.dp,
                        bottom = 88.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(displayedBooks, key = { it.id }) { book ->
                        ComicGridCard(
                            book = book,
                            onClick = { onOpenBook(book) },
                            onLongClick = { selectedBookForMenu = book }
                        )
                    }
                }
            }
        }
    }

    selectedBookForMenu?.let { book ->
        AlertDialog(
            onDismissRequest = { selectedBookForMenu = null },
            title = {
                Text(
                    text = book.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "共 ${book.pageCount} 页 · 当前第 ${book.lastPage + 1} 页",
                        color = ComicTextSecondary,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "提示：从书架移除不会删除手机里的原 PDF 文件。",
                        color = ComicTextSecondary,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        selectedBookForMenu = null
                        onRemoveBook(book)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = null,
                        tint = Color(0xFFFF5E5E),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("移出书架", color = Color(0xFFFF5E5E))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            selectedBookForMenu = null
                            onResetProgress(book)
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("重置进度")
                    }
                    TextButton(onClick = { selectedBookForMenu = null }) {
                        Text("取消")
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComicGridCard(
    book: ComicBook,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var coverBitmap by remember(book.coverPath) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(book.coverPath) {
        val path = book.coverPath
        if (!path.isNullOrBlank()) {
            coverBitmap = withContext(Dispatchers.IO) {
                try {
                    BitmapFactory.decodeFile(path)
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f)
                .clip(RoundedCornerShape(10.dp))
                .background(ComicSurfaceVariant)
        ) {
            val bmp = coverBitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = book.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_book),
                        contentDescription = null,
                        tint = ComicTextSecondary.copy(alpha = 0.5f),
                        modifier = Modifier.size(36.dp)
                    )
                }
            }

            // 底部渐变阴影增强角标可读性
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                        )
                    )
            )

            // 右上角页码进度标签
            val badgeText = if (book.lastReadAt == 0L && book.lastPage == 0) {
                "${book.pageCount}P"
            } else {
                "${book.lastPage + 1}/${book.pageCount}"
            }
            Text(
                text = badgeText,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )

            // 底部进度条
            if (book.lastReadAt > 0L || book.lastPage > 0) {
                LinearProgressIndicator(
                    progress = { book.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter),
                    color = ComicAccent,
                    trackColor = Color.White.copy(alpha = 0.2f)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = book.title,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun EmptyLibraryView(
    isSearching: Boolean,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_book),
            contentDescription = null,
            tint = ComicAccent.copy(alpha = 0.85f),
            modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = if (isSearching) "未找到匹配的漫画" else "书架还是空的",
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (isSearching) {
                "换个关键词试试看"
            } else {
                "导入本地 PDF 漫画即可开始阅读\n默认开启条漫无缝滚动 + 自动裁白边"
            },
            fontSize = 13.sp,
            color = ComicTextSecondary
        )
        if (!isSearching) {
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onImportFiles) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("选择 PDF")
                }
                OutlinedButton(onClick = onImportFolder) {
                    Icon(
                        painter = painterResource(R.drawable.ic_folder),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("导入文件夹")
                }
            }
        }
    }
}

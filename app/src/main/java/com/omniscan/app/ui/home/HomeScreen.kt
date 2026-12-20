package com.omniscan.app.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.omniscan.app.data.model.Folder
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanMode
import com.omniscan.app.data.model.SortOrder
import com.omniscan.app.data.repository.ScanRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 首页导航入口：将 [ScanRepository] 绑定到 [HomeViewModel]，并把一次性事件转成页面回调。
 */
@Composable
fun HomeRoute(
    repository: ScanRepository,
    onOpenDocument: (Long) -> Unit,
    onOpenCamera: (ScanMode, Long?) -> Unit,
    onImportImages: (List<Uri>) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.factory(repository)),
) {
    HomeScreen(
        viewModel = viewModel,
        onOpenDocument = onOpenDocument,
        onOpenCamera = onOpenCamera,
        onImportImages = onImportImages,
        modifier = modifier,
    )
}

/**
 * 文档管理首页。
 *
 * @param onOpenDocument 打开文档详情。
 * @param onOpenCamera 打开相机；第二个参数是当前选中的文件夹，可为 null（未分类/全部）。
 * @param onImportImages 用户在系统相册中多选图片后的回调；由调用方创建扫描文档并在完成后导航。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenDocument: (Long) -> Unit,
    onOpenCamera: (ScanMode, Long?) -> Unit,
    onImportImages: (List<Uri>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = MaterialTheme.colorScheme

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var folderActionTarget by remember { mutableStateOf<Folder?>(null) }
    var folderToRename by remember { mutableStateOf<Folder?>(null) }
    var folderToDelete by remember { mutableStateOf<Folder?>(null) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showMergeDialog by remember { mutableStateOf(false) }
    var showDeleteDocumentsDialog by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_IMPORT_IMAGES),
    ) { uris ->
        if (uris.isNotEmpty()) onImportImages(uris)
    }
    val launchImagePicker: () -> Unit = {
        imagePicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    LaunchedEffect(uiState.message) {
        val message = uiState.message
        if (message != null) {
            snackbarHostState.showSnackbar(message = message, withDismissAction = true)
            viewModel.consumeMessage(message)
        }
    }

    LaunchedEffect(uiState.pendingOpenDocumentId) {
        val documentId = uiState.pendingOpenDocumentId
        if (documentId != null) {
            onOpenDocument(documentId)
            viewModel.consumePendingOpenDocument()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.primaryContainer.copy(alpha = 0.34f),
                        colors.background,
                    ),
                    endY = 460f,
                ),
            ),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (uiState.isSelectionMode) {
                    SelectionTopBar(
                        selectedCount = uiState.selectedCount,
                        allSelected = uiState.allVisibleSelected,
                        isBusy = uiState.isBusy,
                        onClose = viewModel::clearSelection,
                        onToggleSelectAll = viewModel::toggleSelectAll,
                        onMove = { showMoveDialog = true },
                        onMerge = { showMergeDialog = true },
                        onDelete = { showDeleteDocumentsDialog = true },
                    )
                } else {
                    HomeHeader(
                        uiState = uiState,
                        onQueryChange = viewModel::onSearchQueryChange,
                        onClearSearch = viewModel::clearSearch,
                        onSortChange = viewModel::onSortOrderChange,
                        onToggleView = viewModel::toggleViewMode,
                    )
                }
            },
            floatingActionButton = {
                if (!uiState.isSelectionMode) {
                    HomeFab(
                        onOpenCamera = {
                            onOpenCamera(ScanMode.SINGLE, uiState.selectedFolderId)
                        },
                        onImportImages = launchImagePicker,
                    )
                }
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (uiState.isBusy) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                    )
                }

                if (!uiState.isSelectionMode) {
                    FolderChipRow(
                        folders = uiState.folders,
                        selectedFolderId = uiState.selectedFolderId,
                        enabled = !uiState.isBusy,
                        onSelectFolder = viewModel::selectFolder,
                        onCreateFolder = { showCreateFolderDialog = true },
                        onFolderLongPress = { folderActionTarget = it },
                    )
                }

                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 8.dp,
                    bottom = navBottom + 124.dp,
                )

                when {
                    uiState.isLoading && uiState.documents.isEmpty() -> {
                        HomeLoadingState(modifier = Modifier.weight(1f))
                    }

                    uiState.documents.isEmpty() -> {
                        HomeEmptyState(
                            isSearching = uiState.isSearching,
                            folderName = uiState.selectedFolder?.name,
                            onOpenCamera = {
                                onOpenCamera(ScanMode.SINGLE, uiState.selectedFolderId)
                            },
                            onImportImages = launchImagePicker,
                            onClearSearch = viewModel::clearSearch,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }

                    uiState.isGridView -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = contentPadding,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            gridItems(
                                items = uiState.documents,
                                key = { it.id },
                            ) { document ->
                                val selected = document.id in uiState.selectedDocumentIds
                                DocumentGridCard(
                                    document = document,
                                    selected = selected,
                                    selectionMode = uiState.isSelectionMode,
                                    enabled = !uiState.isBusy,
                                    onOpen = {
                                        if (uiState.isSelectionMode) {
                                            viewModel.toggleDocumentSelection(document.id)
                                        } else {
                                            onOpenDocument(document.id)
                                        }
                                    },
                                    onLongPress = { viewModel.onDocumentLongPressed(document.id) },
                                    onTogglePin = { viewModel.togglePin(document) },
                                )
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = contentPadding,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            listItems(
                                items = uiState.documents,
                                key = { it.id },
                            ) { document ->
                                val selected = document.id in uiState.selectedDocumentIds
                                DocumentListCard(
                                    document = document,
                                    selected = selected,
                                    selectionMode = uiState.isSelectionMode,
                                    enabled = !uiState.isBusy,
                                    onOpen = {
                                        if (uiState.isSelectionMode) {
                                            viewModel.toggleDocumentSelection(document.id)
                                        } else {
                                            onOpenDocument(document.id)
                                        }
                                    },
                                    onLongPress = { viewModel.onDocumentLongPressed(document.id) },
                                    onTogglePin = { viewModel.togglePin(document) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateFolderDialog) {
        FolderNameDialog(
            title = "新建文件夹",
            initialName = "",
            confirmLabel = "创建",
            showColorPicker = true,
            initialColor = FolderPalette.first(),
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name, colorHex ->
                showCreateFolderDialog = false
                viewModel.createFolder(name, colorHex)
            },
        )
    }

    folderActionTarget?.let { folder ->
        FolderActionsDialog(
            folder = folder,
            onDismiss = { folderActionTarget = null },
            onRename = {
                folderActionTarget = null
                folderToRename = folder
            },
            onDelete = {
                folderActionTarget = null
                folderToDelete = folder
            },
        )
    }

    folderToRename?.let { folder ->
        FolderNameDialog(
            title = "重命名文件夹",
            initialName = folder.name,
            confirmLabel = "保存",
            showColorPicker = false,
            initialColor = folder.colorHex,
            onDismiss = { folderToRename = null },
            onConfirm = { name, _ ->
                folderToRename = null
                viewModel.renameFolder(folder.id, name)
            },
        )
    }

    folderToDelete?.let { folder ->
        ConfirmActionDialog(
            title = "删除文件夹？",
            message = "删除「${folder.name}」后，其中的 ${folder.documentCount} 份文档不会被删除，将自动移至“未分类”。",
            confirmLabel = "删除文件夹",
            onDismiss = { folderToDelete = null },
            onConfirm = {
                folderToDelete = null
                viewModel.deleteFolder(folder.id)
            },
        )
    }

    if (showMoveDialog) {
        MoveFolderDialog(
            folders = uiState.folders,
            selectedCount = uiState.selectedCount,
            onDismiss = { showMoveDialog = false },
            onSelectFolder = { folderId ->
                showMoveDialog = false
                viewModel.moveSelectedDocuments(folderId)
            },
        )
    }

    if (showMergeDialog) {
        val selectedDocs = uiState.documents.filter { it.id in uiState.selectedDocumentIds }
        MergeDocumentsDialog(
            selectedCount = selectedDocs.size,
            initialTitle = defaultMergeTitle(selectedDocs),
            onDismiss = { showMergeDialog = false },
            onConfirm = { title ->
                showMergeDialog = false
                viewModel.mergeSelectedDocuments(title)
            },
        )
    }

    if (showDeleteDocumentsDialog) {
        ConfirmActionDialog(
            title = "删除所选文档？",
            message = "将永久删除选中的 ${uiState.selectedCount} 份文档及其全部页面、OCR 文字与导出记录，此操作无法撤销。",
            confirmLabel = "永久删除",
            onDismiss = { showDeleteDocumentsDialog = false },
            onConfirm = {
                showDeleteDocumentsDialog = false
                viewModel.deleteSelectedDocuments()
            },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 顶部区域
// ---------------------------------------------------------------------------------------------

@Composable
private fun HomeHeader(
    uiState: HomeUiState,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onSortChange: (SortOrder) -> Unit,
    onToggleView: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "我的文档",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = headerSubtitle(uiState),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = CircleShape,
                color = colors.primaryContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.DocumentScanner,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceContainerLowest,
            shadowElevation = 2.dp,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        ) {
            TextField(
                value = uiState.searchQuery,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                placeholder = {
                    Text(
                        text = "搜索标题、标签或文档内容",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "搜索",
                        tint = colors.onSurfaceVariant,
                    )
                },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = onClearSearch) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = "清空搜索",
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            SortControl(
                sortOrder = uiState.sortOrder,
                enabled = !uiState.isBusy,
                onSortChange = onSortChange,
            )
            Spacer(Modifier.weight(1f))
            ViewModeToggle(
                isGridView = uiState.isGridView,
                enabled = !uiState.isBusy,
                onToggle = onToggleView,
            )
        }
    }
}

private fun headerSubtitle(uiState: HomeUiState): String {
    val folder = uiState.selectedFolder
    return when {
        uiState.isLoading -> "正在整理你的文档…"
        uiState.isSearching -> "找到 ${uiState.documents.size} 份匹配文档"
        folder != null -> "「${folder.name}」· 共 ${uiState.documents.size} 份文档"
        else -> "全部文档 · 共 ${uiState.documents.size} 份"
    }
}

@Composable
private fun SortControl(
    sortOrder: SortOrder,
    enabled: Boolean,
    onSortChange: (SortOrder) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }

    Box {
        Surface(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = enabled, onClick = { expanded = true }),
            shape = CircleShape,
            color = colors.surfaceContainerLowest,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sort,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = sortOrder.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface,
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = "选择排序方式",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            SortOrder.entries.forEach { order ->
                DropdownMenuItem(
                    text = { Text(order.displayName) },
                    leadingIcon = {
                        if (order == sortOrder) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "当前排序",
                                tint = colors.primary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Sort,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSortChange(order)
                    },
                )
            }
        }
    }
}

@Composable
private fun ViewModeToggle(
    isGridView: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            ViewModeButton(
                selected = isGridView,
                icon = Icons.Rounded.GridView,
                description = "网格视图",
                enabled = enabled,
                onClick = { if (!isGridView) onToggle() },
            )
            ViewModeButton(
                selected = !isGridView,
                icon = Icons.Rounded.ViewList,
                description = "列表视图",
                enabled = enabled,
                onClick = { if (isGridView) onToggle() },
            )
        }
    }
}

@Composable
private fun ViewModeButton(
    selected: Boolean,
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    isBusy: Boolean,
    onClose: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onMove: () -> Unit,
    onMerge: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainerLowest,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(62.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose, enabled = !isBusy) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "退出多选",
                )
            }
            Text(
                text = "已选 $selectedCount 份",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            SelectionActionButton(
                icon = if (allSelected) Icons.Rounded.CheckCircle else Icons.Rounded.SelectAll,
                description = if (allSelected) "取消全选" else "全选",
                enabled = !isBusy,
                tint = if (allSelected) colors.primary else colors.onSurface,
                onClick = onToggleSelectAll,
            )
            SelectionActionButton(
                icon = Icons.Rounded.DriveFileMove,
                description = "移动到文件夹",
                enabled = !isBusy && selectedCount > 0,
                onClick = onMove,
            )
            SelectionActionButton(
                icon = Icons.Rounded.CallMerge,
                description = "合并文档",
                enabled = !isBusy && selectedCount >= 2,
                onClick = onMerge,
            )
            SelectionActionButton(
                icon = Icons.Rounded.DeleteOutline,
                description = "删除文档",
                enabled = !isBusy && selectedCount > 0,
                tint = colors.error,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun SelectionActionButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 文件夹 Chip 栏
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderChipRow(
    folders: List<Folder>,
    selectedFolderId: Long?,
    enabled: Boolean,
    onSelectFolder: (Long?) -> Unit,
    onCreateFolder: () -> Unit,
    onFolderLongPress: (Folder) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "folder_all") {
            FolderChip(
                label = "全部文档",
                color = colors.primary,
                selected = selectedFolderId == null,
                enabled = enabled,
                leadingIcon = Icons.Rounded.FolderOpen,
                onClick = { onSelectFolder(null) },
                onLongClick = null,
            )
        }

        listItems(items = folders, key = { "folder_${it.id}" }) { folder ->
            FolderChip(
                label = folder.name,
                color = Color(folder.colorHex),
                selected = selectedFolderId == folder.id,
                enabled = enabled,
                count = folder.documentCount,
                onClick = { onSelectFolder(folder.id) },
                onLongClick = { onFolderLongPress(folder) },
            )
        }

        item(key = "folder_create") {
            Surface(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(enabled = enabled, onClick = onCreateFolder),
                shape = CircleShape,
                color = colors.surfaceContainerLowest,
                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "新建文件夹",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderChip(
    label: String,
    color: Color,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    count: Int? = null,
    leadingIcon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .clip(CircleShape)
            .combinedClickable(
                enabled = enabled,
                onClickLabel = "查看$label",
                onLongClickLabel = if (onLongClick != null) "管理文件夹" else null,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        shape = CircleShape,
        color = if (selected) color.copy(alpha = 0.15f) else colors.surfaceContainerLowest,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) color else colors.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) color else colors.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(color),
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 132.dp),
            )
            if (count != null) {
                Spacer(Modifier.width(5.dp))
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 双入口 FAB
// ---------------------------------------------------------------------------------------------

@Composable
private fun HomeFab(
    onOpenCamera: () -> Unit,
    onImportImages: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(end = 4.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ExtendedFloatingActionButton(
            onClick = onImportImages,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                )
            },
            text = { Text("相册导入") },
            containerColor = colors.secondaryContainer,
            contentColor = colors.onSecondaryContainer,
        )
        ExtendedFloatingActionButton(
            onClick = onOpenCamera,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = null,
                )
            },
            text = { Text("扫描文档") },
            containerColor = colors.primary,
            contentColor = colors.onPrimary,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 文档网格 / 列表
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentGridCard(
    document: ScanDocument,
    selected: Boolean,
    selectionMode: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val cover = documentCoverPath(document)
    val pageCount = maxOf(document.pageCount, document.pages.size)
    val context = LocalContext.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                enabled = enabled,
                onClickLabel = if (selectionMode) "选择文档" else "打开文档",
                onLongClickLabel = "进入多选",
                onLongClick = onLongPress,
                onClick = onOpen,
            ),
        shape = shape,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.45f),
        ),
        shadowElevation = if (selected) 0.dp else 2.dp,
        tonalElevation = if (selected) 2.dp else 0.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.78f)
                    .background(colors.surfaceContainerHigh),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DocumentScanner,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant.copy(alpha = 0.32f),
                        modifier = Modifier.size(42.dp),
                    )
                }
                if (cover != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(File(cover))
                            .crossfade(true)
                            .build(),
                        contentDescription = "${document.title} 封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                if (selectionMode) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(28.dp),
                        shape = CircleShape,
                        color = if (selected) colors.primary else Color.Black.copy(alpha = 0.34f),
                        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.92f)),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "已选择",
                                    tint = colors.onPrimary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(enabled = enabled, onClick = onTogglePin),
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = if (document.isPinned) 0.48f else 0.26f),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (document.isPinned) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = if (document.isPinned) "取消置顶" else "置顶文档",
                                tint = if (document.isPinned) StarGold else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.64f),
                    contentColor = Color.White,
                ) {
                    Text(
                        text = "$pageCount 页",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = document.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatUpdatedAt(document.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (document.isPinned) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = "已置顶",
                            tint = StarGold,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentListCard(
    document: ScanDocument,
    selected: Boolean,
    selectionMode: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val cover = documentCoverPath(document)
    val pageCount = maxOf(document.pageCount, document.pages.size)
    val context = LocalContext.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                enabled = enabled,
                onClickLabel = if (selectionMode) "选择文档" else "打开文档",
                onLongClickLabel = "进入多选",
                onLongClick = onLongPress,
                onClick = onOpen,
            ),
        shape = shape,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.45f),
        ),
        shadowElevation = if (selected) 0.dp else 1.dp,
        tonalElevation = if (selected) 2.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(width = 66.dp, height = 86.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant.copy(alpha = 0.32f),
                    modifier = Modifier.size(28.dp),
                )
                if (cover != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(File(cover))
                            .crossfade(true)
                            .build(),
                        contentDescription = "${document.title} 封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = document.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = colors.secondaryContainer,
                        contentColor = colors.onSecondaryContainer,
                    ) {
                        Text(
                            text = "$pageCount 页",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatUpdatedAt(document.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (selectionMode) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = if (selected) "已选择" else "未选择",
                    tint = if (selected) colors.primary else colors.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .size(26.dp),
                )
            } else {
                IconButton(onClick = onTogglePin, enabled = enabled) {
                    Icon(
                        imageVector = if (document.isPinned) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (document.isPinned) "取消置顶" else "置顶文档",
                        tint = if (document.isPinned) StarGold else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun documentCoverPath(document: ScanDocument): String? {
    val explicitCover = document.coverImagePath?.trim().orEmpty()
    if (explicitCover.isNotEmpty()) return explicitCover
    if (document.pages.isNotEmpty()) {
        val firstPage = document.pages.minByOrNull { it.pageIndex } ?: return null
        return firstPage.processedImagePath.ifBlank { firstPage.originalImagePath }.trim().takeIf { it.isNotEmpty() }
    }
    return null
}

private fun formatUpdatedAt(timestamp: Long): String {
    val now = System.currentTimeMillis()
    val elapsed = now - timestamp
    val timeFormat = SimpleDateFormat("HH:mm", Locale.CHINA)
    return when {
        elapsed in 0 until 60_000L -> "刚刚"
        elapsed in 0 until 3_600_000L -> "${elapsed / 60_000L} 分钟前"
        elapsed in 0 until 86_400_000L -> "今天 ${timeFormat.format(Date(timestamp))}"
        elapsed in 86_400_000L until 172_800_000L -> "昨天 ${timeFormat.format(Date(timestamp))}"
        else -> SimpleDateFormat("yyyy/MM/dd", Locale.CHINA).format(Date(timestamp))
    }
}

// ---------------------------------------------------------------------------------------------
// 加载 / 空状态
// ---------------------------------------------------------------------------------------------

@Composable
private fun HomeLoadingState(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(strokeWidth = 3.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                text = "正在整理文档…",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HomeEmptyState(
    isSearching: Boolean,
    folderName: String?,
    onOpenCamera: () -> Unit,
    onImportImages: () -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val title = when {
        isSearching -> "没有找到匹配的文档"
        folderName != null -> "「$folderName」还是空的"
        else -> "开始你的第一份扫描"
    }
    val description = when {
        isSearching -> "换个关键词试试，支持按文档标题、标签和 OCR 全文搜索。"
        folderName != null -> "扫描或导入的新文档会放进这个文件夹，也可以长按其他文档移动到这里。"
        else -> "拍下纸质文件，或从相册挑选几张图片，OmniScan 会帮你整理成清晰、可检索的扫描文档。"
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EmptyDocumentsIllustration()
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 22.sp,
        )
        Spacer(Modifier.height(20.dp))
        if (isSearching) {
            OutlinedButton(
                onClick = onClearSearch,
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Clear,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("清空搜索")
            }
        } else {
            Button(
                onClick = onOpenCamera,
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("打开相机扫描")
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onImportImages,
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("从相册导入")
            }
        }
        Spacer(Modifier.height(132.dp))
    }
}

@Composable
private fun EmptyDocumentsIllustration() {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.size(width = 220.dp, height = 172.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = colors.primaryContainer.copy(alpha = 0.46f),
                radius = size.minDimension * 0.44f,
                center = Offset(size.width * 0.5f, size.height * 0.5f),
            )
            drawCircle(
                color = colors.secondaryContainer.copy(alpha = 0.4f),
                radius = size.minDimension * 0.25f,
                center = Offset(size.width * 0.23f, size.height * 0.31f),
            )
        }

        Box(
            modifier = Modifier
                .size(width = 98.dp, height = 120.dp)
                .rotate(-9f)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceContainerHighest)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
        )

        Box(
            modifier = Modifier
                .size(width = 98.dp, height = 124.dp)
                .rotate(5f)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceContainerLowest)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.72f), RoundedCornerShape(16.dp)),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Box(
                    modifier = Modifier
                        .size(width = 34.dp, height = 6.dp)
                        .clip(CircleShape)
                        .background(colors.primary.copy(alpha = 0.78f)),
                )
                Spacer(Modifier.height(10.dp))
                repeat(4) { index ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (index == 3) 0.62f else 1f)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(colors.outlineVariant.copy(alpha = 0.78f)),
                    )
                    if (index < 3) Spacer(Modifier.height(7.dp))
                }
            }
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = (-44).dp, y = (-14).dp)
                .size(48.dp),
            shape = CircleShape,
            color = colors.primary,
            shadowElevation = 5.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(25.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 弹窗：文件夹 / 移动 / 合并 / 确认
// ---------------------------------------------------------------------------------------------

@Composable
private fun FolderNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    showColorPicker: Boolean,
    initialColor: Long,
    onDismiss: () -> Unit,
    onConfirm: (name: String, colorHex: Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var name by remember(initialName) { mutableStateOf(initialName) }
    var selectedColor by remember(initialColor) { mutableLongStateOf(initialColor) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value -> if (value.length <= MAX_FOLDER_NAME_LENGTH) name = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("文件夹名称") },
                    placeholder = { Text("例如：工作资料") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { if (name.isNotBlank()) onConfirm(name, selectedColor) },
                    ),
                )
                if (showColorPicker) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "标签颜色",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    FolderColorPicker(
                        selectedColor = selectedColor,
                        onSelect = { selectedColor = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, selectedColor) },
                enabled = name.isNotBlank(),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = colors.surfaceContainerLowest,
    )
}

@Composable
private fun FolderColorPicker(
    selectedColor: Long,
    onSelect: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FolderPalette.chunked(4).forEach { rowColors ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowColors.forEach { colorHex ->
                    val selected = colorHex == selectedColor
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Color(colorHex))
                            .border(
                                width = if (selected) 3.dp else 0.dp,
                                color = if (selected) colors.onSurface else Color.Transparent,
                                shape = CircleShape,
                            )
                            .clickable { onSelect(colorHex) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选择此颜色",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderActionsDialog(
    folder: Folder,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color(folder.colorHex)),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = folder.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        text = {
            Column {
                DialogMenuRow(
                    icon = Icons.Rounded.Edit,
                    label = "重命名文件夹",
                    onClick = onRename,
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                DialogMenuRow(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "删除文件夹",
                    tint = colors.error,
                    onClick = onDelete,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = colors.surfaceContainerLowest,
    )
}

@Composable
private fun DialogMenuRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
        )
    }
}

@Composable
private fun MoveFolderDialog(
    folders: List<Folder>,
    selectedCount: Int,
    onDismiss: () -> Unit,
    onSelectFolder: (Long?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动到文件夹", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text(
                    text = "将选中的 $selectedCount 份文档移动到：",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    FolderTargetRow(
                        name = "未分类",
                        color = colors.outline,
                        onClick = { onSelectFolder(null) },
                    )
                    folders.forEach { folder ->
                        FolderTargetRow(
                            name = folder.name,
                            color = Color(folder.colorHex),
                            count = folder.documentCount,
                            onClick = { onSelectFolder(folder.id) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = colors.surfaceContainerLowest,
    )
}

@Composable
private fun FolderTargetRow(
    name: String,
    color: Color,
    onClick: () -> Unit,
    count: Int? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$count 份",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MergeDocumentsDialog(
    selectedCount: Int,
    initialTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("合并文档", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text(
                    text = "将按当前列表顺序合并 $selectedCount 份文档，并为新文档生成一份副本。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { value -> if (value.length <= MAX_DOCUMENT_TITLE_LENGTH) title = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("新文档标题") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { if (title.isNotBlank()) onConfirm(title) },
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title) },
                enabled = title.isNotBlank(),
            ) {
                Text("合并")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = colors.surfaceContainerLowest,
    )
}

@Composable
private fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = colors.surfaceContainerLowest,
    )
}

private fun defaultMergeTitle(selectedDocs: List<ScanDocument>): String {
    if (selectedDocs.isEmpty()) return "合并文档"
    val firstTitle = selectedDocs.first().title.trim().ifEmpty { "文档" }
    val prefix = if (firstTitle.length > 18) firstTitle.take(18) + "…" else firstTitle
    return "$prefix 等${selectedDocs.size}份"
}

// ---------------------------------------------------------------------------------------------
// 常量
// ---------------------------------------------------------------------------------------------

private val StarGold = Color(0xFFFFB300)

private val FolderPalette = listOf(
    0xFF1A73E8L,
    0xFF00897BL,
    0xFF43A047L,
    0xFFF59E0BL,
    0xFFE53935L,
    0xFF8E24AAL,
    0xFFD81B60L,
    0xFF546E7AL,
)

private const val MAX_FOLDER_NAME_LENGTH = 24
private const val MAX_DOCUMENT_TITLE_LENGTH = 80
private const val MAX_IMPORT_IMAGES = 50

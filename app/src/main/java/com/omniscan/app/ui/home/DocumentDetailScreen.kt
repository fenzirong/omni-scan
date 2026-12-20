package com.omniscan.app.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.omniscan.app.data.model.PdfPageSize
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.model.WatermarkConfig
import com.omniscan.app.data.repository.ScanRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 文档详情导航入口：将仓库、Context 与文档 ID 绑定到 [DocumentDetailViewModel]。
 */
@Composable
fun DocumentDetailRoute(
    documentId: Long,
    repository: ScanRepository,
    onBack: () -> Unit,
    onEditPage: (documentId: Long, pageId: Long) -> Unit,
    onAddPageFromCamera: (Long) -> Unit,
    onAddPageFromGallery: (Long, List<Uri>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val detailViewModel: DocumentDetailViewModel = viewModel(
        key = "document_detail_$documentId",
        factory = DocumentDetailViewModel.factory(
            repository = repository,
            context = context,
            documentId = documentId,
        ),
    )
    DocumentDetailScreen(
        documentId = documentId,
        viewModel = detailViewModel,
        onBack = onBack,
        onEditPage = onEditPage,
        onAddPageFromCamera = onAddPageFromCamera,
        onAddPageFromGallery = onAddPageFromGallery,
        modifier = modifier,
    )
}

/**
 * 文档详情页：标题重命名、2 列页面网格、上移/下移、旋转、删除、OCR 与导出分享。
 */
@Composable
fun DocumentDetailScreen(
    documentId: Long,
    viewModel: DocumentDetailViewModel,
    onBack: () -> Unit,
    onEditPage: (documentId: Long, pageId: Long) -> Unit,
    onAddPageFromCamera: (Long) -> Unit,
    onAddPageFromGallery: (Long, List<Uri>) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = MaterialTheme.colorScheme

    val document = uiState.document
    val pages = uiState.pages
    val locked = uiState.isBusy || uiState.exportInProgress != null || uiState.ocr.running

    var showRenameDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pagePendingDelete by remember { mutableStateOf<ScanPage?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_ADD_PAGES),
    ) { uris ->
        if (uris.isNotEmpty()) onAddPageFromGallery(documentId, uris)
    }
    val launchGallery: () -> Unit = {
        galleryLauncher.launch(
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

    LaunchedEffect(uiState.shareRequest?.id) {
        val shareRequest = uiState.shareRequest
        if (shareRequest != null) {
            shareUris(context, shareRequest)
            viewModel.consumeShareRequest(shareRequest.id)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.primaryContainer.copy(alpha = 0.28f),
                        colors.background,
                    ),
                    endY = 440f,
                ),
            ),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                DocumentTopBar(
                    document = document,
                    pageCount = pages.size,
                    isLoading = uiState.isLoading,
                    locked = locked,
                    onBack = onBack,
                    onRenameClick = { showRenameDialog = true },
                )
            },
            bottomBar = {
                if (document != null) {
                    DetailBottomBar(
                        enabled = !locked,
                        hasPages = pages.isNotEmpty(),
                        hasOcrText = pages.any { it.ocrText.isNotBlank() },
                        onCamera = { onAddPageFromCamera(documentId) },
                        onGallery = launchGallery,
                        onOcr = viewModel::runOcr,
                        onExport = { showExportDialog = true },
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

                when {
                    uiState.isLoading && document == null -> {
                        DetailLoadingState(modifier = Modifier.fillMaxSize())
                    }

                    document == null -> {
                        DetailErrorState(
                            message = uiState.errorMessage ?: "文档不存在或已被删除",
                            onBack = onBack,
                            onRetry = viewModel::retryLoad,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    pages.isEmpty() -> {
                        EmptyPagesState(
                            onCamera = { onAddPageFromCamera(documentId) },
                            onGallery = launchGallery,
                            enabled = !locked,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    else -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            DocumentSummaryStrip(
                                document = document,
                                pageCount = pages.size,
                                ocrCount = uiState.ocrPageCount,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 2.dp,
                                    bottom = 20.dp,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                gridItemsIndexed(
                                    items = pages,
                                    key = { _, page -> page.id },
                                ) { index, page ->
                                    PageGridCard(
                                        page = page,
                                        pageNumber = index + 1,
                                        pageCount = pages.size,
                                        enabled = !locked,
                                        onOpen = { onEditPage(documentId, page.id) },
                                        onMoveUp = { viewModel.movePage(page.id, -1) },
                                        onMoveDown = { viewModel.movePage(page.id, 1) },
                                        onRotate = { viewModel.rotatePage(page.id) },
                                        onDelete = { pagePendingDelete = page },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRenameDialog && document != null) {
        RenameDocumentDialog(
            initialTitle = document.title,
            enabled = !locked,
            onDismiss = { showRenameDialog = false },
            onConfirm = { title ->
                showRenameDialog = false
                viewModel.renameDocument(title)
            },
        )
    }

    pagePendingDelete?.let { page ->
        val pageNumber = pages.indexOfFirst { it.id == page.id }.let { if (it >= 0) it + 1 else 1 }
        ConfirmDeletePageDialog(
            pageNumber = pageNumber,
            onDismiss = { pagePendingDelete = null },
            onConfirm = {
                pagePendingDelete = null
                viewModel.deletePage(page.id)
            },
        )
    }

    if (showExportDialog && document != null) {
        ExportShareDialog(
            pageCount = pages.size,
            locked = locked,
            onDismiss = { showExportDialog = false },
            onExportPdf = { settings ->
                showExportDialog = false
                viewModel.exportPdf(settings)
            },
            onExportLongImage = {
                showExportDialog = false
                viewModel.exportLongImage()
            },
            onExportAllJpg = {
                showExportDialog = false
                viewModel.exportAllJpg()
            },
        )
    }

    if (uiState.ocr.visible) {
        OcrResultDialog(
            state = uiState.ocr,
            onDismiss = viewModel::dismissOcrDialog,
            onCancel = viewModel::cancelOcr,
            onRetry = viewModel::runOcr,
            onCopy = {
                copyOcrText(context, uiState.ocr.text)
            },
            onExportTxt = {
                viewModel.exportOcrText()
                viewModel.dismissOcrDialog()
            },
        )
    }

    uiState.exportInProgress?.let { label ->
        ExportProgressDialog(label = label)
    }
}

// ---------------------------------------------------------------------------------------------
// 顶部栏 / 底部功能栏
// ---------------------------------------------------------------------------------------------

@Composable
private fun DocumentTopBar(
    document: ScanDocument?,
    pageCount: Int,
    isLoading: Boolean,
    locked: Boolean,
    onBack: () -> Unit,
    onRenameClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val canRename = document != null && !locked
    Surface(
        color = colors.surfaceContainerLowest.copy(alpha = 0.97f),
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(66.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.Rounded.ArrowBack,
                    contentDescription = "返回",
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        enabled = canRename,
                        onClickLabel = "重命名文档",
                        onClick = onRenameClick,
                    )
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = document?.title ?: "文档详情",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (document != null) {
                        Spacer(Modifier.width(5.dp))
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
                Spacer(Modifier.height(1.dp))
                Text(
                    text = when {
                        document != null -> "$pageCount 页 · 点击标题重命名"
                        isLoading -> "正在加载文档…"
                        else -> "无法读取文档"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (isLoading || locked) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(end = 14.dp)
                        .size(20.dp),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

@Composable
private fun DocumentSummaryStrip(
    document: ScanDocument,
    pageCount: Int,
    ocrCount: Int,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLowest.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(11.dp),
                color = colors.primaryContainer,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.TextSnippet,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "共 $pageCount 页 · 更新于 ${formatDocumentDate(document.updatedAt)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (ocrCount > 0) {
                        "OCR 已识别 $ocrCount / $pageCount 页"
                    } else {
                        "尚未提取文字，可点击下方“OCR 提取”"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (document.isPinned) {
                Surface(
                    shape = CircleShape,
                    color = StarGold.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = "已置顶",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailBottomBar(
    enabled: Boolean,
    hasPages: Boolean,
    hasOcrText: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onOcr: () -> Unit,
    onExport: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainerLowest,
        shadowElevation = 10.dp,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(70.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DetailBarAction(
                icon = Icons.Rounded.CameraAlt,
                label = "相机加页",
                enabled = enabled,
                onClick = onCamera,
                modifier = Modifier.weight(1f),
            )
            DetailBarAction(
                icon = Icons.Rounded.PhotoLibrary,
                label = "相册加页",
                enabled = enabled,
                onClick = onGallery,
                modifier = Modifier.weight(1f),
            )
            DetailBarAction(
                icon = Icons.Rounded.TextSnippet,
                label = if (hasOcrText) "重新 OCR" else "OCR 提取",
                enabled = enabled && hasPages,
                onClick = onOcr,
                modifier = Modifier.weight(1f),
            )
            DetailBarAction(
                icon = Icons.Rounded.Share,
                label = "导出分享",
                enabled = enabled && hasPages,
                onClick = onExport,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DetailBarAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.38f)
    Box(
        modifier = modifier
            .height(58.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                enabled = enabled,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(23.dp),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.5f),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 页面卡片
// ---------------------------------------------------------------------------------------------

@Composable
private fun PageGridCard(
    page: ScanPage,
    pageNumber: Int,
    pageCount: Int,
    enabled: Boolean,
    onOpen: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val shape = RoundedCornerShape(20.dp)
    val imagePath = page.processedImagePath.ifBlank { page.originalImagePath }.trim()
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
        shadowElevation = 2.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
                    .background(colors.surfaceContainerHigh),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DocumentScanner,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant.copy(alpha = 0.3f),
                        modifier = Modifier.size(42.dp),
                    )
                }
                if (imagePath.isNotEmpty()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(File(imagePath))
                            .crossfade(true)
                            .build(),
                        contentDescription = "第 $pageNumber 页缩略图",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.66f),
                    contentColor = Color.White,
                ) {
                    Text(
                        text = pageNumber.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                if (page.ocrText.isNotBlank()) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = colors.secondaryContainer.copy(alpha = 0.96f),
                        contentColor = colors.onSecondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TextSnippet,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "OCR",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(
                            enabled = enabled,
                            onClickLabel = "编辑第 $pageNumber 页",
                            onClick = onOpen,
                        ),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PageActionButton(
                    icon = Icons.Rounded.KeyboardArrowUp,
                    description = "上移第 $pageNumber 页",
                    enabled = enabled && pageNumber > 1,
                    onClick = onMoveUp,
                    modifier = Modifier.weight(1f),
                )
                PageActionButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    description = "下移第 $pageNumber 页",
                    enabled = enabled && pageNumber < pageCount,
                    onClick = onMoveDown,
                    modifier = Modifier.weight(1f),
                )
                PageActionButton(
                    icon = Icons.Rounded.RotateRight,
                    description = "顺时针旋转第 $pageNumber 页 90 度",
                    enabled = enabled,
                    onClick = onRotate,
                    modifier = Modifier.weight(1f),
                )
                Box(modifier = Modifier.weight(1f)) {
                    PageActionButton(
                        icon = Icons.Rounded.MoreVert,
                        description = "第 $pageNumber 页更多操作",
                        enabled = enabled,
                        onClick = { menuExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("编辑此页") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onOpen()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("删除此页", color = colors.error) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = colors.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PageActionButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = 0.28f)
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                enabled = enabled,
                onClickLabel = description,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(21.dp),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 加载 / 错误 / 空页面
// ---------------------------------------------------------------------------------------------

@Composable
private fun DetailLoadingState(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(strokeWidth = 3.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                text = "正在加载文档…",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DetailErrorState(
    message: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier.padding(horizontal = 28.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                shape = CircleShape,
                color = colors.errorContainer,
                modifier = Modifier.size(76.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = colors.onErrorContainer,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "无法打开文档",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onBack,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("返回")
                }
                Button(
                    onClick = onRetry,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("重试")
                }
            }
        }
    }
}

@Composable
private fun EmptyPagesState(
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(34.dp),
            color = colors.primaryContainer.copy(alpha = 0.6f),
            modifier = Modifier.size(132.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(58.dp),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = "还没有页面",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "继续拍摄纸质文件，或从相册选择图片，为这份文档添加第一页。",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 22.sp,
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onCamera,
            enabled = enabled,
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CameraAlt,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("相机加页")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onGallery,
            enabled = enabled,
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.PhotoLibrary,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("相册加页")
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 重命名 / 删除确认
// ---------------------------------------------------------------------------------------------

@Composable
private fun RenameDocumentDialog(
    initialTitle: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名文档", fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { value -> if (value.length <= MAX_DOCUMENT_TITLE_LENGTH) title = value },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("文档标题") },
                singleLine = true,
                enabled = enabled,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (title.isNotBlank() && enabled) onConfirm(title) },
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title) },
                enabled = enabled && title.isNotBlank(),
            ) {
                Text("保存")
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
private fun ConfirmDeletePageDialog(
    pageNumber: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除第 $pageNumber 页？", fontWeight = FontWeight.SemiBold) },
        text = {
            Text(
                text = "删除后该页面及其 OCR 文字将无法恢复，其余页面会自动重排页码。",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    contentColor = colors.error,
                ),
            ) {
                Text("删除页面")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        shape = RoundedCornerShape(28.dp),
        containerColor = colors.surfaceContainerLowest,
    )
}

// ---------------------------------------------------------------------------------------------
// 导出与分享弹窗
// ---------------------------------------------------------------------------------------------

@Composable
private fun ExportShareDialog(
    pageCount: Int,
    locked: Boolean,
    onDismiss: () -> Unit,
    onExportPdf: (PdfExportSettings) -> Unit,
    onExportLongImage: () -> Unit,
    onExportAllJpg: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var pageSize by remember { mutableStateOf(PdfPageSize.A4) }
    var quality by remember { mutableFloatStateOf(85f) }
    var passwordEnabled by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var watermarkEnabled by remember { mutableStateOf(false) }
    var watermarkText by remember { mutableStateOf(WatermarkConfig().text) }

    val passwordInvalid = passwordEnabled && password.isBlank()
    val watermarkInvalid = watermarkEnabled && watermarkText.isBlank()
    val canExportPdf = !locked && !passwordInvalid && !watermarkInvalid

    Dialog(
        onDismissRequest = { if (!locked) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 720.dp),
                shape = RoundedCornerShape(28.dp),
                color = colors.surfaceContainerLowest,
                shadowElevation = 14.dp,
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "导出与分享",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "共 $pageCount 页 · 生成后自动打开系统分享",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = onDismiss, enabled = !locked) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭导出弹窗",
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // PDF
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = colors.surfaceContainerLow,
                        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.primaryContainer,
                                    modifier = Modifier.size(42.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.PictureAsPdf,
                                            contentDescription = null,
                                            tint = colors.onPrimaryContainer,
                                            modifier = Modifier.size(23.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "导出 PDF",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = "适合打印、归档与正式发送",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }

                            Spacer(Modifier.height(14.dp))
                            ExportSectionLabel("纸张尺寸")
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PdfPageSize.entries.forEach { candidate ->
                                    SelectablePill(
                                        label = candidate.displayName,
                                        selected = candidate == pageSize,
                                        enabled = !locked,
                                        onClick = { pageSize = candidate },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "JPEG 压缩质量",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${quality.roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.primary,
                                )
                            }
                            Slider(
                                value = quality,
                                onValueChange = { quality = it },
                                enabled = !locked,
                                valueRange = 40f..100f,
                                steps = 11,
                            )

                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                            Spacer(Modifier.height(8.dp))

                            OptionSwitchRow(
                                title = "密码保护",
                                description = "打开 PDF 时需输入密码",
                                checked = passwordEnabled,
                                enabled = !locked,
                                onCheckedChange = { passwordEnabled = it },
                            )
                            AnimatedVisibility(visible = passwordEnabled) {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    label = { Text("PDF 打开密码") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = null,
                                        )
                                    },
                                    singleLine = true,
                                    enabled = !locked,
                                    visualTransformation = PasswordVisualTransformation(),
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                )
                            }
                            if (passwordInvalid) {
                                Text(
                                    text = "请输入打开密码，或关闭密码保护",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.error,
                                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                                )
                            }

                            Spacer(Modifier.height(4.dp))
                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                            Spacer(Modifier.height(8.dp))

                            OptionSwitchRow(
                                title = "防盗用水印",
                                description = "每页叠加半透明、可平铺的文字水印",
                                checked = watermarkEnabled,
                                enabled = !locked,
                                onCheckedChange = { watermarkEnabled = it },
                            )
                            AnimatedVisibility(visible = watermarkEnabled) {
                                OutlinedTextField(
                                    value = watermarkText,
                                    onValueChange = { value ->
                                        if (value.length <= MAX_WATERMARK_LENGTH) watermarkText = value
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    label = { Text("水印文字") },
                                    placeholder = { Text("例如：仅供办理业务使用") },
                                    singleLine = true,
                                    enabled = !locked,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                )
                            }
                            if (watermarkInvalid) {
                                Text(
                                    text = "请输入水印文字，或关闭水印",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.error,
                                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                                )
                            }

                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    onExportPdf(
                                        PdfExportSettings(
                                            pageSize = pageSize,
                                            jpegQuality = quality.roundToInt(),
                                            passwordEnabled = passwordEnabled,
                                            password = password,
                                            watermarkEnabled = watermarkEnabled,
                                            watermarkText = watermarkText,
                                        ),
                                    )
                                },
                                enabled = canExportPdf,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("生成并分享 PDF")
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    ExportAlternativeCard(
                        icon = Icons.Rounded.Image,
                        title = "拼接长图",
                        description = "按当前页序拼成一张 1440px 宽的高清长图，适合聊天与社交分享。",
                        buttonText = "生成并分享长图",
                        enabled = !locked,
                        onClick = onExportLongImage,
                    )

                    Spacer(Modifier.height(12.dp))

                    ExportAlternativeCard(
                        icon = Icons.Rounded.PhotoLibrary,
                        title = "全部高清 JPG",
                        description = "逐页导出高质量 JPG（质量 95），并一次性分享全部 $pageCount 张图片。",
                        buttonText = "导出并分享 JPG",
                        enabled = !locked,
                        onClick = onExportAllJpg,
                    )

                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "文件会保存在应用专属导出目录，并通过系统分享发送到其他应用。",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SelectablePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = CircleShape,
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLowest,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.65f),
        ),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun OptionSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun ExportAlternativeCard(
    icon: ImageVector,
    title: String,
    description: String,
    buttonText: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.secondaryContainer,
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = colors.onSecondaryContainer,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Text(buttonText)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// OCR 结果弹窗 / 导出进度弹窗
// ---------------------------------------------------------------------------------------------

@Composable
private fun OcrResultDialog(
    state: OcrDialogState,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onCopy: () -> Unit,
    onExportTxt: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val title = when {
        state.running -> "正在识别文档"
        state.error != null -> "识别未完成"
        else -> "OCR 提取结果"
    }
    val subtitle = when {
        state.running -> "正在处理第 ${state.currentPage.coerceAtLeast(0)} / ${state.totalPages.coerceAtLeast(1)} 页"
        state.error != null -> "已保留此前完成的页面"
        else -> "共 ${state.totalPages} 页 · 已写回文档"
    }

    Dialog(
        onDismissRequest = { if (state.running) onCancel() else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp),
                shape = RoundedCornerShape(28.dp),
                color = colors.surfaceContainerLowest,
                shadowElevation = 14.dp,
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.primaryContainer,
                            modifier = Modifier.size(42.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.TextSnippet,
                                    contentDescription = null,
                                    tint = colors.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!state.running) {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭 OCR 结果",
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    when {
                        state.running -> {
                            val total = state.totalPages.coerceAtLeast(1)
                            val current = state.currentPage.coerceIn(0, total)
                            Text(
                                text = "正在识别第 $current / $total 页…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(
                                progress = { current.toFloat() / total.toFloat() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "逐页调用端侧文字识别并写回文档，请保持应用在前台。已完成 $current 页。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                lineHeight = 18.sp,
                            )
                            Spacer(Modifier.height(18.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                OutlinedButton(
                                    onClick = onCancel,
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text("取消识别")
                                }
                            }
                        }

                        state.error != null -> {
                            Text(
                                text = state.error,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.error,
                                lineHeight = 22.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "已完成的页面已经写回文档，可以稍后重新识别整份文档。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                lineHeight = 18.sp,
                            )
                            Spacer(Modifier.height(18.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = onDismiss) { Text("关闭") }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = onRetry,
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text("重新识别")
                                }
                            }
                        }

                        else -> {
                            Text(
                                text = "已处理 ${state.totalPages} 页，文字已保存回文档。可复制全文或导出为 TXT。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                lineHeight = 18.sp,
                            )
                            Spacer(Modifier.height(10.dp))
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 140.dp, max = 300.dp)
                                    .clip(RoundedCornerShape(16.dp)),
                                color = colors.surfaceContainerLow,
                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = state.text.ifBlank { "未识别到文字" },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(14.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurface,
                                        lineHeight = 22.sp,
                                    )
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(onClick = onDismiss) { Text("关闭") }
                                Spacer(Modifier.weight(1f))
                                OutlinedButton(
                                    onClick = onExportTxt,
                                    enabled = state.text.isNotBlank(),
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                ) {
                                    Text("导出 TXT")
                                }
                                Button(
                                    onClick = onCopy,
                                    enabled = state.text.isNotBlank(),
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("复制")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportProgressDialog(label: String) {
    val colors = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceContainerLowest,
            shadowElevation = 14.dp,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 260.dp)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(strokeWidth = 3.dp)
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "正在处理",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "请保持应用在前台",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 工具函数
// ---------------------------------------------------------------------------------------------

private fun formatDocumentDate(timestamp: Long): String =
    SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.CHINA).format(Date(timestamp))

private fun copyOcrText(context: Context, text: String) {
    if (text.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null) {
        Toast.makeText(context, "无法访问剪贴板", Toast.LENGTH_SHORT).show()
        return
    }
    clipboard.setPrimaryClip(ClipData.newPlainText("OmniScan OCR", text))
    Toast.makeText(context, "OCR 文字已复制", Toast.LENGTH_SHORT).show()
}

private fun shareUris(context: Context, request: ShareRequest) {
    val uris = request.uris
    if (uris.isEmpty()) return

    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = request.mimeType
            putExtra(Intent.EXTRA_STREAM, uris.first())
            putExtra(Intent.EXTRA_SUBJECT, request.title)
            clipData = ClipData.newUri(context.contentResolver, request.title, uris.first())
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = request.mimeType
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            putExtra(Intent.EXTRA_SUBJECT, request.title)
            val clip = ClipData.newUri(context.contentResolver, request.title, uris.first())
            uris.drop(1).forEach { uri -> clip.addItem(ClipData.Item(uri)) }
            clipData = clip
        }
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    val chooser = Intent.createChooser(intent, "分享 ${request.title}").apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(chooser)
    }.onFailure {
        Toast.makeText(context, "未找到可用的分享应用", Toast.LENGTH_SHORT).show()
    }
}

// ---------------------------------------------------------------------------------------------
// 常量
// ---------------------------------------------------------------------------------------------

private val StarGold = Color(0xFFFFB300)

private const val MAX_DOCUMENT_TITLE_LENGTH = 80
private const val MAX_WATERMARK_LENGTH = 40
private const val MAX_ADD_PAGES = 50

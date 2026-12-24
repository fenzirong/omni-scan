package com.omniscan.app.ui.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.repository.ScanRepository
import com.omniscan.app.engine.ocr.OcrEngine
import com.omniscan.app.engine.office.OfficeExportEngine
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Office 转换页支持的两种工作流。 */
enum class OfficeConvertMode(val title: String) {
    TO_WORD("拍图/文档转 Word"),
    TO_EXCEL("表格识别转 Excel"),
}

/**
 * Office 文档转换独立页面。
 *
 * 用户可以从相册选择单张/多张图片，或直接点选一份应用内已有扫描文档；选择完成后自动调用
 * 传入的离线 [ocrEngine] 识别中英文：
 * - [OfficeConvertMode.TO_WORD]：编辑标题与正文，可选嵌入扫描原图，导出 `.docx`；
 * - [OfficeConvertMode.TO_EXCEL]：在横向可滚动表格中校对单元格、增删行，导出 UTF-8 BOM `.csv`。
 *
 * 导出文件由 [ScanRepository.storage] 管理，并通过 `FileProvider` 调起系统分享/打开面板。
 * 本页面只使用传入的 [ocrEngine]，不会关闭调用方拥有的识别器。
 *
 * @param mode 当前转换模式；变化时会重置本页编辑状态。
 * @param repository 扫描文档仓库，同时提供导出目录与分享 Uri。
 * @param ocrEngine 离线 OCR 引擎；调用方负责在其生命周期结束时关闭。
 * @param onBack 点击返回或系统返回键（空闲时）触发。
 */
@Composable
fun OfficeConvertScreen(
    mode: OfficeConvertMode,
    repository: ScanRepository,
    ocrEngine: OcrEngine,
    onBack: () -> Unit,
) {
    key(mode) {
        OfficeConvertContent(
            mode = mode,
            repository = repository,
            ocrEngine = ocrEngine,
            onBack = onBack,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OfficeConvertContent(
    mode: OfficeConvertMode,
    repository: ScanRepository,
    ocrEngine: OcrEngine,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var busyMessage by remember { mutableStateOf<String?>(null) }
    var selectedSource by remember { mutableStateOf<SelectedSource?>(null) }
    var title by remember { mutableStateOf("") }
    var bodyText by remember { mutableStateOf("") }
    var embedOriginalImages by remember { mutableStateOf(true) }
    val tableRows = remember { mutableStateListOf(listOf("")) }
    var editingCell by remember { mutableStateOf<CellPosition?>(null) }
    var lastExport by remember { mutableStateOf<ExportedFile?>(null) }

    var showDocumentPicker by remember { mutableStateOf(false) }
    var documents by remember { mutableStateOf<List<ScanDocument>>(emptyList()) }
    var documentsLoading by remember { mutableStateOf(false) }
    var documentsError by remember { mutableStateOf<String?>(null) }

    // 处理期间拦截系统返回，避免导出/识别协程与结果回调落在已销毁的页面上。
    BackHandler(enabled = busyMessage != null) { }

    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val runTask: (String, String, suspend () -> Unit) -> Unit = { message, fallbackError, block ->
        if (busyMessage == null) {
            busyMessage = message
            scope.launch {
                var failure: String? = null
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    failure = t.message?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackError
                } finally {
                    busyMessage = null
                }
                failure?.let { snackbarHostState.showSnackbar(it) }
            }
        }
    }

    /**
     * 顺序识别 [source] 的所有页面并在全部成功后一次性更新编辑区，避免识别中途失败时
     * 覆盖用户之前尚未导出的内容。
     */
    suspend fun recognizeSource(source: SelectedSource, suggestedTitle: String) {
        val recognizedTexts = ArrayList<String>(source.imagePaths.size)
        val recognizedTables = ArrayList<OfficeExportEngine.TableData>(source.imagePaths.size)

        source.imagePaths.forEachIndexed { index, imagePath ->
            busyMessage = "正在识别第 ${index + 1}/${source.imagePaths.size} 页…"
            val result = ocrEngine.recognizeFile(
                imagePath = imagePath,
                useChineseModel = true,
            )
            if (mode == OfficeConvertMode.TO_WORD) {
                recognizedTexts.add(result.fullText.trim())
            } else {
                recognizedTables.add(OfficeExportEngine.extractTableFromOcr(result))
            }
        }

        selectedSource = source
        title = suggestedTitle
        lastExport = null
        editingCell = null

        if (mode == OfficeConvertMode.TO_WORD) {
            val combinedText = recognizedTexts
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
            bodyText = combinedText
            embedOriginalImages = true
            if (combinedText.isBlank()) {
                showMessage("未识别到文字，可在正文框中手动输入后再导出")
            }
        } else {
            val mergedRows = mergeTableRows(recognizedTables)
            tableRows.clear()
            if (mergedRows.isEmpty()) {
                tableRows.add(listOf(""))
                showMessage("未识别到表格内容，可点击单元格手动录入")
            } else {
                mergedRows.forEach { row -> tableRows.add(row.toList()) }
                if (mergedRows.all { row -> row.all { it.isBlank() } }) {
                    showMessage("未识别到表格内容，可点击单元格手动录入")
                }
            }
        }
    }

    val recognizeFromGallery: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) {
            val selectedUris = uris.take(MAX_GALLERY_IMAGES)
            if (uris.size > MAX_GALLERY_IMAGES) {
                showMessage("一次最多处理 $MAX_GALLERY_IMAGES 张图片，已保留前 $MAX_GALLERY_IMAGES 张")
            }
            runTask("正在导入图片…", "图片导入失败，请重试") {
                busyMessage = if (selectedUris.size == 1) {
                    "正在导入并识别图片…"
                } else {
                    "正在导入 ${selectedUris.size} 张图片…"
                }
                val imagePaths = withContext(Dispatchers.IO) {
                    selectedUris.map { uri -> repository.storage.copyUriToOriginalFile(uri) }
                }
                val label = if (imagePaths.size == 1) {
                    "相册图片 · 1 张"
                } else {
                    "相册图片 · ${imagePaths.size} 张"
                }
                recognizeSource(
                    source = SelectedSource(
                        origin = SourceOrigin.GALLERY,
                        label = label,
                        imagePaths = imagePaths,
                    ),
                    suggestedTitle = defaultGalleryTitle(mode),
                )
            }
        }
    }

    val singleImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) recognizeFromGallery(listOf(uri))
    }
    val multipleImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_GALLERY_IMAGES),
    ) { uris ->
        if (uris.isNotEmpty()) recognizeFromGallery(uris)
    }

    val loadDocuments: () -> Unit = {
        documentsLoading = true
        documentsError = null
        scope.launch {
            try {
                documents = repository.getDocuments()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                documentsError = t.message?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "无法读取扫描文档列表"
            } finally {
                documentsLoading = false
            }
        }
    }

    val openDocumentPicker: () -> Unit = {
        showDocumentPicker = true
        loadDocuments()
    }

    val selectDocument: (ScanDocument) -> Unit = { summary ->
        showDocumentPicker = false
        runTask("正在读取扫描文档…", "读取扫描文档失败") {
            val document = repository.getDocument(summary.id)
                ?: throw IOException("该扫描文档已不存在或已被删除")
            val imagePaths = document.pages
                .sortedBy { it.pageIndex }
                .map { page -> page.processedImagePath.ifBlank { page.originalImagePath } }
                .filter { it.isNotBlank() }
            if (imagePaths.isEmpty()) {
                throw IOException("该扫描文档没有可用于识别的页面")
            }
            recognizeSource(
                source = SelectedSource(
                    origin = SourceOrigin.DOCUMENT,
                    label = "扫描文档：${document.title.ifBlank { DEFAULT_DOCUMENT_TITLE }}",
                    imagePaths = imagePaths,
                ),
                suggestedTitle = document.title.trim().ifBlank { defaultGalleryTitle(mode) },
            )
        }
    }

    val updateCell: (Int, Int, String) -> Unit = { rowIndex, columnIndex, value ->
        if (rowIndex in tableRows.indices) {
            val cells = tableRows[rowIndex].toMutableList()
            while (cells.size <= columnIndex) cells.add("")
            cells[columnIndex] = value
            tableRows[rowIndex] = cells.toList()
        }
    }

    val addTableRow: () -> Unit = {
        val columnCount = tableRows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
        tableRows.add(List(columnCount) { "" })
    }

    val addTableColumn: () -> Unit = {
        if (tableRows.isEmpty()) {
            tableRows.add(listOf(""))
        } else {
            val updated = tableRows.map { row -> row + "" }
            tableRows.clear()
            tableRows.addAll(updated)
        }
    }

    val deleteTableRow: (Int) -> Unit = { rowIndex ->
        if (tableRows.size > 1 && rowIndex in tableRows.indices) {
            tableRows.removeAt(rowIndex)
        }
    }

    val exportWord: () -> Unit = {
        val source = selectedSource
        if (source != null) {
            val exportTitle = title.trim().ifBlank { DEFAULT_DOCUMENT_TITLE }
            val bodySnapshot = bodyText
            val imagePaths = if (embedOriginalImages) source.imagePaths.toList() else emptyList()
            runTask("正在生成 Word 文档…", "Word 文档生成失败") {
                val outputFile = withContext(Dispatchers.IO) {
                    repository.storage.createExportFile(exportTitle, EXTENSION_DOCX)
                }
                val paragraphs = if (bodySnapshot.isBlank()) {
                    emptyList()
                } else {
                    bodySnapshot
                        .replace("\r\n", "\n")
                        .replace('\r', '\n')
                        .split('\n')
                }
                OfficeExportEngine.exportToDocx(
                    title = exportTitle,
                    paragraphs = paragraphs,
                    outputFile = outputFile,
                    embeddedImagePaths = imagePaths,
                )
                val shared = shareExportFile(
                    context = context,
                    repository = repository,
                    exportFile = outputFile,
                    mimeType = DOCX_MIME_TYPE,
                    chooserTitle = "分享或打开 Word 文档",
                    viewChooserTitle = "用 Word / WPS 打开",
                    preferViewer = false,
                )
                lastExport = ExportedFile(
                    file = outputFile,
                    mimeType = DOCX_MIME_TYPE,
                    kindLabel = "Word 文档",
                )
                showMessage(
                    if (shared) {
                        "已生成 Word 文档：${outputFile.name}"
                    } else {
                        "已生成 Word 文档，但未找到可分享或打开的应用"
                    },
                )
            }
        }
    }

    val exportExcel: () -> Unit = {
        if (selectedSource != null) {
            val exportTitle = title.trim().ifBlank { DEFAULT_TABLE_NAME }
            val snapshot = tableRows.map { row -> row.toList() }
            runTask("正在生成 CSV 表格…", "CSV 表格导出失败") {
                val outputFile = withContext(Dispatchers.IO) {
                    repository.storage.createExportFile(exportTitle, EXTENSION_CSV)
                }
                OfficeExportEngine.exportTableToCsv(
                    table = OfficeExportEngine.TableData(snapshot),
                    outputFile = outputFile,
                )
                val shared = shareExportFile(
                    context = context,
                    repository = repository,
                    exportFile = outputFile,
                    mimeType = CSV_MIME_TYPE,
                    chooserTitle = "分享 CSV 表格（Excel / WPS）",
                    viewChooserTitle = "用 Excel / WPS 打开",
                    preferViewer = false,
                )
                lastExport = ExportedFile(
                    file = outputFile,
                    mimeType = CSV_MIME_TYPE,
                    kindLabel = "CSV 表格",
                )
                showMessage(
                    if (shared) {
                        "已生成 CSV 表格：${outputFile.name}"
                    } else {
                        "已生成 CSV 表格，但未找到可分享或打开的应用"
                    },
                )
            }
        }
    }

    val source = selectedSource
    val hasTableData = tableRows.any { row -> row.any { it.isNotBlank() } }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = mode.title,
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        enabled = busyMessage == null,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ToolIntroCard(
                    icon = if (mode == OfficeConvertMode.TO_WORD) {
                        Icons.Rounded.Description
                    } else {
                        Icons.Rounded.TableChart
                    },
                    title = if (mode == OfficeConvertMode.TO_WORD) {
                        "把拍图或扫描文档变成可编辑 Word"
                    } else {
                        "把纸质表格还原成可编辑 Excel 表格"
                    },
                    description = if (mode == OfficeConvertMode.TO_WORD) {
                        "自动离线识别中英文，校对标题和正文后可嵌入原图；导出的 .docx 可在 Word、WPS 或 LibreOffice 中继续编辑。"
                    } else {
                        "自动识别并还原表格行列，点击单元格即可校对、增删行；导出带 UTF-8 BOM 的 CSV，用 Excel / WPS 打开不乱码。"
                    },
                )

                SectionLabel(text = "1  选择图片来源")
                SourceSelectionCard(
                    source = source,
                    busy = busyMessage != null,
                    onPickSingle = {
                        singleImagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onPickMultiple = {
                        multipleImagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onPickDocument = openDocumentPicker,
                )

                if (source != null) {
                    when (mode) {
                        OfficeConvertMode.TO_WORD -> WordEditorSection(
                            title = title,
                            onTitleChange = { title = it },
                            bodyText = bodyText,
                            onBodyChange = { bodyText = it },
                            embedImages = embedOriginalImages,
                            onEmbedChange = { embedOriginalImages = it },
                            imageCount = source.imagePaths.size,
                            canExport = title.isNotBlank() || bodyText.isNotBlank(),
                            onExport = exportWord,
                        )

                        OfficeConvertMode.TO_EXCEL -> ExcelEditorSection(
                            title = title,
                            onTitleChange = { title = it },
                            rows = tableRows,
                            onEditCell = { rowIndex, columnIndex ->
                                editingCell = CellPosition(row = rowIndex, column = columnIndex)
                            },
                            onAddRow = addTableRow,
                            onAddColumn = addTableColumn,
                            onDeleteRow = deleteTableRow,
                            canExport = hasTableData,
                            onExport = exportExcel,
                        )
                    }

                    lastExport?.let { exported ->
                        LastExportCard(
                            exported = exported,
                            onShare = {
                                scope.launch {
                                    val shared = shareExportFile(
                                        context = context,
                                        repository = repository,
                                        exportFile = exported.file,
                                        mimeType = exported.mimeType,
                                        chooserTitle = shareChooserTitle(exported.mimeType),
                                        viewChooserTitle = "用其他应用打开",
                                        preferViewer = false,
                                    )
                                    if (!shared) showMessage("未找到可分享或打开的应用")
                                }
                            },
                            onOpen = {
                                scope.launch {
                                    val opened = shareExportFile(
                                        context = context,
                                        repository = repository,
                                        exportFile = exported.file,
                                        mimeType = exported.mimeType,
                                        chooserTitle = shareChooserTitle(exported.mimeType),
                                        viewChooserTitle = viewChooserTitle(exported.mimeType),
                                        preferViewer = true,
                                    )
                                    if (!opened) showMessage("未找到可打开该文件的应用")
                                }
                            },
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
            }

            busyMessage?.let { message ->
                BusyOverlay(message = message)
            }
        }
    }

    editingCell?.let { cell ->
        CellEditDialog(
            rowIndex = cell.row,
            columnIndex = cell.column,
            initialText = tableRows
                .getOrNull(cell.row)
                ?.getOrNull(cell.column)
                .orEmpty(),
            onDismiss = { editingCell = null },
            onConfirm = { value ->
                updateCell(cell.row, cell.column, value)
                editingCell = null
            },
        )
    }

    if (showDocumentPicker) {
        DocumentPickerDialog(
            documents = documents,
            loading = documentsLoading,
            error = documentsError,
            onRetry = loadDocuments,
            onDismiss = { showDocumentPicker = false },
            onSelect = selectDocument,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 来源选择与编辑区
// ---------------------------------------------------------------------------------------------

@Composable
private fun SourceSelectionCard(
    source: SelectedSource?,
    busy: Boolean,
    onPickSingle: () -> Unit,
    onPickMultiple: () -> Unit,
    onPickDocument: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (source == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "选择相册图片或应用内扫描文档",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "选择完成后会自动开始离线 OCR 识别",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = source.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (source.origin == SourceOrigin.DOCUMENT) {
                                "已按文档页序载入 ${source.imagePaths.size} 页"
                            } else {
                                "将按选择顺序识别并导出"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    source.imagePaths.take(MAX_THUMBNAILS).forEachIndexed { index, path ->
                        AsyncImage(
                            model = File(path),
                            contentDescription = "已选图片 ${index + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        )
                    }
                    if (source.imagePaths.size > MAX_THUMBNAILS) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "+${source.imagePaths.size - MAX_THUMBNAILS}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPickSingle,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (source == null) "单张图片" else "重选单张",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onPickMultiple,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (source == null) "多选图片" else "重选多张",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            OutlinedButton(
                onClick = onPickDocument,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (source == null) "从已有扫描文档选择" else "更换扫描文档")
            }
        }
    }
}

@Composable
private fun WordEditorSection(
    title: String,
    onTitleChange: (String) -> Unit,
    bodyText: String,
    onBodyChange: (String) -> Unit,
    embedImages: Boolean,
    onEmbedChange: (Boolean) -> Unit,
    imageCount: Int,
    canExport: Boolean,
    onExport: () -> Unit,
) {
    SectionLabel(text = "2  校对与编辑")
    OutlinedTextField(
        value = title,
        onValueChange = { onTitleChange(sanitizeTitleInput(it)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("文档标题") },
        placeholder = { Text("请输入 Word 文档标题") },
        singleLine = true,
        supportingText = { Text("将作为文档标题和导出文件名") },
    )
    OutlinedTextField(
        value = bodyText,
        onValueChange = { onBodyChange(it.take(MAX_BODY_INPUT_LENGTH)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("正文内容（可自由编辑）") },
        placeholder = { Text("识别出的文字会出现在这里，可直接修改或补充输入") },
        minLines = 8,
        maxLines = 16,
        supportingText = {
            Text("${bodyText.length} 个字符 · 空行会保留为段落间距")
        },
    )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "同时嵌入扫描原图",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (imageCount > 0) {
                        "按顺序把 $imageCount 张原图附在正文末尾，等比缩放适配页面"
                    } else {
                        "当前没有可嵌入的图片"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = embedImages,
                onCheckedChange = onEmbedChange,
                enabled = imageCount > 0,
            )
        }
    }
    Button(
        onClick = onExport,
        enabled = canExport,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Share,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("生成 Word 并分享/打开", fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ExcelEditorSection(
    title: String,
    onTitleChange: (String) -> Unit,
    rows: List<List<String>>,
    onEditCell: (Int, Int) -> Unit,
    onAddRow: () -> Unit,
    onAddColumn: () -> Unit,
    onDeleteRow: (Int) -> Unit,
    canExport: Boolean,
    onExport: () -> Unit,
) {
    val rowCount = rows.size
    val columnCount = rows.maxOfOrNull { it.size } ?: 0

    SectionLabel(text = "2  校对表格")
    OutlinedTextField(
        value = title,
        onValueChange = { onTitleChange(sanitizeTitleInput(it)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("输出文件名") },
        placeholder = { Text("请输入表格名称") },
        singleLine = true,
        supportingText = { Text("导出为 UTF-8 编码的 .csv 文件，可直接用 Excel / WPS 打开") },
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "共 $rowCount 行 × $columnCount 列",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onAddRow,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(2.dp))
            Text("添加行")
        }
        TextButton(
            onClick = onAddColumn,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(2.dp))
            Text("添加列")
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
        ),
    ) {
        Column(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(1.dp),
        ) {
            TableHeaderRow(columnCount = columnCount)
            rows.forEachIndexed { rowIndex, row ->
                TableDataRow(
                    rowIndex = rowIndex,
                    cells = row,
                    columnCount = columnCount,
                    canDelete = rowCount > 1,
                    onEditCell = { columnIndex -> onEditCell(rowIndex, columnIndex) },
                    onDeleteRow = { onDeleteRow(rowIndex) },
                )
            }
        }
    }

    val isEmptyTable = rowCount == 1 &&
        columnCount == 1 &&
        rows.firstOrNull()?.firstOrNull().isNullOrBlank()
    Text(
        text = if (isEmptyTable) {
            "点击下方空白单元格即可手动录入表格内容"
        } else {
            "点击任意单元格修改内容；每行末尾的删除按钮可移除该行，表格可左右滑动"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 2.dp),
    )

    Button(
        onClick = onExport,
        enabled = canExport,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Share,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("导出 CSV 并分享/打开", fontWeight = FontWeight.SemiBold)
    }
}

// ---------------------------------------------------------------------------------------------
// 表格网格
// ---------------------------------------------------------------------------------------------

@Composable
private fun TableHeaderRow(columnCount: Int) {
    val background = MaterialTheme.colorScheme.primaryContainer
    val foreground = MaterialTheme.colorScheme.onPrimaryContainer
    Row(modifier = Modifier.height(TABLE_HEADER_HEIGHT)) {
        TableGridCell(
            text = "行",
            width = TABLE_INDEX_COLUMN_WIDTH,
            height = TABLE_HEADER_HEIGHT,
            background = background,
            textColor = foreground,
            bold = true,
            centered = true,
        )
        for (columnIndex in 0 until columnCount) {
            TableGridCell(
                text = "列 ${columnIndex + 1}",
                width = TABLE_DATA_COLUMN_WIDTH,
                height = TABLE_HEADER_HEIGHT,
                background = background,
                textColor = foreground,
                bold = true,
            )
        }
        Box(
            modifier = Modifier
                .width(TABLE_ACTION_COLUMN_WIDTH)
                .height(TABLE_HEADER_HEIGHT)
                .background(background)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        )
    }
}

@Composable
private fun TableDataRow(
    rowIndex: Int,
    cells: List<String>,
    columnCount: Int,
    canDelete: Boolean,
    onEditCell: (Int) -> Unit,
    onDeleteRow: () -> Unit,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    Row(modifier = Modifier.height(TABLE_ROW_HEIGHT)) {
        TableGridCell(
            text = "${rowIndex + 1}",
            width = TABLE_INDEX_COLUMN_WIDTH,
            background = MaterialTheme.colorScheme.surfaceContainerHigh,
            textColor = MaterialTheme.colorScheme.onSurfaceVariant,
            bold = true,
            centered = true,
        )
        for (columnIndex in 0 until columnCount) {
            val value = cells.getOrElse(columnIndex) { "" }
            TableGridCell(
                text = value.ifEmpty { "点击编辑" },
                width = TABLE_DATA_COLUMN_WIDTH,
                background = MaterialTheme.colorScheme.surfaceContainerLowest,
                textColor = if (value.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                onClick = { onEditCell(columnIndex) },
            )
        }
        Box(
            modifier = Modifier
                .width(TABLE_ACTION_COLUMN_WIDTH)
                .height(TABLE_ROW_HEIGHT)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, gridColor),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onDeleteRow,
                enabled = canDelete,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除第 ${rowIndex + 1} 行",
                    tint = if (canDelete) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun TableGridCell(
    text: String,
    width: Dp,
    background: Color,
    textColor: Color,
    height: Dp = TABLE_ROW_HEIGHT,
    bold: Boolean = false,
    centered: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    var cellModifier = Modifier
        .width(width)
        .height(height)
        .background(background)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    if (onClick != null) {
        cellModifier = cellModifier.clickable(onClick = onClick)
    }
    Box(
        modifier = cellModifier.padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 对话框与最近导出
// ---------------------------------------------------------------------------------------------

@Composable
private fun CellEditDialog(
    rowIndex: Int,
    columnIndex: Int,
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "编辑单元格",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "第 ${rowIndex + 1} 行 · 第 ${columnIndex + 1} 列",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("单元格内容") },
                    placeholder = { Text("可输入文字、数字或留空") },
                    minLines = 3,
                    maxLines = 8,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun DocumentPickerDialog(
    documents: List<ScanDocument>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (ScanDocument) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "选择已有扫描文档",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    strokeWidth = 3.dp,
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "正在读取文档列表…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    error != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "读取失败：$error",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(4.dp))
                            TextButton(onClick = onRetry) {
                                Text("重试")
                            }
                        }
                    }

                    documents.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "还没有扫描文档，请先在首页扫描或导入文档",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 380.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(items = documents, key = { it.id }) { document ->
                                DocumentPickerRow(
                                    document = document,
                                    onClick = { onSelect(document) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun DocumentPickerRow(
    document: ScanDocument,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val coverPath = document.coverImagePath?.takeIf { it.isNotBlank() }
        ?: document.pages.firstOrNull()?.let { page ->
            page.processedImagePath.ifBlank { page.originalImagePath }
        }?.takeIf { it.isNotBlank() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (coverPath != null) {
                    AsyncImage(
                        model = File(coverPath),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = document.title.ifBlank { DEFAULT_DOCUMENT_TITLE },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${document.pageCount} 页 · ${formatDocumentDate(document.updatedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "选择该文档",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun LastExportCard(
    exported: ExportedFile,
    onShare: () -> Unit,
    onOpen: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "最近导出 · ${exported.kindLabel}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = exported.file.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onShare,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("再次分享")
                }
                OutlinedButton(
                    onClick = onOpen,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("其他应用打开")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 公共组件
// ---------------------------------------------------------------------------------------------

@Composable
private fun ToolIntroCard(
    icon: ImageVector,
    title: String,
    description: String,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                    lineHeight = 19.sp,
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(16.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
private fun BusyOverlay(message: String) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 3.dp,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "请稍候，处理完成后即可继续使用",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 分享、打开与数据整理
// ---------------------------------------------------------------------------------------------

private suspend fun shareExportFile(
    context: Context,
    repository: ScanRepository,
    exportFile: File,
    mimeType: String,
    chooserTitle: String,
    viewChooserTitle: String,
    preferViewer: Boolean,
): Boolean {
    val uri = withContext(Dispatchers.IO) {
        repository.storage.getShareUri(exportFile)
    }
    return withContext(Dispatchers.Main.immediate) {
        if (preferViewer && launchViewChooser(context, uri, exportFile.name, mimeType, viewChooserTitle)) {
            true
        } else {
            launchShareChooser(context, uri, exportFile.name, mimeType, chooserTitle)
        }
    }
}

private fun launchShareChooser(
    context: Context,
    uri: Uri,
    displayName: String,
    mimeType: String,
    chooserTitle: String,
): Boolean {
    val sendIntent = buildGrantedIntent(
        context = context,
        action = Intent.ACTION_SEND,
        uri = uri,
        displayName = displayName,
        mimeType = mimeType,
    )
    return launchChooser(context, sendIntent, chooserTitle)
}

private fun launchViewChooser(
    context: Context,
    uri: Uri,
    displayName: String,
    mimeType: String,
    chooserTitle: String,
): Boolean {
    val viewIntent = buildGrantedIntent(
        context = context,
        action = Intent.ACTION_VIEW,
        uri = uri,
        displayName = displayName,
        mimeType = mimeType,
    )
    // Android 11+ 的包可见性可能让 resolveActivity 返回 null；此时回退到 ACTION_SEND 面板。
    if (viewIntent.resolveActivity(context.packageManager) == null) return false
    return launchChooser(context, viewIntent, chooserTitle)
}

private fun buildGrantedIntent(
    context: Context,
    action: String,
    uri: Uri,
    displayName: String,
    mimeType: String,
): Intent = Intent(action).apply {
    if (action == Intent.ACTION_SEND) {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, displayName)
    } else {
        setDataAndType(uri, mimeType)
    }
    clipData = ClipData.newUri(context.contentResolver, displayName, uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private fun launchChooser(context: Context, targetIntent: Intent, chooserTitle: String): Boolean =
    try {
        context.startActivity(Intent.createChooser(targetIntent, chooserTitle))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

private fun shareChooserTitle(mimeType: String): String =
    if (mimeType == DOCX_MIME_TYPE) {
        "分享或打开 Word 文档"
    } else {
        "分享 CSV 表格（Excel / WPS）"
    }

private fun viewChooserTitle(mimeType: String): String =
    if (mimeType == DOCX_MIME_TYPE) {
        "用 Word / WPS 打开"
    } else {
        "用 Excel / WPS 打开"
    }

private fun mergeTableRows(tables: List<OfficeExportEngine.TableData>): List<List<String>> {
    val nonEmptyTables = tables
        .map { it.rows }
        .filter { it.isNotEmpty() }
    if (nonEmptyTables.isEmpty()) return emptyList()

    val columnCount = nonEmptyTables
        .flatMap { it }
        .maxOfOrNull { it.size }
        ?: 0
    if (columnCount <= 0) return emptyList()

    return nonEmptyTables.flatMap { rows ->
        rows.map { row ->
            List(columnCount) { columnIndex -> row.getOrElse(columnIndex) { "" } }
        }
    }
}

private fun sanitizeTitleInput(raw: String): String =
    raw.replace("\r", "")
        .replace("\n", "")
        .take(MAX_TITLE_INPUT_LENGTH)

private fun defaultGalleryTitle(mode: OfficeConvertMode): String {
    val stamp = fileTimestamp()
    return when (mode) {
        OfficeConvertMode.TO_WORD -> "扫描文档_$stamp"
        OfficeConvertMode.TO_EXCEL -> "识别表格_$stamp"
    }
}

private fun fileTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun formatDocumentDate(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

// ---------------------------------------------------------------------------------------------
// 页面私有模型与常量
// ---------------------------------------------------------------------------------------------

private enum class SourceOrigin {
    GALLERY,
    DOCUMENT,
}

private data class SelectedSource(
    val origin: SourceOrigin,
    val label: String,
    val imagePaths: List<String>,
)

private data class ExportedFile(
    val file: File,
    val mimeType: String,
    val kindLabel: String,
)

private data class CellPosition(
    val row: Int,
    val column: Int,
)

private const val MAX_GALLERY_IMAGES = 20
private const val MAX_THUMBNAILS = 6
private const val MAX_TITLE_INPUT_LENGTH = 120
private const val MAX_BODY_INPUT_LENGTH = 500_000

private const val EXTENSION_DOCX = "docx"
private const val EXTENSION_CSV = "csv"
private const val DEFAULT_DOCUMENT_TITLE = "未命名文档"
private const val DEFAULT_TABLE_NAME = "识别表格"

private const val DOCX_MIME_TYPE =
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
private const val CSV_MIME_TYPE = "text/csv"

private val TABLE_INDEX_COLUMN_WIDTH: Dp = 44.dp
private val TABLE_DATA_COLUMN_WIDTH: Dp = 140.dp
private val TABLE_ACTION_COLUMN_WIDTH: Dp = 52.dp
private val TABLE_HEADER_HEIGHT: Dp = 40.dp
private val TABLE_ROW_HEIGHT: Dp = 54.dp

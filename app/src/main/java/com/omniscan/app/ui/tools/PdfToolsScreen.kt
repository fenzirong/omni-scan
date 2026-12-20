package com.omniscan.app.ui.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.engine.pdf.PdfEngine
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** PDF 工具箱支持的四种处理模式。 */
enum class PdfToolMode(val title: String) {
    MERGE("PDF 合并"),
    SPLIT("PDF 拆分提取"),
    ENCRYPT("PDF 密码加密"),
    PDF_TO_DOC("PDF 转扫描文档"),
}

/**
 * 页码范围解析结果。
 *
 * [Success.pages] 已去重并按升序排列，可直接传给 [PdfEngine.splitPdfUri]。
 */
internal sealed interface PageRangeResult {
    data class Success(val pages: List<Int>) : PageRangeResult
    data class Error(val message: String) : PageRangeResult
}

/**
 * 解析形如 `1-3, 5, 7-9` 的页码范围。
 *
 * 支持中文逗号、顿号、分号、空白分隔，以及全角数字、`－`、`–`、`—`、`~`、`～`、`至`
 * 等常见写法。页码为 1-based；结果去重并升序排列。
 */
internal fun parsePageRanges(input: String, pageCount: Int?): PageRangeResult {
    val normalized = buildString(input.length) {
        for (ch in input) {
            when {
                ch in '0'..'9' -> append(ch)
                ch in '\uFF10'..'\uFF19' -> append('0' + (ch - '\uFF10'))
                ch == ',' || ch == '，' || ch == ';' || ch == '；' || ch == '、' -> append(',')
                ch == '-' || ch == '－' || ch == '–' || ch == '—' ||
                    ch == '~' || ch == '～' || ch == '至' -> append('-')
                ch.isWhitespace() -> append(' ')
                else -> return PageRangeResult.Error(
                    "无法识别字符“$ch”，请使用如 1-3, 5, 7-9 的格式",
                )
            }
        }
    }.trim()

    if (normalized.isEmpty()) {
        return PageRangeResult.Error("请输入页码范围，例如 1-3, 5, 7-9")
    }
    if (pageCount != null && pageCount <= 0) {
        return PageRangeResult.Error("该 PDF 不包含可提取的页面")
    }
    if (pageCount != null && pageCount > MAX_RANGE_PAGES) {
        return PageRangeResult.Error("PDF 页数过多，请分批提取")
    }

    val compact = normalized.replace(Regex("\\s*-\\s*"), "-")
    val tokens = compact.split(Regex("[,\\s]+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) {
        return PageRangeResult.Error("请输入页码范围，例如 1-3, 5, 7-9")
    }

    val pages = LinkedHashSet<Int>()
    for (token in tokens) {
        if (token.count { it == '-' } > 1) {
            return PageRangeResult.Error("无法识别“$token”，单个范围只能包含一个连接符")
        }
        val parts = token.split('-')
        when (parts.size) {
            1 -> {
                val page = parts[0].toIntOrNull()
                    ?: return PageRangeResult.Error("页码“${parts[0]}”无效")
                if (page < 1) return PageRangeResult.Error("页码必须从 1 开始")
                if (pageCount != null && page > pageCount) {
                    return PageRangeResult.Error("第 $page 页超出总页数 $pageCount")
                }
                pages.add(page)
            }
            2 -> {
                val start = parts[0].toIntOrNull()
                    ?: return PageRangeResult.Error("范围“$token”的起始页无效")
                val end = parts[1].toIntOrNull()
                    ?: return PageRangeResult.Error("范围“$token”的结束页无效")
                if (start < 1 || end < 1) {
                    return PageRangeResult.Error("页码必须从 1 开始")
                }
                if (start > end) {
                    return PageRangeResult.Error("范围 $start-$end 的起始页不能大于结束页")
                }
                if (end.toLong() - start.toLong() + 1L > MAX_RANGE_PAGES) {
                    return PageRangeResult.Error("单次最多提取 $MAX_RANGE_PAGES 页，请分段输入")
                }
                if (pageCount != null && end > pageCount) {
                    return PageRangeResult.Error("第 $end 页超出总页数 $pageCount")
                }
                for (page in start..end) pages.add(page)
            }
            else -> return PageRangeResult.Error("无法识别“$token”")
        }
    }

    if (pages.isEmpty()) {
        return PageRangeResult.Error("请输入有效的页码范围")
    }
    return PageRangeResult.Success(pages.sorted())
}

private const val MAX_RANGE_PAGES = 5000
private const val MAX_PDF_IMPORT_PAGES = 50
private const val PDF_IMPORT_DPI = 200f

/**
 * PDF 工具箱独立页面。
 *
 * @param mode 要打开的工具模式。
 * @param onBack 点击返回或系统返回键时调用。
 * @param onOpenDocument PDF 转扫描文档成功后回调新文档 ID，由 NavGraph 打开文档详情。
 * @param onCreateDocument 将新构建的 [ScanDocument]（含 [ScanPage] 列表）持久化并返回新文档 ID。
 * 回调在主线程调度；实现方应负责写入数据库并返回大于 0 的 ID。仅 [PdfToolMode.PDF_TO_DOC] 使用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfToolsScreen(
    mode: PdfToolMode,
    onBack: () -> Unit,
    onOpenDocument: (Long) -> Unit,
    onCreateDocument: suspend (ScanDocument) -> Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember(context) { PdfEngine(context) }
    val snackbarHostState = remember { SnackbarHostState() }
    var busyMessage by remember { mutableStateOf<String?>(null) }

    // 处理期间拦截系统返回，避免协程与结果回调落在已销毁的页面上。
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

    Scaffold(
        modifier = modifier.fillMaxSize(),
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
            when (mode) {
                PdfToolMode.MERGE -> MergePdfContent(
                    context = context,
                    engine = engine,
                    runTask = runTask,
                    showMessage = showMessage,
                )
                PdfToolMode.SPLIT -> SplitPdfContent(
                    context = context,
                    engine = engine,
                    runTask = runTask,
                    showMessage = showMessage,
                )
                PdfToolMode.ENCRYPT -> EncryptPdfContent(
                    context = context,
                    engine = engine,
                    runTask = runTask,
                    showMessage = showMessage,
                )
                PdfToolMode.PDF_TO_DOC -> PdfToDocContent(
                    context = context,
                    engine = engine,
                    runTask = runTask,
                    showMessage = showMessage,
                    onCreateDocument = onCreateDocument,
                    onOpenDocument = onOpenDocument,
                )
            }

            busyMessage?.let { message ->
                BusyOverlay(message = message)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 1. PDF 合并
// ---------------------------------------------------------------------------------------------

@Composable
private fun MergePdfContent(
    context: Context,
    engine: PdfEngine,
    runTask: (String, String, suspend () -> Unit) -> Unit,
    showMessage: (String) -> Unit,
) {
    val items = remember { mutableStateListOf<SelectedPdf>() }
    var outputName by rememberSaveable { mutableStateOf("合并文档_${fileTimestamp()}.pdf") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            var added = 0
            var skipped = 0
            for (uri in uris) {
                if (items.any { it.uri == uri }) {
                    skipped++
                } else {
                    items.add(resolvePdf(context, uri))
                    added++
                }
            }
            showMessage(
                when {
                    added > 0 && skipped > 0 -> "已添加 $added 个 PDF，跳过 $skipped 个重复文件"
                    added > 0 -> "已添加 $added 个 PDF 文件"
                    else -> "所选文件已在合并列表中"
                },
            )
        }
    }

    fun moveItem(index: Int, offset: Int) {
        val target = index + offset
        if (index in items.indices && target in items.indices) {
            val moved = items.removeAt(index)
            items.add(target, moved)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ToolIntroCard(
            icon = Icons.Rounded.MergeType,
            title = "按顺序合并多个 PDF",
            description = "添加文件后可调整先后顺序或移除单个文件，合并结果会保留各页原始尺寸。",
        )

        if (items.isEmpty()) {
            AddPdfTile(
                title = "添加 PDF 文件",
                hint = "支持一次选择多个 application/pdf",
                onClick = { picker.launch(arrayOf("application/pdf")) },
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel(
                    text = "已选文件（${items.size}）",
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("application/pdf")) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("添加")
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEachIndexed { index, item ->
                    key(item.uri.toString()) {
                        MergePdfRow(
                            index = index,
                            item = item,
                            canMoveUp = index > 0,
                            canMoveDown = index < items.lastIndex,
                            onMoveUp = { moveItem(index, -1) },
                            onMoveDown = { moveItem(index, 1) },
                            onRemove = { items.removeAt(index) },
                        )
                    }
                }
            }
            Text(
                text = "点击文件右侧的菜单可上移、下移或移除",
                modifier = Modifier.padding(horizontal = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionLabel(text = "输出设置")
        OutlinedTextField(
            value = outputName,
            onValueChange = { outputName = it.take(80) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("输出文件名") },
            placeholder = { Text("例如：合并文档.pdf") },
            singleLine = true,
            isError = outputName.isBlank(),
            supportingText = {
                Text(
                    if (outputName.isBlank()) {
                        "请输入输出文件名"
                    } else {
                        "无需手动填写 .pdf 后缀，系统会自动补全"
                    },
                )
            },
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("加密密码（可选）") },
            placeholder = { Text("留空则导出无密码 PDF") },
            singleLine = true,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) {
                            Icons.Rounded.VisibilityOff
                        } else {
                            Icons.Rounded.Visibility
                        },
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = {
                Text("填写后将为合并结果启用 128 位密码保护，请妥善保管")
            },
        )

        Button(
            onClick = {
                val sources = items.map { it.uri }
                val safeName = sanitizePdfName(outputName, "合并文档")
                val outputFile = File(ensurePdfExportDir(context), safeName)
                val effectivePassword = password.takeIf { it.isNotBlank() }
                runTask("正在合并 ${sources.size} 个 PDF…", "PDF 合并失败") {
                    engine.mergePdfUris(
                        uris = sources,
                        outputFile = outputFile,
                        password = effectivePassword,
                    )
                    password = ""
                    sharePdf(context, outputFile, "分享合并后的 PDF")
                    showMessage("已合并 ${sources.size} 个文件并生成 PDF")
                }
            },
            enabled = items.isNotEmpty() && outputName.isNotBlank(),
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
            Text("合并并分享", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun MergePdfRow(
    index: Int,
    item: SelectedPdf,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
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
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(30.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatFileSize(item.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("上移") },
                        enabled = canMoveUp,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onMoveUp()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("下移") },
                        enabled = canMoveDown,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onMoveDown()
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = {
                            Text("移除", color = MaterialTheme.colorScheme.error)
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRemove()
                        },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 2. PDF 拆分提取
// ---------------------------------------------------------------------------------------------

@Composable
private fun SplitPdfContent(
    context: Context,
    engine: PdfEngine,
    runTask: (String, String, suspend () -> Unit) -> Unit,
    showMessage: (String) -> Unit,
) {
    var selected by remember { mutableStateOf<SelectedPdf?>(null) }
    var pageCount by remember { mutableStateOf<Int?>(null) }
    var infoError by remember { mutableStateOf<String?>(null) }
    var rangeInput by rememberSaveable { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selected = resolvePdf(context, uri)
            pageCount = null
            infoError = null
            rangeInput = ""
            runTask("正在读取 PDF 页数…", "无法读取 PDF 页数") {
                try {
                    val count = engine.getPdfPageCount(uri)
                    if (count <= 0) throw IOException("该 PDF 不包含可提取的页面")
                    pageCount = count
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    infoError = t.message?.trim()?.takeIf { it.isNotEmpty() }
                        ?: "无法读取 PDF 页数，请更换文件"
                    throw t
                }
            }
        }
    }

    val parsedRange = remember(rangeInput, pageCount) {
        parsePageRanges(rangeInput, pageCount)
    }
    val rangeError = if (rangeInput.isNotBlank()) {
        (parsedRange as? PageRangeResult.Error)?.message
    } else {
        null
    }
    val pagesToExtract = (parsedRange as? PageRangeResult.Success)?.pages.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ToolIntroCard(
            icon = Icons.Rounded.CallSplit,
            title = "按页码范围提取页面",
            description = "选择 PDF 后输入页码范围，例如 1-3, 5, 7-9；提取结果会按页码升序合并为新 PDF。",
        )

        val file = selected
        if (file == null) {
            AddPdfTile(
                title = "选择 PDF 文件",
                hint = "支持 application/pdf，选择后自动读取总页数",
                onClick = { picker.launch(arrayOf("application/pdf")) },
            )
        } else {
            SelectedPdfCard(
                file = file,
                subtitle = when {
                    pageCount != null -> "共 $pageCount 页 · ${formatFileSize(file.sizeBytes)}"
                    infoError != null -> "读取页数失败：$infoError"
                    else -> "正在读取页数…"
                },
                onReplace = { picker.launch(arrayOf("application/pdf")) },
            )
            OutlinedTextField(
                value = rangeInput,
                onValueChange = { rangeInput = it.take(120) },
                modifier = Modifier.fillMaxWidth(),
                enabled = pageCount != null,
                label = { Text("页码范围") },
                placeholder = { Text("例如：1-3, 5, 7-9") },
                singleLine = true,
                isError = rangeError != null,
                supportingText = {
                    Text(
                        text = when {
                            pageCount == null -> "请先选择可正常读取的 PDF 文件"
                            rangeInput.isBlank() -> "示例：1-3, 5, 7-9（支持中文逗号、顿号与“至”）"
                            rangeError != null -> rangeError
                            else -> "已解析 ${pagesToExtract.size} 页，重复页码会自动去重"
                        },
                    )
                },
            )

            if (pageCount != null && rangeError == null && pagesToExtract.isNotEmpty()) {
                val preview = pagesToExtract.take(24).joinToString("、")
                val summary = if (pagesToExtract.size > 24) {
                    "将提取 ${pagesToExtract.size} 页：$preview 等"
                } else {
                    "将提取 ${pagesToExtract.size} 页：$preview"
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            lineHeight = 21.sp,
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                val file = selected
                val pages = pagesToExtract
                if (file != null && pageCount != null && pages.isNotEmpty()) {
                    val outputFile = File(ensurePdfExportDir(context), "提取_${fileTimestamp()}.pdf")
                    runTask("正在提取 ${pages.size} 页…", "PDF 拆分提取失败") {
                        engine.splitPdfUri(
                            uri = file.uri,
                            pageRanges = pages,
                            outputFile = outputFile,
                        )
                        sharePdf(context, outputFile, "分享提取后的 PDF")
                        showMessage("已提取 ${pages.size} 页并生成 PDF")
                    }
                }
            },
            enabled = selected != null &&
                pageCount != null &&
                parsedRange is PageRangeResult.Success &&
                pagesToExtract.isNotEmpty(),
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
            Text("提取并分享", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// 3. PDF 密码加密
// ---------------------------------------------------------------------------------------------

@Composable
private fun EncryptPdfContent(
    context: Context,
    engine: PdfEngine,
    runTask: (String, String, suspend () -> Unit) -> Unit,
    showMessage: (String) -> Unit,
) {
    var selected by remember { mutableStateOf<SelectedPdf?>(null) }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selected = resolvePdf(context, uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ToolIntroCard(
            icon = Icons.Rounded.Lock,
            title = "为 PDF 设置打开密码",
            description = "选择 PDF 并输入密码，将生成 128 位加密的新文件；打开或编辑时需要输入该密码。",
        )

        val file = selected
        if (file == null) {
            AddPdfTile(
                title = "选择 PDF 文件",
                hint = "仅支持 application/pdf",
                onClick = { picker.launch(arrayOf("application/pdf")) },
            )
        } else {
            SelectedPdfCard(
                file = file,
                onReplace = { picker.launch(arrayOf("application/pdf")) },
            )
        }

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("加密密码") },
            placeholder = { Text("请输入要设置的打开密码") },
            singleLine = true,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) {
                            Icons.Rounded.VisibilityOff
                        } else {
                            Icons.Rounded.Visibility
                        },
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = {
                Text("请妥善保管密码；文件加密后无法通过忘记密码恢复")
            },
        )

        Button(
            onClick = {
                val file = selected
                val secret = password
                if (file != null && secret.isNotBlank()) {
                    val outputFile = File(
                        ensurePdfExportDir(context),
                        "加密_${fileTimestamp()}.pdf",
                    )
                    runTask("正在加密 PDF…", "PDF 加密失败") {
                        engine.encryptPdfUri(
                            uri = file.uri,
                            userPassword = secret,
                            outputFile = outputFile,
                        )
                        password = ""
                        sharePdf(context, outputFile, "分享加密后的 PDF")
                        showMessage("已生成 128 位加密 PDF，请输入密码打开")
                    }
                }
            },
            enabled = selected != null && password.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("加密并分享", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// 4. PDF 转扫描文档
// ---------------------------------------------------------------------------------------------

@Composable
private fun PdfToDocContent(
    context: Context,
    engine: PdfEngine,
    runTask: (String, String, suspend () -> Unit) -> Unit,
    showMessage: (String) -> Unit,
    onCreateDocument: suspend (ScanDocument) -> Long,
    onOpenDocument: (Long) -> Unit,
) {
    var selected by remember { mutableStateOf<SelectedPdf?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selected = resolvePdf(context, uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ToolIntroCard(
            icon = Icons.Rounded.PictureAsPdf,
            title = "将 PDF 转为可编辑扫描文档",
            description = "每一页会按 200 DPI 渲染为高清图片，并创建为新的应用内扫描文档，可继续裁剪、增强与批注（最多导入前 $MAX_PDF_IMPORT_PAGES 页）。",
        )

        val file = selected
        if (file == null) {
            AddPdfTile(
                title = "选择 PDF 文件",
                hint = "选择后将自动渲染并创建扫描文档",
                onClick = { picker.launch(arrayOf("application/pdf")) },
            )
        } else {
            SelectedPdfCard(
                file = file,
                subtitle = "${formatFileSize(file.sizeBytes)} · 最多导入前 $MAX_PDF_IMPORT_PAGES 页",
                onReplace = { picker.launch(arrayOf("application/pdf")) },
            )
        }

        Button(
            onClick = {
                val file = selected
                if (file != null) {
                    val unique = "${fileTimestamp()}_${System.nanoTime()}"
                    val outputDir = File(File(context.filesDir, "imports"), "pdf_$unique")
                    runTask("正在渲染 PDF 页面…", "PDF 导入失败") {
                        var shouldCleanOutput = true
                        try {
                            val imageFiles = engine.renderPdfToBitmaps(
                                uri = file.uri,
                                outputDir = outputDir,
                                maxPages = MAX_PDF_IMPORT_PAGES,
                                dpi = PDF_IMPORT_DPI,
                            )
                            if (imageFiles.isEmpty()) {
                                throw IOException("未能从该 PDF 渲染出任何页面")
                            }

                            val now = System.currentTimeMillis()
                            val title = file.name
                                .replace(Regex("(?i)\\.pdf$"), "")
                                .trim()
                                .ifBlank { "导入文档" }
                                .take(80)
                            val pages = imageFiles.mapIndexed { index, imageFile ->
                                ScanPage(
                                    documentId = 0L,
                                    pageIndex = index,
                                    originalImagePath = imageFile.absolutePath,
                                    processedImagePath = imageFile.absolutePath,
                                    filterType = FilterType.ORIGINAL,
                                    corners = CornerPoints.FULL,
                                    createdAt = now,
                                )
                            }
                            val document = ScanDocument(
                                title = title,
                                coverImagePath = imageFiles.first().absolutePath,
                                pageCount = pages.size,
                                createdAt = now,
                                updatedAt = now,
                                pages = pages,
                            )

                            val docId = onCreateDocument(document)
                            if (docId <= 0L) throw IOException("保存扫描文档失败")
                            shouldCleanOutput = false
                            onOpenDocument(docId)
                            showMessage("已导入 ${pages.size} 页扫描文档")
                        } finally {
                            if (shouldCleanOutput) {
                                runCatching { outputDir.deleteRecursively() }
                            }
                        }
                    }
                }
            },
            enabled = selected != null,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.PictureAsPdf,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("导入为扫描文档", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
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
private fun AddPdfTile(
    title: String,
    hint: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.UploadFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun SelectedPdfCard(
    file: SelectedPdf,
    subtitle: String? = null,
    onReplace: (() -> Unit)? = null,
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 14.dp,
                    top = 12.dp,
                    bottom = 12.dp,
                    end = if (onReplace != null) 4.dp else 14.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PictureAsPdf,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle ?: formatFileSize(file.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onReplace != null) {
                TextButton(onClick = onReplace) {
                    Text("更换")
                }
            }
        }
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
// 本文件私有数据与工具函数
// ---------------------------------------------------------------------------------------------

private data class SelectedPdf(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long?,
)

private fun resolvePdf(context: Context, uri: Uri): SelectedPdf {
    var displayName: String? = null
    var sizeBytes: Long? = null
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    displayName = cursor.getString(nameIndex)
                }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    val value = cursor.getLong(sizeIndex)
                    if (value >= 0L) sizeBytes = value
                }
            }
        }
    }
    val fallback = uri.lastPathSegment
        ?.substringAfterLast('/')
        ?.takeIf { it.isNotBlank() }
        ?: "未命名 PDF.pdf"
    val rawName = displayName?.takeIf { it.isNotBlank() } ?: fallback
    val name = if (rawName.endsWith(".pdf", ignoreCase = true)) rawName else "$rawName.pdf"
    return SelectedPdf(uri = uri, name = name, sizeBytes = sizeBytes)
}

private fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes < 0L) return "大小未知"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

private fun sanitizePdfName(raw: String, fallbackStem: String): String {
    val base = raw.trim()
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .trim()
        .trimEnd('.', ' ')
        .replace(Regex("(?i)\\.pdf$"), "")
        .ifBlank { fallbackStem }
        .take(80)
        .ifBlank { fallbackStem }
    return "$base.pdf"
}

private fun ensurePdfExportDir(context: Context): File =
    File(context.cacheDir, "exports").apply { mkdirs() }

private fun fileTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun sharePdf(context: Context, file: File, chooserTitle: String) {
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "PDF", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(sendIntent, chooserTitle))
    } catch (e: ActivityNotFoundException) {
        throw IllegalStateException("未找到可用于分享 PDF 的应用", e)
    }
}

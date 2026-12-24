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
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniscan.app.data.model.WatermarkConfig
import com.omniscan.app.data.storage.FileStorageManager
import com.omniscan.app.engine.pdf.PdfAdvancedEngine
import com.omniscan.app.engine.pdf.PdfAdvancedEngine.CompressResult
import com.omniscan.app.engine.pdf.PdfAdvancedEngine.CompressionLevel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 高阶 PDF 工具箱支持的三种模式。 */
enum class PdfAdvancedMode(val title: String) {
    COMPRESS("PDF 压缩瘦身"),
    DECRYPT("PDF 解密去密码"),
    PAGE_NUM_WATERMARK("PDF 加页码与水印"),
}

private data class AdvancedPdfFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long?,
)

private data class WatermarkOutcome(
    val file: File,
    val summary: String,
)

private const val PAGE_NUMBER_SLASH = "%d / %d"
private const val PAGE_NUMBER_DASH = "- %d -"
private val WATERMARK_COLOR_ARGB = 0xFF5B6471.toInt()

/**
 * OmniScan v2.0 高阶 PDF 工具界面。
 *
 * - [PdfAdvancedMode.COMPRESS]：选文件 → 三档压缩等级 → 逐页进度 → 原/新体积对比与一键分享；
 * - [PdfAdvancedMode.DECRYPT]：选加密文件 → 输入原密码（可显隐）→ 解锁去密码并分享；
 * - [PdfAdvancedMode.PAGE_NUM_WATERMARK]：选文件 → 页码样式与防盗用水印设置 → 处理并分享。
 *
 * 所有耗时处理由 [PdfAdvancedEngine] 在 IO 线程完成，结果文件由 [FileStorageManager] 创建、
 * 通过其 FileProvider 授权分享。处理期间会拦截返回操作并显示进度遮罩。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfAdvancedToolsScreen(
    mode: PdfAdvancedMode,
    pdfAdvancedEngine: PdfAdvancedEngine,
    storage: FileStorageManager,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var isProcessing by remember(mode) { mutableStateOf(false) }
    var busyLabel by remember(mode) { mutableStateOf("") }
    val progress = remember(mode) { MutableStateFlow(0 to 0) }
    val progressPair by progress.collectAsState()

    // 处理中拦截返回，避免页面销毁导致处理被意外中断或结果丢失。
    BackHandler(enabled = isProcessing) { }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = mode.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "OmniScan 高阶 PDF 工具",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        enabled = !isProcessing,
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
            key(mode) {
                when (mode) {
                    PdfAdvancedMode.COMPRESS -> CompressPdfContent(
                        context = context,
                        storage = storage,
                        engine = pdfAdvancedEngine,
                        processing = isProcessing,
                        onProcessingChange = { isProcessing = it },
                        onBusyLabelChange = { busyLabel = it },
                        onProgressChange = { done, total -> progress.value = done to total },
                        snackbarHostState = snackbarHostState,
                    )

                    PdfAdvancedMode.DECRYPT -> DecryptPdfContent(
                        context = context,
                        storage = storage,
                        engine = pdfAdvancedEngine,
                        processing = isProcessing,
                        onProcessingChange = { isProcessing = it },
                        onBusyLabelChange = { busyLabel = it },
                        snackbarHostState = snackbarHostState,
                    )

                    PdfAdvancedMode.PAGE_NUM_WATERMARK -> PageNumberWatermarkContent(
                        context = context,
                        storage = storage,
                        engine = pdfAdvancedEngine,
                        processing = isProcessing,
                        onProcessingChange = { isProcessing = it },
                        onBusyLabelChange = { busyLabel = it },
                        snackbarHostState = snackbarHostState,
                    )
                }
            }

            if (isProcessing) {
                val done = progressPair.first
                val total = progressPair.second
                val detail = when {
                    mode != PdfAdvancedMode.COMPRESS -> "请稍候，处理完成后即可继续使用"
                    total > 0 && done == 0 -> "共 $total 页，正在准备第 1 页…"
                    total > 0 -> "正在压缩第 ${done.coerceIn(1, total)} / $total 页"
                    else -> "正在读取页面并准备压缩…"
                }
                BusyOverlay(
                    title = busyLabel.ifBlank { "正在处理…" },
                    detail = detail,
                    progress = if (mode == PdfAdvancedMode.COMPRESS && total > 0) {
                        (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 1. 压缩瘦身
// ---------------------------------------------------------------------------------------------

@Composable
private fun CompressPdfContent(
    context: Context,
    storage: FileStorageManager,
    engine: PdfAdvancedEngine,
    processing: Boolean,
    onProcessingChange: (Boolean) -> Unit,
    onBusyLabelChange: (String) -> Unit,
    onProgressChange: (Int, Int) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<AdvancedPdfFile?>(null) }
    var level by rememberSaveable { mutableStateOf(CompressionLevel.BALANCED) }
    var result by remember { mutableStateOf<CompressResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selected = resolveAdvancedPdf(context, uri)
            result = null
            errorMessage = null
            onProgressChange(0, 0)
        }
    }
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AdvancedHeroCard(
            icon = Icons.Rounded.AutoAwesome,
            title = "把大体积 PDF 轻松变小",
            description = "逐页按所选清晰度重新渲染并压缩编码，生成一份全新的瘦身 PDF；原文件保持不变。",
        )

        SectionLabel(text = "选择 PDF 文件")
        val file = selected
        if (file == null) {
            PdfPickerCard(
                title = "选择要压缩的 PDF",
                hint = "支持 application/pdf，选择后显示原文件大小",
                enabled = !processing,
                onClick = { picker.launch(arrayOf("application/pdf")) },
            )
        } else {
            SelectedPdfCard(
                file = file,
                enabled = !processing,
                onReplace = {
                    result = null
                    errorMessage = null
                    picker.launch(arrayOf("application/pdf"))
                },
            )
        }

        SectionLabel(text = "选择压缩等级")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CompressionLevel.entries.forEach { option ->
                CompressionLevelCard(
                    level = option,
                    selected = option == level,
                    enabled = !processing,
                    onClick = {
                        if (option != level) {
                            level = option
                            result = null
                            errorMessage = null
                        }
                    },
                )
            }
        }

        errorMessage?.let { message ->
            InlineErrorBanner(message = message)
        }

        result?.let { compressed ->
            val savedBytes = compressed.originalBytes - compressed.compressedBytes
            val savedPercent = if (compressed.originalBytes > 0L) {
                savedBytes.toDouble() / compressed.originalBytes.toDouble() * 100.0
            } else {
                0.0
            }
            val isSmaller = savedBytes > 0L
            val isLarger = savedBytes < 0L
            SuccessResultCard(
                title = "压缩完成",
                subtitle = "共处理 ${compressed.pageCount} 页，原文件已保留",
                shareLabel = "一键分享压缩后的 PDF",
                onShare = {
                    try {
                        sharePdf(
                            context = context,
                            storage = storage,
                            file = compressed.outputFile,
                            chooserTitle = "分享压缩后的 PDF",
                        )
                    } catch (e: Exception) {
                        showMessage(
                            e.message?.trim()?.takeIf { it.isNotEmpty() }
                                ?: "分享失败，请重试",
                        )
                    }
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "原文件",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = formatBytes(compressed.originalBytes),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "变化为",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = "压缩后",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = formatBytes(compressed.compressedBytes),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val badgeColor = when {
                        isSmaller -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        isLarger -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val badgeTextColor = when {
                        isSmaller -> MaterialTheme.colorScheme.primary
                        isLarger -> MaterialTheme.colorScheme.onErrorContainer
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val badgeText = when {
                        isSmaller -> "节省 ${formatPercent(savedPercent)}"
                        isLarger -> "体积增加 ${formatPercent(-savedPercent)}"
                        else -> "体积无变化"
                    }
                    Surface(
                        shape = CircleShape,
                        color = badgeColor,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (isLarger) {
                                    Icons.Rounded.ErrorOutline
                                } else {
                                    Icons.Rounded.AutoAwesome
                                },
                                contentDescription = null,
                                tint = badgeTextColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = badgeTextColor,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "已生成新文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Button(
            onClick = {
                val source = selected ?: return@Button
                val outputFile = try {
                    storage.createExportFile("压缩_${fileTimestamp()}", "pdf")
                } catch (t: Throwable) {
                    showMessage("无法创建输出文件，请检查存储空间后重试")
                    return@Button
                }
                result = null
                errorMessage = null
                onProgressChange(0, 0)
                onBusyLabelChange("正在压缩 PDF")
                onProcessingChange(true)
                scope.launch {
                    var completed = false
                    try {
                        val compressed = engine.compressPdfUri(
                            uri = source.uri,
                            outputFile = outputFile,
                            level = level,
                            onProgress = { done, total -> onProgressChange(done, total) },
                        )
                        completed = true
                        result = compressed
                        showMessage(
                            "压缩完成，共处理 ${compressed.pageCount} 页",
                        )
                    } catch (e: CancellationException) {
                        if (!completed) storage.deleteFileQuietly(outputFile.absolutePath)
                        throw e
                    } catch (t: Throwable) {
                        if (!completed) storage.deleteFileQuietly(outputFile.absolutePath)
                        val message = t.message?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "PDF 压缩失败，请更换文件后重试"
                        errorMessage = message
                        showMessage(message)
                    } finally {
                        onProcessingChange(false)
                    }
                }
            },
            enabled = selected != null && !processing,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (result == null) "开始压缩" else "再次压缩",
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// 2. 解密去密码
// ---------------------------------------------------------------------------------------------

@Composable
private fun DecryptPdfContent(
    context: Context,
    storage: FileStorageManager,
    engine: PdfAdvancedEngine,
    processing: Boolean,
    onProcessingChange: (Boolean) -> Unit,
    onBusyLabelChange: (String) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<AdvancedPdfFile?>(null) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<File?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selected = resolveAdvancedPdf(context, uri)
            password = ""
            passwordVisible = false
            result = null
            errorMessage = null
        }
    }
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AdvancedHeroCard(
            icon = Icons.Rounded.LockOpen,
            title = "移除 PDF 打开密码",
            description = "输入原密码后生成无密码副本。整个过程仅在本机完成，密码不会写入结果文件，也不会上传。",
        )

        SectionLabel(text = "选择加密 PDF")
        val file = selected
        if (file == null) {
            PdfPickerCard(
                title = "选择需要解密的 PDF",
                hint = "支持带打开密码或权限限制的 application/pdf",
                enabled = !processing,
                onClick = { picker.launch(arrayOf("application/pdf")) },
            )
        } else {
            SelectedPdfCard(
                file = file,
                enabled = !processing,
                onReplace = {
                    password = ""
                    passwordVisible = false
                    result = null
                    errorMessage = null
                    picker.launch(arrayOf("application/pdf"))
                },
            )
        }

        SectionLabel(text = "输入原密码")
        OutlinedTextField(
            value = password,
            onValueChange = { value ->
                password = value
                result = null
                errorMessage = null
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !processing,
            label = { Text("原 PDF 密码") },
            placeholder = { Text("请输入打开该 PDF 时使用的密码") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                )
            },
            trailingIcon = {
                IconButton(
                    onClick = { passwordVisible = !passwordVisible },
                    enabled = !processing,
                ) {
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
            singleLine = true,
            isError = errorMessage != null,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            shape = RoundedCornerShape(16.dp),
            supportingText = {
                Text(
                    if (errorMessage != null) {
                        "请检查密码后重新尝试"
                    } else {
                        "密码仅用于本次本地解密，处理完成后会自动清空"
                    },
                )
            },
        )

        errorMessage?.let { message ->
            InlineErrorBanner(message = message)
        }

        result?.let { unlocked ->
            SuccessResultCard(
                title = "密码保护已移除",
                subtitle = unlocked.name,
                shareLabel = "分享无密码 PDF",
                onShare = {
                    try {
                        sharePdf(
                            context = context,
                            storage = storage,
                            file = unlocked,
                            chooserTitle = "分享无密码 PDF",
                        )
                    } catch (e: Exception) {
                        showMessage(
                            e.message?.trim()?.takeIf { it.isNotEmpty() }
                                ?: "分享失败，请重试",
                        )
                    }
                },
            ) {
                OutputFileRow(file = unlocked)
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "现在可以直接打开和转发这份 PDF，无需再次输入密码。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 21.sp,
                )
            }
        }

        Button(
            onClick = {
                val source = selected ?: return@Button
                val secret = password
                val outputFile = try {
                    storage.createExportFile("已解密_${fileTimestamp()}", "pdf")
                } catch (t: Throwable) {
                    showMessage("无法创建输出文件，请检查存储空间后重试")
                    return@Button
                }
                result = null
                errorMessage = null
                onBusyLabelChange("正在解密 PDF")
                onProcessingChange(true)
                scope.launch {
                    var completed = false
                    try {
                        val unlocked = engine.decryptPdfUri(
                            uri = source.uri,
                            password = secret,
                            outputFile = outputFile,
                        )
                        completed = true
                        result = unlocked
                        password = ""
                        passwordVisible = false
                        val shareFailure = try {
                            sharePdf(
                                context = context,
                                storage = storage,
                                file = unlocked,
                                chooserTitle = "分享无密码 PDF",
                            )
                            null
                        } catch (e: Exception) {
                            e.message?.trim()?.takeIf { it.isNotEmpty() }
                                ?: "分享失败，请点击下方按钮重试"
                        }
                        showMessage(
                            shareFailure ?: "密码已移除，可直接分享或打开",
                        )
                    } catch (e: CancellationException) {
                        if (!completed) storage.deleteFileQuietly(outputFile.absolutePath)
                        throw e
                    } catch (t: Throwable) {
                        if (!completed) storage.deleteFileQuietly(outputFile.absolutePath)
                        val message = t.message?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "解密失败，请检查原密码后重试"
                        errorMessage = message
                        showMessage(message)
                    } finally {
                        onProcessingChange(false)
                    }
                }
            },
            enabled = selected != null && password.isNotBlank() && !processing,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.LockOpen,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (result == null) "解锁并移除密码" else "再次解锁",
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// 3. 页码与文字水印
// ---------------------------------------------------------------------------------------------

@Composable
private fun PageNumberWatermarkContent(
    context: Context,
    storage: FileStorageManager,
    engine: PdfAdvancedEngine,
    processing: Boolean,
    onProcessingChange: (Boolean) -> Unit,
    onBusyLabelChange: (String) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<AdvancedPdfFile?>(null) }
    var addPageNumbers by rememberSaveable { mutableStateOf(true) }
    var numberFormat by rememberSaveable { mutableStateOf(PAGE_NUMBER_SLASH) }
    var watermarkEnabled by rememberSaveable { mutableStateOf(true) }
    var watermarkText by rememberSaveable { mutableStateOf("仅供办理业务使用") }
    var watermarkAlpha by rememberSaveable { mutableStateOf(0.25f) }
    var result by remember { mutableStateOf<WatermarkOutcome?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selected = resolveAdvancedPdf(context, uri)
            result = null
            errorMessage = null
        }
    }
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val watermarkInvalid = watermarkEnabled && watermarkText.isBlank()
    val hasWatermarkText = watermarkEnabled && watermarkText.isNotBlank()
    val hasAnyEffect = addPageNumbers || hasWatermarkText
    val numberSample = if (numberFormat == PAGE_NUMBER_DASH) "- 1 -" else "1 / 10"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AdvancedHeroCard(
            icon = Icons.Rounded.BrandingWatermark,
            title = "为 PDF 添加页码与防盗水印",
            description = "页码使用矢量字体无损叠加，清晰锐利；中文水印逐页渲染，确保字形完整、清晰不乱码。",
        )

        SectionLabel(text = "选择 PDF 文件")
        val file = selected
        if (file == null) {
            PdfPickerCard(
                title = "选择要处理的 PDF",
                hint = "支持 application/pdf，可同时添加页码与中文水印",
                enabled = !processing,
                onClick = { picker.launch(arrayOf("application/pdf")) },
            )
        } else {
            SelectedPdfCard(
                file = file,
                enabled = !processing,
                onReplace = {
                    result = null
                    errorMessage = null
                    picker.launch(arrayOf("application/pdf"))
                },
            )
        }

        SectionLabel(text = "页码设置")
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
            ),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                SettingSwitchRow(
                    icon = Icons.Rounded.TextFields,
                    title = "添加底部页码",
                    description = "每页底部居中显示，自动适配页面旋转方向",
                    checked = addPageNumbers,
                    enabled = !processing,
                    onCheckedChange = {
                        addPageNumbers = it
                        result = null
                        errorMessage = null
                    },
                )
                if (addPageNumbers) {
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "页码样式",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PageNumberStyleChip(
                            sample = "1 / 10",
                            selected = numberFormat == PAGE_NUMBER_SLASH,
                            enabled = !processing,
                            onClick = {
                                numberFormat = PAGE_NUMBER_SLASH
                                result = null
                                errorMessage = null
                            },
                        )
                        PageNumberStyleChip(
                            sample = "- 1 -",
                            selected = numberFormat == PAGE_NUMBER_DASH,
                            enabled = !processing,
                            onClick = {
                                numberFormat = PAGE_NUMBER_DASH
                                result = null
                                errorMessage = null
                            },
                        )
                    }
                }
            }
        }

        SectionLabel(text = "防盗用水印")
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
            ),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                SettingSwitchRow(
                    icon = Icons.Rounded.BrandingWatermark,
                    title = "启用文字水印",
                    description = "整页斜向平铺，适合证件、合同与内部资料",
                    checked = watermarkEnabled,
                    enabled = !processing,
                    onCheckedChange = {
                        watermarkEnabled = it
                        result = null
                        errorMessage = null
                    },
                )
                if (watermarkEnabled) {
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = watermarkText,
                        onValueChange = { value ->
                            watermarkText = value.take(32)
                            result = null
                            errorMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !processing,
                        label = { Text("水印文案") },
                        placeholder = { Text("例如：仅供办理业务使用") },
                        singleLine = true,
                        isError = watermarkText.isBlank(),
                        shape = RoundedCornerShape(14.dp),
                        supportingText = {
                            Text(
                                if (watermarkText.isBlank()) {
                                    "请输入水印文案，支持中文与英文"
                                } else {
                                    "${watermarkText.length} / 32 · 支持中文与英文"
                                },
                            )
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "水印透明度",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${(watermarkAlpha * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = watermarkAlpha,
                        onValueChange = { value ->
                            watermarkAlpha = value
                            result = null
                            errorMessage = null
                        },
                        valueRange = 0.10f..0.60f,
                        steps = 9,
                        enabled = !processing,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "更淡",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "更醒目",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        SectionLabel(text = "效果预览")
        WatermarkPreview(
            addPageNumbers = addPageNumbers,
            numberSample = numberSample,
            watermarkEnabled = hasWatermarkText,
            watermarkText = watermarkText,
            watermarkAlpha = watermarkAlpha,
        )
        if (!hasAnyEffect || watermarkInvalid) {
            Text(
                text = if (watermarkInvalid) {
                    "请输入水印文案，或关闭文字水印后再处理。"
                } else {
                    "请至少启用页码或文字水印中的一项。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        errorMessage?.let { message ->
            InlineErrorBanner(message = message)
        }

        result?.let { outcome ->
            SuccessResultCard(
                title = "页码与水印已添加",
                subtitle = outcome.file.name,
                shareLabel = "一键分享处理后的 PDF",
                onShare = {
                    try {
                        sharePdf(
                            context = context,
                            storage = storage,
                            file = outcome.file,
                            chooserTitle = "分享处理后的 PDF",
                        )
                    } catch (e: Exception) {
                        showMessage(
                            e.message?.trim()?.takeIf { it.isNotEmpty() }
                                ?: "分享失败，请重试",
                        )
                    }
                },
            ) {
                OutputFileRow(file = outcome.file)
                Spacer(Modifier.height(10.dp))
                Text(
                    text = outcome.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp,
                )
            }
        }

        Button(
            onClick = {
                val source = selected ?: return@Button
                val trimmedWatermark = watermarkText.trim()
                val watermark = if (watermarkEnabled) {
                    WatermarkConfig(
                        enabled = true,
                        text = trimmedWatermark,
                        alpha = watermarkAlpha.coerceIn(0.05f, 0.8f),
                        textSizeSp = 22f,
                        angleDeg = -28f,
                        tile = true,
                        colorArgb = WATERMARK_COLOR_ARGB,
                    )
                } else {
                    null
                }
                val formatForRun = if (addPageNumbers) numberFormat else PAGE_NUMBER_SLASH
                val summary = buildString {
                    append(
                        if (addPageNumbers) "页码样式：$numberSample" else "未添加页码",
                    )
                    append(" · ")
                    append(
                        if (watermark != null) "水印：${watermark.text}" else "未添加水印",
                    )
                }
                val outputFile = try {
                    storage.createExportFile("页码水印_${fileTimestamp()}", "pdf")
                } catch (t: Throwable) {
                    showMessage("无法创建输出文件，请检查存储空间后重试")
                    return@Button
                }
                result = null
                errorMessage = null
                onBusyLabelChange("正在添加页码与水印")
                onProcessingChange(true)
                scope.launch {
                    var completed = false
                    try {
                        val output = engine.addPageNumbersAndWatermark(
                            uri = source.uri,
                            outputFile = outputFile,
                            addPageNumbers = addPageNumbers,
                            pageNumberFormat = formatForRun,
                            watermark = watermark,
                        )
                        completed = true
                        result = WatermarkOutcome(file = output, summary = summary)
                        val shareFailure = try {
                            sharePdf(
                                context = context,
                                storage = storage,
                                file = output,
                                chooserTitle = "分享处理后的 PDF",
                            )
                            null
                        } catch (e: Exception) {
                            e.message?.trim()?.takeIf { it.isNotEmpty() }
                                ?: "分享失败，请点击下方按钮重试"
                        }
                        showMessage(
                            shareFailure ?: "处理完成，已生成可分享的 PDF",
                        )
                    } catch (e: CancellationException) {
                        if (!completed) storage.deleteFileQuietly(outputFile.absolutePath)
                        throw e
                    } catch (t: Throwable) {
                        if (!completed) storage.deleteFileQuietly(outputFile.absolutePath)
                        val message = t.message?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "添加页码或水印失败，请更换文件后重试"
                        errorMessage = message
                        showMessage(message)
                    } finally {
                        onProcessingChange(false)
                    }
                }
            },
            enabled = selected != null && hasAnyEffect && !watermarkInvalid && !processing,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Share,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (result == null) "一键处理并分享" else "再次处理并分享",
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// 公共组件
// ---------------------------------------------------------------------------------------------

@Composable
private fun AdvancedHeroCard(
    icon: ImageVector,
    title: String,
    description: String,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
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
private fun PdfPickerCard(
    title: String,
    hint: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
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
    file: AdvancedPdfFile,
    enabled: Boolean,
    onReplace: () -> Unit,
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
                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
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
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "原文件大小：${formatBytes(file.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(
                onClick = onReplace,
                enabled = enabled,
            ) {
                Text("更换")
            }
        }
    }
}

@Composable
private fun CompressionLevelCard(
    level: CompressionLevel,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = selected,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onClick,
                )
                .padding(start = 6.dp, top = 12.dp, bottom = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                enabled = enabled,
            )
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = level.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = level.desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
            ) {
                Text(
                    text = "${(level.jpegQuality * 100f).roundToInt()}%",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun SuccessResultCard(
    title: String,
    subtitle: String,
    shareLabel: String,
    onShare: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            content()
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onShare,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = shareLabel,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun OutputFileRow(file: File) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PictureAsPdf,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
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
                    text = formatBytes(file.length()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InlineErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun PageNumberStyleChip(
    sample: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        border = BorderStroke(
            1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = sample,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun WatermarkPreview(
    addPageNumbers: Boolean,
    numberSample: String,
    watermarkEnabled: Boolean,
    watermarkText: String,
    watermarkAlpha: Float,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
        shadowElevation = 2.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(18.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(128.dp)
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFFD4DAE2)),
                )
                Spacer(Modifier.height(11.dp))
                Box(
                    modifier = Modifier
                        .width(190.dp)
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFFE7EBF0)),
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .width(150.dp)
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFFE7EBF0)),
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .width(172.dp)
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFFE7EBF0)),
                )
            }
            if (watermarkEnabled && watermarkText.isNotBlank()) {
                Text(
                    text = watermarkText.trim(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .rotate(-24f),
                    color = Color(WATERMARK_COLOR_ARGB).copy(
                        alpha = watermarkAlpha.coerceIn(0f, 1f),
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (addPageNumbers) {
                Text(
                    text = numberSample,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF525A66),
                )
            }
        }
    }
}

@Composable
private fun BusyOverlay(
    title: String,
    detail: String,
    progress: Float?,
) {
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 文件选择、格式化与分享
// ---------------------------------------------------------------------------------------------

private fun resolveAdvancedPdf(context: Context, uri: Uri): AdvancedPdfFile {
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
    if (sizeBytes == null) {
        sizeBytes = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                descriptor.length.takeIf { it >= 0L }
            }
        }.getOrNull()
    }
    val fallback = uri.lastPathSegment
        ?.substringAfterLast('/')
        ?.takeIf { it.isNotBlank() }
        ?: "未命名.pdf"
    val rawName = displayName?.takeIf { it.isNotBlank() } ?: fallback
    val name = if (rawName.endsWith(".pdf", ignoreCase = true)) rawName else "$rawName.pdf"
    return AdvancedPdfFile(uri = uri, name = name, sizeBytes = sizeBytes)
}

private fun formatBytes(bytes: Long?): String {
    if (bytes == null || bytes < 0L) return "大小未知"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

private fun formatPercent(value: Double): String =
    String.format(Locale.US, "%.1f%%", value.coerceAtLeast(0.0))

private fun fileTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun sharePdf(
    context: Context,
    storage: FileStorageManager,
    file: File,
    chooserTitle: String,
) {
    val uri = storage.getShareUri(file)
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

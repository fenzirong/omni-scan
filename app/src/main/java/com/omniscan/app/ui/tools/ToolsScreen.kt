package com.omniscan.app.ui.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.ViewStream
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.omniscan.app.data.model.ExportOptions
import com.omniscan.app.data.model.PdfPageSize
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.engine.cv.PageComposer
import com.omniscan.app.engine.ocr.OcrEngine
import com.omniscan.app.engine.pdf.PdfEngine
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 全能扫描王风格「工具箱」Tab。
 *
 * 页面自身不持有导航控制器：所有跨页面动作都通过回调交给 NavGraph 统一分发。
 * 「图片转 PDF」「图片文字提取」「长图拼接」在本页内完成；
 * 「PDF 合并 / 拆分 / 加密 / 导入转文档」统一通过 [onOpenPdfTools] 打开 [PdfToolsScreen]。
 *
 * @param onOpenIdCardScan 打开证件双面扫描。
 * @param onOpenBatchScan 打开连续批量扫描。
 * @param onOpenPdfTools 打开 PDF 工具页，并指定 [PdfToolMode]。
 * @param onOpenQrScanner 打开独立的二维码 / 条码扫码页。
 * @param onOpenExamEraser 打开试卷去手写。
 * @param onOpenBookSplit 打开书籍双页拆分。
 * @param onOpenSmartCounter 打开智能拍图计数。
 * @param onOpenOfficeConvert 打开 Office 转换页，并指定 [OfficeConvertMode]。
 * @param onOpenPdfAdvanced 打开 PDF 高阶工具页，并指定 [PdfAdvancedMode]。
 * @param onOpenSettings 打开设置中心。
 * @param onOpenIdPhoto 打开智能证件照制作。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    onOpenIdCardScan: () -> Unit,
    onOpenBatchScan: () -> Unit,
    onOpenPdfTools: (PdfToolMode) -> Unit,
    onOpenQrScanner: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenExamEraser: () -> Unit = {},
    onOpenBookSplit: () -> Unit = {},
    onOpenSmartCounter: () -> Unit = {},
    onOpenOfficeConvert: (OfficeConvertMode) -> Unit = {},
    onOpenPdfAdvanced: (PdfAdvancedMode) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenIdPhoto: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val pdfEngine = remember(context) { PdfEngine(context) }
    val ocrEngine = remember { OcrEngine() }

    var busyMessage by remember { mutableStateOf<String?>(null) }
    var ocrResultText by remember { mutableStateOf<String?>(null) }

    DisposableEffect(ocrEngine) {
        onDispose { ocrEngine.close() }
    }

    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    // 同步占用 busyMessage，避免极短时间内的重复点击启动两个重任务。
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

    val imageToPdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            val stamp = fileTimestamp()
            val importDir = File(context.cacheDir, "pdf_imports/$stamp")
            val outputFile = File(ensureExportDir(context), "图片转PDF_$stamp.pdf")
            runTask("正在生成 PDF…", "图片转 PDF 失败，请重试") {
                try {
                    withContext(Dispatchers.IO) {
                        if (!importDir.exists() && !importDir.mkdirs()) {
                            throw IOException("无法创建临时目录")
                        }
                        val pages = uris.mapIndexed { index, uri ->
                            val imageFile = File(importDir, "page_${index + 1}.img")
                            copyUriToFile(context, uri, imageFile)
                            ScanPage(
                                documentId = 0L,
                                pageIndex = index,
                                originalImagePath = imageFile.absolutePath,
                                processedImagePath = imageFile.absolutePath,
                            )
                        }
                        pdfEngine.exportPagesToPdf(
                            pages = pages,
                            outputFile = outputFile,
                            options = ExportOptions(
                                pageSize = PdfPageSize.A4,
                                marginPt = 18f,
                                jpegQuality = 88,
                                password = null,
                                embedOcrText = false,
                                watermark = null,
                            ),
                        )
                        Unit
                    }
                } finally {
                    importDir.deleteRecursively()
                }
                sharePdf(context, outputFile, "分享图片 PDF")
                showMessage("已生成 PDF，共 ${uris.size} 页")
            }
        }
    }

    val ocrPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            val tempFile = File(
                File(context.cacheDir, "ocr_imports").apply { mkdirs() },
                "ocr_${System.nanoTime()}.img",
            )
            runTask("正在识别图片文字…", "文字识别失败，请换一张更清晰的图片重试") {
                try {
                    withContext(Dispatchers.IO) {
                        copyUriToFile(context, uri, tempFile)
                    }
                    val result = try {
                        ocrEngine.recognizeFile(
                            imagePath = tempFile.absolutePath,
                            useChineseModel = true,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        throw IllegalStateException("文字识别失败，请换一张更清晰的图片重试", t)
                    }
                    val text = result.fullText.trim()
                    if (text.isEmpty()) {
                        showMessage("未识别到文字，请尝试更清晰、文字更完整的图片")
                    } else {
                        ocrResultText = text
                    }
                } finally {
                    tempFile.delete()
                }
            }
        }
    }

    val stitchPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.size < 2) {
            if (uris.isNotEmpty()) showMessage("请至少选择两张图片来拼接长图")
        } else {
            val stamp = fileTimestamp()
            val outputFile = File(ensureExportDir(context), "长图_$stamp.jpg")
            runTask("正在拼接长图…", "长图拼接失败，请减少图片数量后重试") {
                withContext(Dispatchers.IO) {
                    val bitmaps = ArrayList<Bitmap>(uris.size)
                    try {
                        for (uri in uris) {
                            decodeBitmapFromUri(context, uri, maxSide = 1600)?.let { bitmaps.add(it) }
                        }
                        if (bitmaps.isEmpty()) throw IOException("无法读取所选图片")

                        val stitched = PageComposer.stitchLongImage(
                            bitmaps = bitmaps,
                            maxWidth = 1440,
                            spacingPx = 16,
                        )
                        try {
                            if (stitched.width <= 1 && stitched.height <= 1) {
                                throw IOException("长图尺寸无效，请减少图片数量或降低图片分辨率")
                            }
                            FileOutputStream(outputFile).use { output ->
                                val ok = stitched.compress(Bitmap.CompressFormat.JPEG, 92, output)
                                if (!ok) throw IOException("长图保存失败")
                            }
                        } finally {
                            if (!stitched.isRecycled) stitched.recycle()
                        }
                    } finally {
                        bitmaps.forEach { bitmap -> if (!bitmap.isRecycled) bitmap.recycle() }
                    }
                }
                shareImage(context, outputFile, "分享长图")
                showMessage("长图已生成并打开分享")
            }
        }
    }

    val isDark = isSystemInDarkTheme()
    val teal = if (isDark) Color(0xFF6FE0CE) else Color(0xFF00796B)
    val blue = if (isDark) Color(0xFF9BC1FF) else Color(0xFF2563EB)
    val violet = if (isDark) Color(0xFFD0BCFF) else Color(0xFF7C3AED)
    val amber = if (isDark) Color(0xFFFCD34D) else Color(0xFFD97706)
    val green = if (isDark) Color(0xFF86EFAC) else Color(0xFF059669)
    val rose = if (isDark) Color(0xFFFDA4AF) else Color(0xFFE11D48)
    val isBusy = busyMessage != null

    val sections = listOf(
        ToolSectionData(
            title = "扫描工具",
            subtitle = "拍摄与导入，快速生成清晰文档",
            accent = teal,
            tools = listOf(
                ToolItem(
                    title = "证件双面扫描",
                    subtitle = "正反面合成一页 A4",
                    icon = Icons.Rounded.Badge,
                    accent = teal,
                    onClick = onOpenIdCardScan,
                ),
                ToolItem(
                    title = "连续批量扫描",
                    subtitle = "连拍多页，自动连续处理",
                    icon = Icons.Rounded.DocumentScanner,
                    accent = teal,
                    onClick = onOpenBatchScan,
                ),
                ToolItem(
                    title = "图片转 PDF",
                    subtitle = "多张图片一键排成 PDF",
                    icon = Icons.Rounded.PhotoLibrary,
                    accent = teal,
                    onClick = { imageToPdfPicker.launch("image/*") },
                ),
                ToolItem(
                    title = "二维码 / 条码扫描",
                    subtitle = "实时扫码或从相册识别",
                    icon = Icons.Rounded.QrCodeScanner,
                    accent = teal,
                    onClick = onOpenQrScanner,
                ),
            ),
        ),
        ToolSectionData(
            title = "智能进阶扫描",
            subtitle = "试卷擦除、书页拆分、拍图计数与证件照",
            accent = amber,
            tools = listOf(
                ToolItem(
                    title = "试卷去手写",
                    subtitle = "擦除手写痕迹，还原干净试卷",
                    icon = Icons.Rounded.AutoFixHigh,
                    accent = amber,
                    onClick = onOpenExamEraser,
                ),
                ToolItem(
                    title = "书籍双页拆分",
                    subtitle = "自动定位中缝，一拍拆成两页",
                    icon = Icons.Rounded.MenuBook,
                    accent = amber,
                    onClick = onOpenBookSplit,
                ),
                ToolItem(
                    title = "智能拍图计数",
                    subtitle = "自动识别物体，可点击增删纠偏",
                    icon = Icons.Rounded.Calculate,
                    accent = amber,
                    onClick = onOpenSmartCounter,
                ),
                ToolItem(
                    title = "智能证件照制作",
                    subtitle = "离线 AI 抠图换底色，标准尺寸与冲印排版",
                    icon = Icons.Rounded.AccountBox,
                    accent = amber,
                    onClick = onOpenIdPhoto,
                ),
            ),
        ),
        ToolSectionData(
            title = "Office 转换",
            subtitle = "识别图片与文档内容，导出可编辑 Office 文件",
            accent = green,
            tools = listOf(
                ToolItem(
                    title = "拍图/文档转 Word",
                    subtitle = "OCR 识别正文，导出可编辑 .docx",
                    icon = Icons.Rounded.Description,
                    accent = green,
                    onClick = { onOpenOfficeConvert(OfficeConvertMode.TO_WORD) },
                ),
                ToolItem(
                    title = "表格识别转 Excel",
                    subtitle = "还原表格结构，导出通用 .csv",
                    icon = Icons.Rounded.TableChart,
                    accent = green,
                    onClick = { onOpenOfficeConvert(OfficeConvertMode.TO_EXCEL) },
                ),
            ),
        ),
        ToolSectionData(
            title = "PDF 工具箱",
            subtitle = "合并、拆分、加密与格式转换",
            accent = blue,
            tools = listOf(
                ToolItem(
                    title = "PDF 合并",
                    subtitle = "多个文件排序后合并导出",
                    icon = Icons.Rounded.MergeType,
                    accent = blue,
                    onClick = { onOpenPdfTools(PdfToolMode.MERGE) },
                ),
                ToolItem(
                    title = "PDF 拆分提取",
                    subtitle = "按页码或范围提取所需页面",
                    icon = Icons.Rounded.CallSplit,
                    accent = blue,
                    onClick = { onOpenPdfTools(PdfToolMode.SPLIT) },
                ),
                ToolItem(
                    title = "PDF 密码加密",
                    subtitle = "128 位密码保护重要文件",
                    icon = Icons.Rounded.Lock,
                    accent = blue,
                    onClick = { onOpenPdfTools(PdfToolMode.ENCRYPT) },
                ),
                ToolItem(
                    title = "PDF 导入转文档",
                    subtitle = "渲染为高清页面，继续编辑",
                    icon = Icons.Rounded.PictureAsPdf,
                    accent = blue,
                    onClick = { onOpenPdfTools(PdfToolMode.PDF_TO_DOC) },
                ),
            ),
        ),
        ToolSectionData(
            title = "PDF 高阶工具",
            subtitle = "压缩瘦身、解密去密码与页码水印",
            accent = rose,
            tools = listOf(
                ToolItem(
                    title = "PDF 压缩瘦身",
                    subtitle = "多档清晰度可选，显著减小体积",
                    icon = Icons.Rounded.Compress,
                    accent = rose,
                    onClick = { onOpenPdfAdvanced(PdfAdvancedMode.COMPRESS) },
                ),
                ToolItem(
                    title = "PDF 解密去密码",
                    subtitle = "输入原密码，解除编辑与打印限制",
                    icon = Icons.Rounded.LockOpen,
                    accent = rose,
                    onClick = { onOpenPdfAdvanced(PdfAdvancedMode.DECRYPT) },
                ),
                ToolItem(
                    title = "PDF 加页码与水印",
                    subtitle = "自动添加页码，叠加防伪文字水印",
                    icon = Icons.Rounded.BrandingWatermark,
                    accent = rose,
                    onClick = { onOpenPdfAdvanced(PdfAdvancedMode.PAGE_NUM_WATERMARK) },
                ),
            ),
        ),
        ToolSectionData(
            title = "文字与实用工具",
            subtitle = "提取文字，整理长图",
            accent = violet,
            tools = listOf(
                ToolItem(
                    title = "图片文字提取 (OCR)",
                    subtitle = "识别中英文，结果可复制",
                    icon = Icons.Rounded.TextFields,
                    accent = violet,
                    onClick = { ocrPicker.launch("image/*") },
                ),
                ToolItem(
                    title = "长图拼接",
                    subtitle = "多张图片纵向拼成高清长图",
                    icon = Icons.Rounded.ViewStream,
                    accent = violet,
                    onClick = { stitchPicker.launch("image/*") },
                ),
            ),
        ),
    )

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "工具箱",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    actions = {
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "设置",
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        actionIconContentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                )
            },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 16.dp,
                    bottom = 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(key = "hero") {
                    ToolboxHero(toolCount = sections.sumOf { it.tools.size })
                }
                items(items = sections, key = { it.title }) { section ->
                    ToolSection(section = section, enabled = !isBusy)
                }
                item(key = "privacy") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "所有处理均在设备本地完成，无需上传云端",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        busyMessage?.let { message ->
            BusyOverlay(message = message)
        }
    }

    ocrResultText?.let { text ->
        AlertDialog(
            onDismissRequest = { ocrResultText = null },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.TextFields,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text(text = "文字识别结果", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        SelectionContainer {
                            Text(
                                text = text,
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                lineHeight = 23.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        copyPlainText(context, text)
                        ocrResultText = null
                        showMessage("识别结果已复制到剪贴板")
                    },
                ) {
                    Text("复制全部")
                }
            },
            dismissButton = {
                TextButton(onClick = { ocrResultText = null }) {
                    Text("关闭")
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 页面私有 UI 模型与组件
// ---------------------------------------------------------------------------------------------

private data class ToolItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val onClick: () -> Unit,
)

private data class ToolSectionData(
    val title: String,
    val subtitle: String,
    val accent: Color,
    val tools: List<ToolItem>,
)

@Composable
private fun ToolboxHero(toolCount: Int) {
    val colors = MaterialTheme.colorScheme
    val gradient = remember(colors.primary, colors.secondary) {
        listOf(colors.primary, colors.secondary)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(gradient))
            .padding(22.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(128.dp)
                .clip(CircleShape)
                .background(colors.onPrimary.copy(alpha = 0.08f)),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Surface(
                    shape = CircleShape,
                    color = colors.onPrimary.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = "OMNISCAN  ·  $toolCount 项效率工具",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        color = colors.onPrimary,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "全能工具箱",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "扫描、转换、识别，一个入口全部搞定",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onPrimary.copy(alpha = 0.88f),
                )
            }
            Spacer(Modifier.width(12.dp))
            Surface(
                modifier = Modifier.size(68.dp),
                shape = RoundedCornerShape(22.dp),
                color = colors.onPrimary.copy(alpha = 0.14f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolSection(
    section: ToolSectionData,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(30.dp)
                    .clip(CircleShape)
                    .background(section.accent),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = section.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                shape = CircleShape,
                color = section.accent.copy(alpha = 0.12f),
            ) {
                Text(
                    text = "${section.tools.size}",
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = section.accent,
                )
            }
        }

        section.tools.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rowItems.forEach { tool ->
                    ToolCard(
                        tool = tool,
                        enabled = enabled,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
                if (rowItems.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ToolCard(
    tool: ToolItem,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.6f)
            .clip(shape)
            .clickable(enabled = enabled, onClick = tool.onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(tool.accent.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = tool.icon,
                        contentDescription = null,
                        tint = tool.accent,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Spacer(Modifier.height(13.dp))
            Text(
                text = tool.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 21.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = tool.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp,
            )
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
// 本页私有工具函数
// ---------------------------------------------------------------------------------------------

private fun ensureExportDir(context: Context): File =
    File(context.cacheDir, "exports").apply { mkdirs() }

private fun fileTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun copyUriToFile(context: Context, uri: Uri, target: File) {
    target.parentFile?.let { parent -> if (!parent.exists()) parent.mkdirs() }
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IOException("无法读取所选文件")
    input.use { source ->
        FileOutputStream(target).use { output ->
            source.copyTo(output)
        }
    }
    if (target.length() <= 0L) throw IOException("所选文件内容为空")
}

private fun decodeBitmapFromUri(
    context: Context,
    uri: Uri,
    maxSide: Int,
): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
    while (longestSide / (sampleSize * 2) >= maxSide) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, options)
    }
}

private fun copyPlainText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("OmniScan", text))
}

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

private fun shareImage(context: Context, file: File, chooserTitle: String) {
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "长图", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(sendIntent, chooserTitle))
    } catch (e: ActivityNotFoundException) {
        throw IllegalStateException("未找到可用于分享图片的应用", e)
    }
}

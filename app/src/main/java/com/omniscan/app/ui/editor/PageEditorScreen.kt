package com.omniscan.app.ui.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RotateLeft
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.omniscan.app.data.model.AnnotationStroke
import com.omniscan.app.data.model.AnnotationTool
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.PointNorm
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.repository.ScanRepository
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 页面精修界面（OmniScan 的“全能扫描王”式核心体验）。
 *
 * 自上而下分为三段：
 * 1. 顶栏：返回、标题与页码、右上角“保存”；
 * 2. 预览区：深色背景上居中展示 `ImageEnhancer + PageComposer` 的实时合成结果，
 *    叠加标注手势层与签名拖拽层；
 * 3. 底部编辑区：滤镜缩略图条、可展开的「调整 / 识别 / 涂鸦」面板，以及
 *    「调整 / 识别 / 涂鸦 / 签名 / 水印」工具栏。
 *
 * 用法一（直接传入已创建的 ViewModel）：
 * ```
 * val vm: PageEditorViewModel = viewModel(factory = PageEditorViewModel.factory(repository))
 * PageEditorScreen(viewModel = vm, documentId = documentId, pageId = pageId, onBack = { nav.popBackStack() }, onRecrop = { nav.navigate(...) })
 * ```
 * 用法二（只传仓库，由界面自行创建并托管 ViewModel）：
 * ```
 * PageEditorScreen(documentId = documentId, pageId = pageId, repository = repository, onBack = ..., onRecrop = ...)
 * ```
 *
 * @param pageId 目标页 id；传小于等于 0 的值时编辑文档的第一页。
 * @param onRecrop 点击“重新切边”时回调当前编辑快照，由调用方打开切边界面。
 * @param onBack 保存成功（或用户点击返回）时回调。
 */
@Composable
fun PageEditorScreen(
    viewModel: PageEditorViewModel,
    documentId: Long,
    pageId: Long,
    onBack: () -> Unit,
    onRecrop: (ScanPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(viewModel, documentId, pageId) {
        viewModel.load(documentId, pageId)
    }
    EditorScreenContent(
        viewModel = viewModel,
        onBack = onBack,
        onRecrop = onRecrop,
        modifier = modifier,
    )
}

/**
 * 便捷重载：只需要提供 [ScanRepository] 与目标页，界面会自动创建并持有
 * [PageEditorViewModel]（离开界面时自动关闭 OCR 引擎）。
 */
@Composable
fun PageEditorScreen(
    documentId: Long,
    pageId: Long,
    repository: ScanRepository,
    onBack: () -> Unit,
    onRecrop: (ScanPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val factory = remember(repository) { PageEditorViewModel.factory(repository) }
    val viewModel: PageEditorViewModel = viewModel(
        key = "page_editor_${documentId}_$pageId",
        factory = factory,
    )
    PageEditorScreen(
        viewModel = viewModel,
        documentId = documentId,
        pageId = pageId,
        onBack = onBack,
        onRecrop = onRecrop,
        modifier = modifier,
    )
}

@Composable
private fun EditorScreenContent(
    viewModel: PageEditorViewModel,
    onBack: () -> Unit,
    onRecrop: (ScanPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val currentOnBack by rememberUpdatedState(onBack)

    // 一次性事件：保存成功 -> onBack()；提示消息 -> Snackbar（不阻塞事件收集）。
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                PageEditorEvent.Saved -> currentOnBack()
                is PageEditorEvent.Message -> {
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = event.text,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            EditorTopBar(
                ui = ui,
                onBack = onBack,
                onSave = viewModel::save,
            )

            val error = ui.loadError
            when {
                ui.isLoading -> LoadingState(modifier = Modifier.weight(1f))

                error != null -> ErrorState(
                    message = error,
                    onRetry = viewModel::retry,
                    onBack = onBack,
                    modifier = Modifier.weight(1f),
                )

                else -> {
                    EditorPreview(
                        ui = ui,
                        viewModel = viewModel,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                    EditorBottomBar(
                        ui = ui,
                        viewModel = viewModel,
                        onRecrop = { viewModel.currentPageForRecrop()?.let(onRecrop) },
                        onCopied = {
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    message = "已复制到剪贴板",
                                    duration = SnackbarDuration.Short,
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    // ---- 弹窗 ----
    if (ui.showSignatureDialog) {
        SignaturePadDialog(
            signatures = ui.signatures,
            previews = ui.signaturePreviews,
            onDismiss = viewModel::dismissSignatureDialog,
            onCreateSignature = viewModel::createSignature,
            onSelectSignature = viewModel::selectSignature,
            onDeleteSignature = viewModel::deleteSignature,
        )
    }
    if (ui.showWatermarkDialog) {
        WatermarkDialog(
            initialConfig = ui.watermarkDraft,
            hasAppliedWatermark = ui.appliedWatermark != null,
            onDismiss = viewModel::dismissWatermarkDialog,
            onApply = viewModel::applyWatermark,
            onRemove = viewModel::removeWatermark,
        )
    }
}

// =========================================================================
// 顶栏 / 加载 / 错误
// =========================================================================

@Composable
private fun EditorTopBar(
    ui: PageEditorUiState,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, enabled = !ui.isSaving) {
                Icon(
                    imageVector = Icons.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "页面精修",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (ui.pageCount > 0) {
                    Text(
                        text = buildString {
                            append("第 ")
                            append(ui.pageNumber)
                            append(" / ")
                            append(ui.pageCount)
                            append(" 页")
                            if (ui.documentTitle.isNotBlank()) {
                                append(" · ")
                                append(ui.documentTitle)
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            val canSave = ui.previewBitmap != null && !ui.isSaving && !ui.isLoading && ui.loadError == null
            Button(
                onClick = onSave,
                enabled = canSave,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(38.dp)
                    .padding(end = 4.dp),
            ) {
                if (ui.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("保存中")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("保存")
                }
            }
        }
    }
}

@Composable
private fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(strokeWidth = 3.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "正在加载页面…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "页面加载失败",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onBack) { Text("返回") }
                Button(onClick = onRetry) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("重试")
                }
            }
        }
    }
}

// =========================================================================
// 预览区（含标注手势层与签名拖拽层）
// =========================================================================

@Composable
private fun EditorPreview(
    ui: PageEditorUiState,
    viewModel: PageEditorViewModel,
    modifier: Modifier = Modifier,
) {
    val bitmap = ui.previewBitmap
    val tool = ui.annotationTool
    val activeSignature = ui.activeSignature
    val highlightColor = ui.highlightColorArgb
    val penColor = ui.penColorArgb

    // 正在绘制、尚未提交的那一笔（像素坐标相对图片显示区域）。
    var livePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    LaunchedEffect(tool, bitmap == null) { livePoints = emptyList() }

    Box(
        modifier = modifier.background(Color(0xFF121917)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null || bitmap.isRecycled) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "正在生成预览…",
                    color = Color.White.copy(alpha = 0.82f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val density = LocalDensity.current
                // 依据预览位图宽高比计算在容器内等比缩放后的显示尺寸（px / dp）。
                val scale = min(
                    constraints.maxWidth.toFloat() / bitmap.width.coerceAtLeast(1),
                    constraints.maxHeight.toFloat() / bitmap.height.coerceAtLeast(1),
                ).coerceAtLeast(0.01f)
                val imgW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
                val imgH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
                val imgWidthDp = with(density) { imgW.toDp() }
                val imgHeightDp = with(density) { imgH.toDp() }

                // 与页面显示区域等大的图层盒：位图、实时笔迹、签名手柄、手势层全部以它为坐标系。
                Box(
                    modifier = Modifier
                        .size(imgWidthDp, imgHeightDp)
                        .shadow(6.dp, RoundedCornerShape(2.dp))
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White),
                ) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = "页面精修预览",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // ---- 手指正在绘制的那一笔（抬起后由 PageComposer 正式渲染）----
                    if (tool != AnnotationTool.NONE) {
                        val liveColor = when (tool) {
                            AnnotationTool.HIGHLIGHT -> highlightColor
                            AnnotationTool.PEN -> penColor
                            else -> 0xFF212121.toInt()
                        }
                        val liveWidthPx = viewModel.annotationStrokeWidth(tool) * imgW
                        Canvas(modifier = Modifier.matchParentSize()) {
                            drawAnnotationPreview(
                                points = livePoints,
                                tool = tool,
                                colorArgb = liveColor,
                                strokeWidthPx = liveWidthPx,
                            )
                        }
                    }

                    // ---- 未烧录签名：带手柄的实时拖拽框 ----
                    if (activeSignature != null && !activeSignature.burned) {
                        val sig = activeSignature
                        val sigW = sig.placement.widthNorm * imgW
                        val sigH = sigW * sig.bitmap.height.toFloat() / sig.bitmap.width.coerceAtLeast(1).toFloat()
                        val left = sig.placement.centerXNorm * imgW - sigW / 2f
                        val top = sig.placement.centerYNorm * imgH - sigH / 2f
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                                .size(
                                    width = with(density) { sigW.coerceAtLeast(8f).toDp() },
                                    height = with(density) { sigH.coerceAtLeast(8f).toDp() },
                                )
                                .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                                .background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(4.dp))
                                .padding(2.dp),
                        ) {
                            Image(
                                bitmap = remember(sig.bitmap) { sig.bitmap.asImageBitmap() },
                                contentDescription = "可拖动的电子签名",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    // ---- 标注手势层（位于签名手势层之下）----
                    if (tool != AnnotationTool.NONE) {
                        val strokeWidthNorm = viewModel.annotationStrokeWidth(tool)
                        val strokeColor = when (tool) {
                            AnnotationTool.HIGHLIGHT -> highlightColor
                            AnnotationTool.PEN -> penColor
                            else -> 0xFF212121.toInt()
                        }
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .pointerInput(tool, strokeColor, strokeWidthNorm) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = true)
                                        down.consume()
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val pts = mutableListOf(
                                            Offset(
                                                down.position.x.coerceIn(0f, w),
                                                down.position.y.coerceIn(0f, h),
                                            ),
                                        )
                                        livePoints = pts.toList()
                                        drag(down.id) { change ->
                                            val pos = Offset(
                                                change.position.x.coerceIn(0f, w),
                                                change.position.y.coerceIn(0f, h),
                                            )
                                            if ((pos - pts.last()).getDistance() >= 1.5f) {
                                                pts.add(pos)
                                                livePoints = pts.toList()
                                            }
                                            change.consume()
                                        }
                                        if (pts.isNotEmpty()) {
                                            viewModel.addStroke(
                                                AnnotationStroke(
                                                    tool = tool,
                                                    points = pts.map {
                                                        PointNorm(
                                                            (it.x / w).coerceIn(0f, 1f),
                                                            (it.y / h).coerceIn(0f, 1f),
                                                        )
                                                    },
                                                    colorArgb = strokeColor,
                                                    strokeWidthNorm = strokeWidthNorm,
                                                ),
                                            )
                                        }
                                        livePoints = emptyList()
                                    }
                                },
                        )
                    }

                    // ---- 签名拖拽 / 双指缩放手势层（最上层，命中签名时消费事件）----
                    if (activeSignature != null && !activeSignature.burned) {
                        val latestSignature by rememberUpdatedState(activeSignature)
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .pointerInput(activeSignature.item.id) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val sig = latestSignature
                                        val sigW = sig.placement.widthNorm * size.width
                                        val sigH = sigW * sig.bitmap.height.toFloat() / sig.bitmap.width.coerceAtLeast(1).toFloat()
                                        val cx = sig.placement.centerXNorm * size.width
                                        val cy = sig.placement.centerYNorm * size.height
                                        val slack = viewConfiguration.touchSlop
                                        val hit = abs(down.position.x - cx) <= sigW / 2f + slack &&
                                            abs(down.position.y - cy) <= sigH / 2f + slack
                                        if (!hit) return@awaitEachGesture
                                        down.consume()
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val pressed = event.changes.filter { it.pressed }
                                            if (pressed.isEmpty()) break
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            if (pressed.size == 1) {
                                                val change = pressed[0]
                                                val delta = change.position - change.previousPosition
                                                if (delta != Offset.Zero) {
                                                    viewModel.transformSignature(delta.x / w, delta.y / h, 1f)
                                                }
                                                change.consume()
                                            } else {
                                                val first = pressed[0]
                                                val second = pressed[1]
                                                val curDist = (first.position - second.position).getDistance()
                                                val prevDist = (first.previousPosition - second.previousPosition).getDistance()
                                                val zoom = if (prevDist > 1f && curDist > 1f) curDist / prevDist else 1f
                                                val curCenter = (first.position + second.position) / 2f
                                                val prevCenter = (first.previousPosition + second.previousPosition) / 2f
                                                viewModel.transformSignature(
                                                    dxNorm = (curCenter.x - prevCenter.x) / w,
                                                    dyNorm = (curCenter.y - prevCenter.y) / h,
                                                    zoom = zoom,
                                                )
                                                pressed.forEach { it.consume() }
                                            }
                                        }
                                    }
                                },
                        )
                    }
                }
            }

            // ---- 顶部浮层：绘制提示 / 处理中指示 ----
            if (tool != AnnotationTool.NONE) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                    shape = RoundedCornerShape(50),
                    color = Color(0xCC1E2A27),
                    contentColor = Color.White,
                ) {
                    Text(
                        text = "在页面上拖动书写 · ${annotationToolName(tool)}",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
            if (ui.isRendering) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    shape = RoundedCornerShape(50),
                    color = Color(0xCC1E2A27),
                    contentColor = Color.White,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = Color(0xFF7FD8C6),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "处理中",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                    }
                }
            }

            // ---- 底部浮层：签名操作条 ----
            if (activeSignature != null && !activeSignature.burned) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(50),
                    color = Color(0xE61E2A27),
                    contentColor = Color.White,
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenWith,
                            contentDescription = null,
                            tint = Color(0xFFB2DFDB),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "拖动签名 · 双指缩放",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(10.dp))
                        SmallPillButton(
                            text = "移除",
                            onClick = viewModel::removeSignature,
                            container = Color(0x33FFFFFF),
                            content = Color.White,
                        )
                        Spacer(Modifier.width(6.dp))
                        SmallPillButton(
                            text = "烧录签名",
                            onClick = viewModel::burnSignature,
                            container = Color(0xFF4CDBC9),
                            content = Color(0xFF00382F),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallPillButton(
    text: String,
    onClick: () -> Unit,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(container)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
        )
    }
}

/** 仅用于预览的实时笔迹样式，尽量贴近 [com.omniscan.app.engine.cv.PageComposer] 的正式渲染。 */
private fun DrawScope.drawAnnotationPreview(
    points: List<Offset>,
    tool: AnnotationTool,
    colorArgb: Int,
    strokeWidthPx: Float,
) {
    if (points.isEmpty()) return
    val base = Color(colorArgb)
    val width = strokeWidthPx.coerceAtLeast(1f)
    val path = buildPreviewPolyline(points)
    when (tool) {
        AnnotationTool.HIGHLIGHT -> {
            val color = base.copy(alpha = 0.42f)
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = width, cap = StrokeCap.Square, join = StrokeJoin.Round),
            )
            if (points.size == 1) drawCircle(color = color, radius = width / 2f, center = points[0])
        }

        AnnotationTool.PEN -> {
            val color = base.copy(alpha = 1f)
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            if (points.size == 1) drawCircle(color = color, radius = width / 2f, center = points[0])
        }

        AnnotationTool.MOSAIC -> {
            // 预览阶段用半透明方块轨迹示意打码范围；抬手后由 PageComposer 生成真实马赛克。
            val color = Color(0xFF263238).copy(alpha = 0.38f)
            if (points.size == 1) {
                drawRect(
                    color = color,
                    topLeft = Offset(points[0].x - width / 2f, points[0].y - width / 2f),
                    size = Size(width, width),
                )
            } else {
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = width, cap = StrokeCap.Square, join = StrokeJoin.Miter),
                )
            }
        }

        AnnotationTool.NONE -> Unit
    }
}

private fun buildPreviewPolyline(points: List<Offset>): Path {
    val path = Path()
    path.moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size) {
        path.lineTo(points[i].x, points[i].y)
    }
    return path
}

private fun annotationToolName(tool: AnnotationTool): String = when (tool) {
    AnnotationTool.HIGHLIGHT -> "荧光笔"
    AnnotationTool.MOSAIC -> "马赛克打码"
    AnnotationTool.PEN -> "画笔"
    AnnotationTool.NONE -> ""
}

// =========================================================================
// 底部编辑区：面板 + 滤镜条 + 工具栏
// =========================================================================

@Composable
private fun EditorBottomBar(
    ui: PageEditorUiState,
    viewModel: PageEditorViewModel,
    onRecrop: () -> Unit,
    onCopied: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 10.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            when (ui.activePanel) {
                EditorPanel.ADJUST -> AdjustPanel(ui = ui, viewModel = viewModel, onRecrop = onRecrop)
                EditorPanel.OCR -> OcrPanel(ui = ui, viewModel = viewModel, onCopied = onCopied)
                EditorPanel.ANNOTATE -> AnnotatePanel(ui = ui, viewModel = viewModel)
                EditorPanel.NONE -> Unit
            }
            if (ui.activePanel == EditorPanel.NONE || ui.activePanel == EditorPanel.ADJUST) {
                FilterStrip(ui = ui, onSelect = viewModel::selectFilter)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            BottomToolbar(ui = ui, viewModel = viewModel)
        }
    }
}

/** 6 种滤镜的横向缩略选择条。 */
@Composable
private fun FilterStrip(
    ui: PageEditorUiState,
    onSelect: (FilterType) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items = FilterType.entries, key = { it.name }) { filter ->
            val selected = filter == ui.filter
            val thumb = ui.thumbnails[filter]
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(filter) }
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 56.dp, height = 68.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumb != null && !thumb.isRecycled) {
                        Image(
                            bitmap = remember(thumb) { thumb.asImageBitmap() },
                            contentDescription = if (selected) "${filter.displayName}（已选择）" else filter.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(6.dp)),
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = filter.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 底部工具栏：调整 / 识别 / 涂鸦 / 签名 / 水印。 */
@Composable
private fun BottomToolbar(
    ui: PageEditorUiState,
    viewModel: PageEditorViewModel,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolBarButton(
            icon = Icons.Rounded.Tune,
            label = "调整",
            selected = ui.activePanel == EditorPanel.ADJUST,
            onClick = { viewModel.togglePanel(EditorPanel.ADJUST) },
            modifier = Modifier.weight(1f),
        )
        ToolBarButton(
            icon = Icons.Rounded.DocumentScanner,
            label = "识别",
            selected = ui.activePanel == EditorPanel.OCR,
            onClick = { viewModel.togglePanel(EditorPanel.OCR) },
            modifier = Modifier.weight(1f),
        )
        ToolBarButton(
            icon = Icons.Rounded.Gesture,
            label = "涂鸦",
            selected = ui.activePanel == EditorPanel.ANNOTATE,
            onClick = { viewModel.togglePanel(EditorPanel.ANNOTATE) },
            modifier = Modifier.weight(1f),
        )
        ToolBarButton(
            icon = Icons.Rounded.Draw,
            label = "签名",
            selected = ui.activeSignature != null,
            onClick = viewModel::openSignatureDialog,
            modifier = Modifier.weight(1f),
        )
        ToolBarButton(
            icon = Icons.Rounded.BrandingWatermark,
            label = "水印",
            selected = ui.appliedWatermark != null,
            onClick = viewModel::openWatermarkDialog,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ToolBarButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                )
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

// =========================================================================
// 调色面板
// =========================================================================

@Composable
private fun AdjustPanel(
    ui: PageEditorUiState,
    viewModel: PageEditorViewModel,
    onRecrop: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 6.dp, bottom = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "调色",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = viewModel::resetTone,
                enabled = ui.brightness != 0f || ui.contrast != 1f,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text("恢复默认", style = MaterialTheme.typography.labelMedium)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "亮度",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(44.dp),
            )
            Slider(
                value = ui.brightness.coerceIn(PageEditorViewModel.MIN_BRIGHTNESS, PageEditorViewModel.MAX_BRIGHTNESS),
                onValueChange = viewModel::setBrightness,
                valueRange = PageEditorViewModel.MIN_BRIGHTNESS..PageEditorViewModel.MAX_BRIGHTNESS,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatSignedDecimal(ui.brightness),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
                modifier = Modifier.width(44.dp),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "对比度",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(44.dp),
            )
            Slider(
                value = ui.contrast.coerceIn(PageEditorViewModel.MIN_CONTRAST, PageEditorViewModel.MAX_CONTRAST),
                onValueChange = viewModel::setContrast,
                valueRange = PageEditorViewModel.MIN_CONTRAST..PageEditorViewModel.MAX_CONTRAST,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatDecimal(ui.contrast, 2),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
                modifier = Modifier.width(44.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = viewModel::rotateLeft,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.RotateLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("左转90°", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            OutlinedButton(
                onClick = viewModel::rotateRight,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.RotateRight, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("右转90°", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            OutlinedButton(
                onClick = onRecrop,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("重新切边", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

// =========================================================================
// OCR 面板
// =========================================================================

@Composable
private fun OcrPanel(
    ui: PageEditorUiState,
    viewModel: PageEditorViewModel,
    onCopied: () -> Unit,
) {
    val context = LocalContext.current
    val trimmedText = ui.ocrText.trim()
    val savedText = ui.savedOcrText.trim()
    val hasUnsavedChanges = trimmedText != savedText

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp, bottom = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "离线文字识别",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (ui.isRecognizing) {
                        "正在识别当前页的中英文…"
                    } else {
                        "可自由编辑识别结果，保存后自动纳入全文搜索"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(
                onClick = viewModel::recognizeText,
                enabled = !ui.isRecognizing,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                if (ui.isRecognizing) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        ui.isRecognizing -> "识别中"
                        ui.ocrText.isBlank() -> "一键识别"
                        else -> "重新识别"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = ui.ocrText,
            onValueChange = viewModel::updateOcrText,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp, max = 132.dp),
            enabled = !ui.isRecognizing,
            placeholder = {
                Text(
                    text = "点击「一键识别」提取当前页的中英文，也可以直接在这里输入…",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium,
            shape = RoundedCornerShape(12.dp),
            minLines = 3,
            maxLines = 5,
        )

        ui.ocrError?.let { message ->
            Text(
                text = message,
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("OmniScan OCR", ui.ocrText))
                        // Android 13+ 系统会自行弹出复制确认，旧版本由界面给出 Snackbar 提示。
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCopied()
                    }
                },
                enabled = ui.ocrText.isNotBlank(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("复制", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            if (!hasUnsavedChanges && savedText.isNotBlank()) {
                Text(
                    text = "已保存",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
            }
            Button(
                onClick = viewModel::saveOcrText,
                enabled = hasUnsavedChanges,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("保存到页面", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

// =========================================================================
// 涂鸦面板
// =========================================================================

@Composable
private fun AnnotatePanel(
    ui: PageEditorUiState,
    viewModel: PageEditorViewModel,
) {
    val tool = ui.annotationTool
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp, bottom = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "隐私标注",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "待烧录 ${ui.pendingStrokes.size} 笔",
                style = MaterialTheme.typography.labelSmall,
                color = if (ui.pendingStrokes.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToolChip(
                icon = Icons.Rounded.BorderColor,
                label = "荧光笔",
                selected = tool == AnnotationTool.HIGHLIGHT,
                onClick = { viewModel.selectAnnotationTool(AnnotationTool.HIGHLIGHT) },
                modifier = Modifier.weight(1f),
            )
            ToolChip(
                icon = Icons.Rounded.BlurOn,
                label = "马赛克打码",
                selected = tool == AnnotationTool.MOSAIC,
                onClick = { viewModel.selectAnnotationTool(AnnotationTool.MOSAIC) },
                modifier = Modifier.weight(1f),
            )
            ToolChip(
                icon = Icons.Rounded.Edit,
                label = "画笔",
                selected = tool == AnnotationTool.PEN,
                onClick = { viewModel.selectAnnotationTool(AnnotationTool.PEN) },
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (tool) {
                AnnotationTool.HIGHLIGHT -> {
                    Text(
                        text = "荧光色",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    PageEditorViewModel.HIGHLIGHT_COLORS.forEach { argb ->
                        ColorSwatch(
                            argb = argb,
                            selected = ui.highlightColorArgb == argb,
                            onClick = { viewModel.selectHighlightColor(argb) },
                        )
                    }
                }

                AnnotationTool.PEN -> {
                    Text(
                        text = "墨色",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    PageEditorViewModel.PEN_COLORS.forEach { argb ->
                        ColorSwatch(
                            argb = argb,
                            selected = ui.penColorArgb == argb,
                            onClick = { viewModel.selectPenColor(argb) },
                        )
                    }
                }

                AnnotationTool.MOSAIC -> {
                    Text(
                        text = "在敏感信息上涂抹，烧录后原像素将被马赛克覆盖",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }

                AnnotationTool.NONE -> {
                    Text(
                        text = "选择上方工具后，在页面上拖动书写",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = viewModel::undoLastStroke,
                enabled = ui.pendingStrokes.isNotEmpty(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("撤销上一笔", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            Button(
                onClick = viewModel::burnAnnotations,
                enabled = ui.pendingStrokes.isNotEmpty(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("应用烧录", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ToolChip(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .border(
                width = 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun ColorSwatch(
    argb: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .padding(end = 8.dp)
            .size(28.dp)
            .clip(CircleShape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = CircleShape,
            )
            .padding(4.dp)
            .clip(CircleShape)
            .background(Color(argb))
            .clickable(onClick = onClick),
    )
}

// =========================================================================
// 数字格式化小工具
// =========================================================================

/** 固定两位小数，例如 0.12 / -0.30。 */
private fun formatDecimal(value: Float, decimals: Int): String {
    val safe = if (value.isFinite()) value else 0f
    val factor = when (decimals) {
        0 -> 1
        1 -> 10
        else -> 100
    }
    val scaled = (safe * factor).roundToInt()
    val sign = if (scaled < 0) "-" else ""
    val absScaled = abs(scaled)
    if (factor == 1) return "$sign$absScaled"
    val intPart = absScaled / factor
    val fracPart = absScaled % factor
    return "$sign$intPart.${fracPart.toString().padStart(decimals, '0')}"
}

/** 带正负号的两位小数，例如 +0.12 / -0.05 / 0.00。 */
private fun formatSignedDecimal(value: Float): String {
    val safe = if (value.isFinite()) value else 0f
    val rounded = (safe * 100f).roundToInt()
    return when {
        rounded > 0 -> "+" + formatDecimal(safe, 2)
        else -> formatDecimal(safe, 2)
    }
}

package com.omniscan.app.ui.tools

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniscan.app.data.storage.FileStorageManager
import com.omniscan.app.engine.cv.AdvancedScannerEngine
import com.omniscan.app.engine.cv.AdvancedScannerEngine.CountPoint
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val IMPORT_MAX_DIMENSION = 2048
private const val EXPORT_JPEG_QUALITY = 95
private const val MAX_UNDO_STEPS = 50
private const val INITIAL_SENSITIVITY = 0.5f

private val CounterStage = Color(0xFF0C1615)
private val CounterDotFill = Color(0xFF111827)
private val CounterDotText = Color(0xFFFFD54F)
private val CounterDotRing = Color.White

/**
 * 智能物体计数页。
 *
 * 从相册取图后自动调用 [AdvancedScannerEngine.detectCountableObjects]；画布用
 * ContentScale.Fit 的方式映射归一化质心，点击空白处新增标点，点击已有圆点附近删除标点。
 * 导出时调用 [AdvancedScannerEngine.renderCountResult]，将带编号的 JPEG 写入
 * [FileStorageManager.exportsDir] 并拉起系统分享面板。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartCounterScreen(
    storage: FileStorageManager,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var source by remember { mutableStateOf<Bitmap?>(null) }
    var points by remember { mutableStateOf<List<CountPoint>>(emptyList()) }
    var sensitivity by remember { mutableFloatStateOf(INITIAL_SENSITIVITY) }
    var undoStack by remember { mutableStateOf<List<List<CountPoint>>>(emptyList()) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    val busy = busyLabel != null

    // 同步占用 busyLabel，避免极短时间内的重复点击并发启动识别或导出任务。
    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null && busyLabel == null) {
            val targetSensitivity = sensitivity
            busyLabel = "正在读取并识别…"
            scope.launch {
                var message: String? = null
                try {
                    val loaded = withContext(Dispatchers.IO) {
                        val savedPath = storage.copyUriToOriginalFile(uri)
                        storage.loadBitmap(savedPath, IMPORT_MAX_DIMENSION)
                            ?: throw IOException("无法解码所选图片")
                    }
                    val detected = withContext(Dispatchers.Default) {
                        AdvancedScannerEngine.detectCountableObjects(loaded, targetSensitivity)
                    }
                    val normalized = normalizeCountPoints(detected)
                    source = loaded
                    points = normalized
                    undoStack = emptyList()
                    message = if (normalized.isEmpty()) {
                        "未识别到可计数物体，可点击图片空白处手动添加"
                    } else {
                        "已识别 ${normalized.size} 个物体，可点击画布纠偏"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    message = "读取或识别失败：${
                        t.message?.takeIf { it.isNotBlank() } ?: "请换一张清晰的图片重试"
                    }"
                } finally {
                    busyLabel = null
                }
                message?.let { snackbarHostState.showSnackbar(it) }
            }
        }
    }

    val undoLastEdit: () -> Unit = {
        if (busyLabel == null && undoStack.isNotEmpty()) {
            points = undoStack.last()
            undoStack = undoStack.dropLast(1)
        }
    }

    val clearAll: () -> Unit = {
        if (busyLabel == null && points.isNotEmpty()) {
            undoStack = (undoStack + listOf(points)).takeLast(MAX_UNDO_STEPS)
            points = emptyList()
            scope.launch {
                snackbarHostState.showSnackbar("已清零，可点击图片空白处手动添加")
            }
        }
    }

    val redetect: () -> Unit = redetect@{
        val bitmap = source ?: return@redetect
        if (busyLabel != null) return@redetect
        val targetSensitivity = sensitivity
        val previousPoints = points
        busyLabel = "正在重新识别…"
        scope.launch {
            var message: String? = null
            try {
                val detected = withContext(Dispatchers.Default) {
                    AdvancedScannerEngine.detectCountableObjects(bitmap, targetSensitivity)
                }
                val normalized = normalizeCountPoints(detected)
                undoStack = (undoStack + listOf(previousPoints)).takeLast(MAX_UNDO_STEPS)
                points = normalized
                message = if (normalized.isEmpty()) {
                    "按当前灵敏度未识别到物体，可点击图片手动添加或撤销"
                } else {
                    "已按当前灵敏度重新识别：共 ${normalized.size} 个"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                message = "重新识别失败：${
                    t.message?.takeIf { it.isNotBlank() } ?: "请稍后重试"
                }"
            } finally {
                busyLabel = null
            }
            message?.let { snackbarHostState.showSnackbar(it) }
        }
    }

    val handlePointTap: (Float, Float, Int?) -> Unit = { xNorm, yNorm, hitId ->
        if (busyLabel == null && source != null) {
            if (hitId != null) {
                val remaining = points.filterNot { it.id == hitId }
                if (remaining.size != points.size) {
                    undoStack = (undoStack + listOf(points)).takeLast(MAX_UNDO_STEPS)
                    points = normalizeCountPoints(remaining)
                }
            } else {
                undoStack = (undoStack + listOf(points)).takeLast(MAX_UNDO_STEPS)
                points = normalizeCountPoints(
                    points + CountPoint(id = 0, xNorm = xNorm, yNorm = yNorm),
                )
            }
        }
    }

    val exportImage: () -> Unit = export@{
        val bitmap = source ?: return@export
        if (busyLabel != null) return@export
        val snapshot = points
        busyLabel = "正在导出图片…"
        scope.launch {
            var exportedFile: File? = null
            var message: String? = null
            try {
                val file = withContext(Dispatchers.IO) {
                    val target = storage.createExportFile("智能计数", "jpg")
                    try {
                        val rendered = AdvancedScannerEngine.renderCountResult(bitmap, snapshot)
                        try {
                            FileOutputStream(target).use { output ->
                                val ok = rendered.compress(
                                    Bitmap.CompressFormat.JPEG,
                                    EXPORT_JPEG_QUALITY,
                                    output,
                                )
                                if (!ok) throw IOException("图片编码失败")
                                output.flush()
                            }
                            if (target.length() <= 0L) throw IOException("导出图片为空")
                        } finally {
                            if (!rendered.isRecycled) rendered.recycle()
                        }
                        target
                    } catch (t: Throwable) {
                        storage.deleteFileQuietly(target.absolutePath)
                        throw t
                    }
                }
                exportedFile = file
                val shareUri = withContext(Dispatchers.IO) { storage.getShareUri(file) }
                busyLabel = null
                val shared = shareCountResult(context, shareUri, "分享带标号计数图片")
                message = if (shared) {
                    "已导出并打开系统分享（共 ${snapshot.size} 个）"
                } else {
                    "图片已保存到导出目录，但未能打开系统分享"
                }
            } catch (e: CancellationException) {
                exportedFile?.let { storage.deleteFileQuietly(it.absolutePath) }
                throw e
            } catch (t: Throwable) {
                exportedFile?.let { storage.deleteFileQuietly(it.absolutePath) }
                message = "导出失败：${t.message?.takeIf { it.isNotBlank() } ?: "请稍后重试"}"
            } finally {
                busyLabel = null
            }
            message?.let { snackbarHostState.showSnackbar(it) }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "智能计数",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "自动识别 · 点击纠偏",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            if (busyLabel == null) picker.launch("image/*")
                        },
                        enabled = !busy,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("相册")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // 高度充足时画布自动扩展；小屏、横屏或大字号下整体可滚动，画布至少保留 236dp。
            val stageHeight = (maxHeight - 368.dp).coerceAtLeast(236.dp)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CountHeroCard(
                    count = points.size,
                    hasImage = source != null,
                    hasPoints = points.isNotEmpty(),
                    busy = busy,
                    modifier = Modifier.fillMaxWidth(),
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(stageHeight),
                    shape = RoundedCornerShape(24.dp),
                    color = CounterStage,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        val currentBitmap = source
                        if (currentBitmap != null) {
                            CounterCanvas(
                                bitmap = currentBitmap,
                                points = points,
                                enabled = !busy,
                                onTap = handlePointTap,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            CounterEmptyStage(
                                busy = busy,
                                onPick = {
                                    if (busyLabel == null) picker.launch("image/*")
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        val label = busyLabel
                        if (label != null) {
                            CounterBusyOverlay(
                                label = label,
                                modifier = Modifier.matchParentSize(),
                            )
                        }
                    }
                }

                CounterControls(
                    sensitivity = sensitivity,
                    onSensitivityChange = { sensitivity = it.coerceIn(0f, 1f) },
                    hasImage = source != null,
                    pointCount = points.size,
                    canUndo = undoStack.isNotEmpty(),
                    busy = busy,
                    onRedetect = redetect,
                    onUndo = undoLastEdit,
                    onClear = clearAll,
                    onExport = exportImage,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 顶部计数大卡片
// ---------------------------------------------------------------------------------------------

@Composable
private fun CountHeroCard(
    count: Int,
    hasImage: Boolean,
    hasPoints: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val subtitle = when {
        !hasImage -> "从相册选图，自动识别可数物体"
        busy -> "正在更新识别结果…"
        !hasPoints -> "还没有标点，点击下方图片空白处手动添加"
        else -> "点击空白处加点 · 点击圆点附近删除"
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        color = colors.primary,
        contentColor = colors.onPrimary,
        shadowElevation = 6.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.10f),
                            Color.Transparent,
                        ),
                    ),
                )
                .padding(horizontal = 20.dp, vertical = 15.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "当前物体总数",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onPrimary.copy(alpha = 0.82f),
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "共",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onPrimary.copy(alpha = 0.88f),
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.headlineLarge,
                            fontSize = 44.sp,
                            lineHeight = 46.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.onPrimary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "个",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onPrimary,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimary.copy(alpha = 0.78f),
                        lineHeight = 17.sp,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Surface(
                    modifier = Modifier.size(52.dp),
                    shape = CircleShape,
                    color = colors.onPrimary.copy(alpha = 0.13f),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(25.dp),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 画布、空状态与忙碌遮罩
// ---------------------------------------------------------------------------------------------

@Composable
private fun CounterCanvas(
    bitmap: Bitmap,
    points: List<CountPoint>,
    enabled: Boolean,
    onTap: (xNorm: Float, yNorm: Float, hitId: Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val textMeasurer = rememberTextMeasurer()
    val latestPoints by rememberUpdatedState(points)
    val latestOnTap by rememberUpdatedState(onTap)

    Canvas(
        modifier = modifier
            .semantics {
                contentDescription =
                    "计数画布，当前 ${points.size} 个标点。点击图片空白处添加标点，点击已有圆点附近删除该点。"
            }
            .pointerInput(bitmap, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { tap ->
                    val fit = fitRect(
                        canvasWidth = size.width.toFloat(),
                        canvasHeight = size.height.toFloat(),
                        imageWidth = bitmap.width,
                        imageHeight = bitmap.height,
                    )
                    if (fit.width <= 0f || fit.height <= 0f) return@detectTapGestures
                    if (tap.x < fit.left || tap.x > fit.right ||
                        tap.y < fit.top || tap.y > fit.bottom
                    ) {
                        return@detectTapGestures
                    }

                    val dotRadius = dotRadiusPx(fit)
                    val hitRadius = max(dotRadius * 1.6f, 24.dp.toPx())
                    var hitId: Int? = null
                    var bestDistance = Float.MAX_VALUE
                    for (point in latestPoints) {
                        val center = pointCenterPx(fit, point, dotRadius)
                        val distance = hypot(
                            (tap.x - center.x).toDouble(),
                            (tap.y - center.y).toDouble(),
                        ).toFloat()
                        if (distance <= hitRadius && distance < bestDistance) {
                            bestDistance = distance
                            hitId = point.id
                        }
                    }

                    latestOnTap(
                        ((tap.x - fit.left) / fit.width).coerceIn(0f, 1f),
                        ((tap.y - fit.top) / fit.height).coerceIn(0f, 1f),
                        hitId,
                    )
                }
            },
    ) {
        val fit = fitRect(
            canvasWidth = size.width,
            canvasHeight = size.height,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
        )
        if (fit.width <= 0f || fit.height <= 0f) return@Canvas

        drawImage(
            image = imageBitmap,
            dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
            dstSize = IntSize(
                width = fit.width.roundToInt().coerceAtLeast(1),
                height = fit.height.roundToInt().coerceAtLeast(1),
            ),
            filterQuality = FilterQuality.Medium,
        )

        val dotRadius = dotRadiusPx(fit)
        val baseStyle = TextStyle(
            color = CounterDotText,
            fontWeight = FontWeight.Bold,
        )
        for (point in points) {
            val center = pointCenterPx(fit, point, dotRadius)

            drawCircle(
                color = Color.Black.copy(alpha = 0.38f),
                radius = dotRadius * 1.12f,
                center = Offset(
                    center.x + dotRadius * 0.08f,
                    center.y + dotRadius * 0.15f,
                ),
            )
            drawCircle(
                color = CounterDotRing,
                radius = dotRadius * 1.10f,
                center = center,
            )
            drawCircle(
                color = CounterDotFill,
                radius = dotRadius * 0.92f,
                center = center,
            )

            val label = point.id.toString()
            var textSizePx = dotRadius * 1.08f
            if (label.length >= 3) textSizePx *= 0.82f else if (label.length == 2) textSizePx *= 0.94f
            var labelLayout = textMeasurer.measure(
                text = label,
                style = baseStyle.copy(
                    fontSize = textSizePx.toSp(),
                    lineHeight = (textSizePx * 1.12f).toSp(),
                ),
                maxLines = 1,
            )
            val maxLabelWidth = dotRadius * 1.55f
            if (labelLayout.size.width > maxLabelWidth && labelLayout.size.width > 0) {
                val adjusted = textSizePx * (maxLabelWidth / labelLayout.size.width.toFloat())
                labelLayout = textMeasurer.measure(
                    text = label,
                    style = baseStyle.copy(
                        fontSize = adjusted.toSp(),
                        lineHeight = (adjusted * 1.12f).toSp(),
                    ),
                    maxLines = 1,
                )
            }

            drawText(
                textLayoutResult = labelLayout,
                topLeft = Offset(
                    x = center.x - labelLayout.size.width / 2f,
                    y = center.y - labelLayout.size.height / 2f,
                ),
            )
        }
    }
}

@Composable
private fun CounterEmptyStage(
    busy: Boolean,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                modifier = Modifier.size(60.dp),
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(27.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "选择一张图片开始计数",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "自动识别后，点击空白处 +1，点击圆点附近 -1",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.64f),
                textAlign = TextAlign.Center,
                lineHeight = 18.sp,
                modifier = Modifier.widthIn(max = 280.dp),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onPick,
                enabled = !busy,
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = CounterStage,
                    disabledContainerColor = Color.White.copy(alpha = 0.35f),
                    disabledContentColor = CounterStage.copy(alpha = 0.65f),
                ),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text("从相册选择图片", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun CounterBusyOverlay(
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(Color.Black.copy(alpha = 0.52f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(34.dp),
                color = Color.White,
                strokeWidth = 3.dp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 底部操作面板：灵敏度滑块、重新识别、撤销、清零、导出
// ---------------------------------------------------------------------------------------------

@Composable
private fun CounterControls(
    sensitivity: Float,
    onSensitivityChange: (Float) -> Unit,
    hasImage: Boolean,
    pointCount: Int,
    canUndo: Boolean,
    busy: Boolean,
    onRedetect: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = "识别灵敏度",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = CircleShape,
                    color = colors.primaryContainer,
                ) {
                    Text(
                        text = "${(sensitivity * 100f).roundToInt()}%",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onPrimaryContainer,
                    )
                }
            }

            Slider(
                value = sensitivity,
                onValueChange = { onSensitivityChange(it) },
                enabled = hasImage && !busy,
                valueRange = 0f..1f,
                steps = 9,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = "识别灵敏度，当前 ${(sensitivity * 100f).roundToInt()}%"
                    },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onRedetect,
                    enabled = hasImage && !busy,
                    modifier = Modifier
                        .weight(1.2f)
                        .height(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "重新识别",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                OutlinedButton(
                    onClick = onUndo,
                    enabled = canUndo && !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Undo,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "撤销",
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }
                OutlinedButton(
                    onClick = onClear,
                    enabled = pointCount > 0 && !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.error,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "清零",
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Button(
                onClick = onExport,
                enabled = hasImage && !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "导出带标号图片",
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 坐标映射、标点规范化与系统分享
// ---------------------------------------------------------------------------------------------

private data class FitRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/** 与 ContentScale.Fit 一致的画布映射：等比缩放并水平/垂直居中。 */
private fun fitRect(
    canvasWidth: Float,
    canvasHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
): FitRect {
    if (canvasWidth <= 0f || canvasHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) {
        return FitRect(left = 0f, top = 0f, width = 0f, height = 0f)
    }
    val scale = min(
        canvasWidth / imageWidth.toFloat(),
        canvasHeight / imageHeight.toFloat(),
    )
    val drawWidth = imageWidth.toFloat() * scale
    val drawHeight = imageHeight.toFloat() * scale
    return FitRect(
        left = (canvasWidth - drawWidth) / 2f,
        top = (canvasHeight - drawHeight) / 2f,
        width = drawWidth,
        height = drawHeight,
    )
}

private fun Density.dotRadiusPx(fit: FitRect): Float {
    val shortSide = min(fit.width, fit.height)
    return (shortSide * 0.038f)
        .coerceIn(12.dp.toPx(), 18.dp.toPx())
        .coerceAtMost(shortSide * 0.28f)
}

/** 把归一化标点映射到画布像素，并将圆点中心限制在图片边界内。 */
private fun pointCenterPx(
    fit: FitRect,
    point: CountPoint,
    dotRadius: Float,
): Offset {
    val xNorm = point.xNorm.coerceIn(0f, 1f)
    val yNorm = point.yNorm.coerceIn(0f, 1f)
    val insetX = min(dotRadius, fit.width / 2f)
    val insetY = min(dotRadius, fit.height / 2f)
    val rawX = fit.left + xNorm * fit.width
    val rawY = fit.top + yNorm * fit.height
    return Offset(
        x = rawX.coerceIn(fit.left + insetX, fit.right - insetX),
        y = rawY.coerceIn(fit.top + insetY, fit.bottom - insetY),
    )
}

/**
 * 与 [AdvancedScannerEngine.renderCountResult] 保持同一视觉编号顺序：
 * 先按 y 的 0.05 分带从上到下，再按 x 从左到右，最后重排为 1..n。
 */
private fun normalizeCountPoints(rawPoints: List<CountPoint>): List<CountPoint> =
    rawPoints
        .filter { it.xNorm.isFinite() && it.yNorm.isFinite() }
        .map { it.xNorm.coerceIn(0f, 1f) to it.yNorm.coerceIn(0f, 1f) }
        .sortedWith(
            compareBy<Pair<Float, Float>> { (it.second / 0.05f).toInt() }
                .thenBy { it.first },
        )
        .mapIndexed { index, (xNorm, yNorm) ->
            CountPoint(id = index + 1, xNorm = xNorm, yNorm = yNorm)
        }

private fun shareCountResult(
    context: Context,
    uri: Uri,
    chooserTitle: String,
): Boolean {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "带标号计数图片", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return try {
        context.startActivity(chooser)
        true
    } catch (_: Exception) {
        false
    }
}

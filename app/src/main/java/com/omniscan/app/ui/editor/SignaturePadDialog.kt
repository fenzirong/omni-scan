package com.omniscan.app.ui.editor

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omniscan.app.data.model.SignatureItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** 手写签名可选墨色：黑 / 蓝 / 红。 */
private val SIGNATURE_COLORS: List<Int> = listOf(
    0xFF111111.toInt(),
    0xFF1565C0.toInt(),
    0xFFD32F2F.toInt(),
)

/** 笔触粗细档位（dp）。 */
private val SIGNATURE_THICKNESS: List<Pair<String, Float>> = listOf(
    "细" to 3f,
    "中" to 6f,
    "粗" to 10f,
)

/** 一笔手写笔迹（像素坐标相对签名板画布，粗细以 dp 记录以便任意密度下栅格化）。 */
private data class InkStroke(
    val points: List<Offset>,
    val colorArgb: Int,
    val widthDp: Float,
)

/**
 * 电子签名弹窗：支持「手写签名」与「签名库」两个页签。
 *
 * - 手写页签：Compose [Canvas] + `pointerInput` 平滑笔迹，黑 / 蓝 / 红三色、细 / 中 / 粗三档笔触、
 *   清除重写；保存时将笔迹栅格化为**透明背景**位图并裁剪空白边缘（保留少量内边距），通过
 *   [onCreateSignature] 存入签名库并叠加到页面。
 * - 签名库页签：直接点选历史签名复用，或删除旧签名。
 */
@Composable
fun SignaturePadDialog(
    signatures: List<SignatureItem>,
    previews: Map<Long, Bitmap>,
    onDismiss: () -> Unit,
    onCreateSignature: (name: String, bitmap: Bitmap) -> Unit,
    onSelectSignature: (SignatureItem) -> Unit,
    onDeleteSignature: (SignatureItem) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }

    // 手写状态提升到弹窗层级：切换页签不会丢失尚未保存的笔迹。
    var strokes by remember { mutableStateOf<List<InkStroke>>(emptyList()) }
    var livePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var colorArgb by remember { mutableIntStateOf(SIGNATURE_COLORS.first()) }
    var widthDp by remember { mutableFloatStateOf(SIGNATURE_THICKNESS[1].second) }
    var signatureName by remember { mutableStateOf("") }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var hint by remember { mutableStateOf<String?>(null) }
    val density = LocalDensity.current.density

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.9f)
                .imePadding(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // ---- 标题栏 ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Draw,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "电子签名",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "手写新签名，或从签名库点选复用",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭签名弹窗")
                    }
                }

                Spacer(Modifier.height(8.dp))

                // ---- 页签切换 ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(4.dp),
                ) {
                    SegmentTab(
                        text = "手写签名",
                        selected = tab == 0,
                        modifier = Modifier.weight(1f),
                        onClick = { tab = 0 },
                    )
                    SegmentTab(
                        text = "签名库 (${signatures.size})",
                        selected = tab == 1,
                        modifier = Modifier.weight(1f),
                        onClick = { tab = 1 },
                    )
                }

                if (tab == 0) {
                    // ---- 墨色与粗细 ----
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "墨色",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SIGNATURE_COLORS.forEach { argb ->
                                val selected = colorArgb == argb
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            shape = CircleShape,
                                        )
                                        .padding(4.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb))
                                        .clickable { colorArgb = argb },
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SIGNATURE_THICKNESS.forEach { (label, dp) ->
                                val selected = widthDp == dp
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        )
                                        .clickable { widthDp = dp }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    // ---- 签名名称 ----
                    OutlinedTextField(
                        value = signatureName,
                        onValueChange = { signatureName = it.take(24) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        placeholder = { Text("签名名称（可选，默认按时间命名）") },
                    )

                    // ---- 手写画布 ----
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(16.dp),
                            )
                            .onSizeChanged { canvasSize = it }
                            .pointerInput(colorArgb, widthDp) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    val width = size.width.toFloat().coerceAtLeast(1f)
                                    val height = size.height.toFloat().coerceAtLeast(1f)
                                    val points = mutableListOf(
                                        Offset(down.position.x.coerceIn(0f, width), down.position.y.coerceIn(0f, height)),
                                    )
                                    livePoints = points.toList()
                                    drag(down.id) { change ->
                                        val pos = Offset(
                                            change.position.x.coerceIn(0f, width),
                                            change.position.y.coerceIn(0f, height),
                                        )
                                        if ((pos - points.last()).getDistance() >= 1.2f) {
                                            points.add(pos)
                                            livePoints = points.toList()
                                        }
                                        change.consume()
                                    }
                                    if (points.isNotEmpty()) {
                                        strokes = strokes + InkStroke(points.toList(), colorArgb, widthDp)
                                    }
                                    livePoints = emptyList()
                                }
                            },
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // 书写参考线
                            drawLine(
                                color = Color(0xFFE0E0E0),
                                start = Offset(size.width * 0.07f, size.height * 0.74f),
                                end = Offset(size.width * 0.93f, size.height * 0.74f),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f),
                            )
                            strokes.forEach { stroke ->
                                drawInkStroke(
                                    points = stroke.points,
                                    color = Color(stroke.colorArgb),
                                    widthPx = stroke.widthDp.dp.toPx(),
                                )
                            }
                            if (livePoints.isNotEmpty()) {
                                drawInkStroke(
                                    points = livePoints,
                                    color = Color(colorArgb),
                                    widthPx = widthDp.dp.toPx(),
                                )
                            }
                        }
                        if (strokes.isEmpty() && livePoints.isEmpty()) {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Draw,
                                    contentDescription = null,
                                    tint = Color(0xFFBDBDBD),
                                    modifier = Modifier.size(40.dp),
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "请在此处手写签名",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF9E9E9E),
                                )
                            }
                        }
                    }

                    hint?.let { message ->
                        Text(
                            text = message,
                            modifier = Modifier.padding(horizontal = 20.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    // ---- 操作按钮 ----
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                strokes = emptyList()
                                livePoints = emptyList()
                                hint = null
                            },
                            enabled = strokes.isNotEmpty(),
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("清除重写")
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                val bitmap = rasterizeSignature(
                                    strokes = strokes,
                                    widthPx = canvasSize.width,
                                    heightPx = canvasSize.height,
                                    density = density,
                                )
                                if (bitmap == null) {
                                    hint = "请先在签名板上手写签名"
                                } else {
                                    hint = null
                                    val name = signatureName.trim().ifBlank { defaultSignatureName() }
                                    onCreateSignature(name, bitmap)
                                }
                            },
                            enabled = strokes.isNotEmpty(),
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("保存并使用")
                        }
                    }
                } else {
                    // ---- 签名库 ----
                    if (signatures.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Draw,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(52.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "签名库还是空的",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "切换到「手写签名」写一个签名并保存，之后就能在这里一键复用。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(items = signatures, key = { it.id }) { item ->
                                SignatureLibraryCard(
                                    item = item,
                                    preview = previews[item.id],
                                    onSelect = { onSelectSignature(item) },
                                    onDelete = { onDeleteSignature(item) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 弹窗内部的胶囊式页签。 */
@Composable
private fun SegmentTab(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 签名库中的单个签名卡片：点击复用，右下角删除。 */
@Composable
private fun SignatureLibraryCard(
    item: SignatureItem,
    preview: Bitmap?,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                shape = RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onSelect)
            .padding(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White)
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null && !preview.isRecycled) {
                Image(
                    bitmap = remember(preview) { preview.asImageBitmap() },
                    contentDescription = "签名 ${item.name}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = "预览加载中…",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9E9E9E),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatSignatureDate(item.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除签名 ${item.name}",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

// =========================================================================
// 绘图 / 栅格化工具
// =========================================================================

/** 在 Compose 画布上绘制一笔平滑笔迹（相邻采样点取中点做二次贝塞尔）。 */
private fun DrawScope.drawInkStroke(
    points: List<Offset>,
    color: Color,
    widthPx: Float,
) {
    if (points.isEmpty()) return
    val strokeWidth = max(1f, widthPx)
    if (points.size == 1) {
        drawCircle(color = color, radius = strokeWidth / 2f, center = points[0])
        return
    }
    drawPath(
        path = buildComposeSmoothPath(points),
        color = color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun buildComposeSmoothPath(points: List<Offset>): Path {
    val path = Path()
    path.moveTo(points[0].x, points[0].y)
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return path
    }
    for (i in 1 until points.size - 1) {
        val midX = (points[i].x + points[i + 1].x) / 2f
        val midY = (points[i].y + points[i + 1].y) / 2f
        path.quadraticBezierTo(points[i].x, points[i].y, midX, midY)
    }
    path.lineTo(points.last().x, points.last().y)
    return path
}

private fun buildAndroidSmoothPath(points: List<Offset>): android.graphics.Path {
    val path = android.graphics.Path()
    path.moveTo(points[0].x, points[0].y)
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return path
    }
    for (i in 1 until points.size - 1) {
        val midX = (points[i].x + points[i + 1].x) / 2f
        val midY = (points[i].y + points[i + 1].y) / 2f
        path.quadTo(points[i].x, points[i].y, midX, midY)
    }
    path.lineTo(points.last().x, points.last().y)
    return path
}

/**
 * 把签名板上的笔迹按 1:1 像素栅格化到透明 ARGB_8888 位图，并裁剪掉四周完全透明的空白，
 * 在有效内容外保留一圈内边距，保证笔画边缘的抗锯齿像素不被切掉。
 *
 * @return 透明背景的可变签名位图；没有有效笔迹时返回 null。
 */
private fun rasterizeSignature(
    strokes: List<InkStroke>,
    widthPx: Int,
    heightPx: Int,
    density: Float,
    paddingDp: Float = 8f,
): Bitmap? {
    if (widthPx <= 0 || heightPx <= 0 || strokes.isEmpty()) return null
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val full = try {
        Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    } catch (_: Throwable) {
        return null
    }
    try {
        val canvas = android.graphics.Canvas(full)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        for (stroke in strokes) {
            val pts = stroke.points
            if (pts.isEmpty()) continue
            paint.color = stroke.colorArgb
            paint.strokeWidth = max(1f, stroke.widthDp * safeDensity)
            if (pts.size == 1) {
                paint.style = android.graphics.Paint.Style.FILL
                canvas.drawCircle(pts[0].x, pts[0].y, paint.strokeWidth / 2f, paint)
                paint.style = android.graphics.Paint.Style.STROKE
            } else {
                canvas.drawPath(buildAndroidSmoothPath(pts), paint)
            }
        }

        // 扫描非透明像素的最小包围盒。
        val pixels = IntArray(widthPx * heightPx)
        full.getPixels(pixels, 0, widthPx, 0, 0, widthPx, heightPx)
        var minX = widthPx
        var minY = heightPx
        var maxX = -1
        var maxY = -1
        for (y in 0 until heightPx) {
            val rowOffset = y * widthPx
            for (x in 0 until widthPx) {
                if ((pixels[rowOffset + x] ushr 24) != 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null

        val padding = (paddingDp * safeDensity).roundToInt().coerceAtLeast(0)
        val left = (minX - padding).coerceAtLeast(0)
        val top = (minY - padding).coerceAtLeast(0)
        val right = (maxX + 1 + padding).coerceAtMost(widthPx)
        val bottom = (maxY + 1 + padding).coerceAtMost(heightPx)
        val outWidth = right - left
        val outHeight = bottom - top
        if (outWidth <= 0 || outHeight <= 0) return null

        // createBitmap 的区域版本可能共享或不可变，这里复制成独立可变位图再释放临时位图。
        val result = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val resultCanvas = android.graphics.Canvas(result)
        val srcRect = android.graphics.Rect(left, top, right, bottom)
        val dstRect = android.graphics.Rect(0, 0, outWidth, outHeight)
        resultCanvas.drawBitmap(full, srcRect, dstRect, android.graphics.Paint())
        full.recycle()
        return result
    } catch (_: Throwable) {
        if (!full.isRecycled) full.recycle()
        return null
    }
}

private fun defaultSignatureName(): String =
    "手写签名 " + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())

private fun formatSignatureDate(timestamp: Long): String = try {
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
} catch (_: Throwable) {
    ""
}

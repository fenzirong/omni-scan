package com.omniscan.app.ui.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.PointNorm
import com.omniscan.app.engine.cv.DocumentDetector
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// Constants & palette
// ---------------------------------------------------------------------------

/** Longest side of the working copy shown on the crop canvas; keeps decode memory bounded. */
private const val CROP_PREVIEW_MAX_SIDE = 2560

/** Touch radius (in dp) within which a press grabs the nearest corner handle. */
private const val CORNER_HIT_RADIUS_DP = 56f

/** Zoom factor applied inside the magnifier loupe while a corner is being dragged. */
private const val MAGNIFIER_ZOOM = 2.6f

/** Corner index constants matching the clockwise TL, TR, BR, BL order. */
private const val CORNER_TL = 0
private const val CORNER_TR = 1
private const val CORNER_BR = 2
private const val CORNER_BL = 3

/** Fixed dark palette for the crop workspace. */
private object CropPalette {
    val Background = Color(0xFF0B100F)
    val Surface = Color(0xFF121918)
    val SurfaceElevated = Color(0xFF1A2321)
    val OnDark = Color(0xFFF3F8F6)
    val OnDarkMuted = Color(0xB3F3F8F6)
    val Accent = Color(0xFF2EE6C5)
    val AccentDeep = Color(0xFF00382F)
    val ConfirmGreen = Color(0xFF1DA765)
    val Error = Color(0xFFFF8A80)
    val Outline = Color(0x33FFFFFF)
}

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

/**
 * Interactive four-corner perspective crop editor.
 *
 * The source image at [originalImagePath] is decoded off the main thread with
 * sub-sampling and EXIF rotation applied, then drawn with [ContentScale.Fit].
 * [imageRect] is computed from the very same fit equation, so normalized
 * [CornerPoints] map exactly onto the displayed pixels.
 *
 * Dragging moves the nearest corner inside the image (clamped to `0f..1f`).
 * While a corner is held, a circular magnifier loupe appears in the corner of
 * the canvas farthest from the finger and shows the zoomed page edge and quad.
 *
 * @param initialCorners starting quad, normally the live corners reported by the scanner.
 * @param onConfirm invoked with the final normalized corners when the green button is pressed.
 * @param onRetake invoked by the back arrow, the "重拍" tool and the load-error state.
 */
@Composable
fun CropAdjustScreen(
    originalImagePath: String,
    initialCorners: CornerPoints,
    onConfirm: (CornerPoints) -> Unit,
    onRetake: () -> Unit,
) {
    // ---- State ------------------------------------------------------------
    var bitmap by remember(originalImagePath) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(originalImagePath) { mutableStateOf(true) }
    var loadFailed by remember(originalImagePath) { mutableStateOf(false) }
    var corners by remember(originalImagePath) { mutableStateOf(sanitizeCorners(initialCorners)) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var activeCorner by remember { mutableStateOf(-1) }
    var isRedetecting by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    val onConfirmNow by rememberUpdatedState(onConfirm)
    val onRetakeNow by rememberUpdatedState(onRetake)

    // ---- Load a memory-safe, upright copy of the source image -------------
    LaunchedEffect(originalImagePath) {
        isLoading = true
        loadFailed = false
        val loaded = withContext(Dispatchers.IO) {
            runCatching { decodeSampledBitmap(originalImagePath, CROP_PREVIEW_MAX_SIDE) }.getOrNull()
        }
        bitmap = loaded
        loadFailed = loaded == null
        isLoading = false
    }

    // Auto-dismiss transient notices.
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2400)
            notice = null
        }
    }

    val imageBitmap: ImageBitmap? = remember(bitmap) {
        bitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }

    // Exact rectangle the image occupies under ContentScale.Fit inside the canvas area.
    val imageRect: Rect = remember(containerSize, bitmap) {
        val source = bitmap
        if (source == null || source.isRecycled) {
            Rect.Zero
        } else {
            computeFitRect(
                containerWidth = containerSize.width.toFloat(),
                containerHeight = containerSize.height.toFloat(),
                imageWidth = source.width.toFloat(),
                imageHeight = source.height.toFloat(),
            )
        }
    }

    val canEdit = bitmap != null && !isLoading && !loadFailed && imageRect.width > 0f && imageRect.height > 0f

    // ---- Corner dragging ---------------------------------------------------
    val dragModifier = Modifier
        .semantics { contentDescription = "切边区域：拖动四个角点对齐文档边缘" }
        .pointerInput(bitmap, imageRect) {
            if (bitmap == null || imageRect.width <= 0f || imageRect.height <= 0f) {
                return@pointerInput
            }
            val hitRadius = CORNER_HIT_RADIUS_DP.dp.toPx()
            detectDragGestures(
                onDragStart = { position ->
                    val handles = corners.points().map { it.toDisplay(imageRect) }
                    var nearest = -1
                    var bestDistance = Float.MAX_VALUE
                    handles.forEachIndexed { index, handle ->
                        val distance = hypot(handle.x - position.x, handle.y - position.y)
                        if (distance < bestDistance) {
                            bestDistance = distance
                            nearest = index
                        }
                    }
                    activeCorner = if (nearest >= 0 && bestDistance <= hitRadius) nearest else -1
                },
                onDrag = { change, _ ->
                    val index = activeCorner
                    if (index in CORNER_TL..CORNER_BL) {
                        change.consume()
                        val normalized = change.position.toNormalized(imageRect)
                        corners = corners.withPoint(index, normalized)
                    }
                },
                onDragEnd = { activeCorner = -1 },
                onDragCancel = { activeCorner = -1 },
            )
        }

    // ---- Actions -----------------------------------------------------------
    fun redetect() {
        val source = bitmap
        if (source == null || source.isRecycled || isRedetecting) return
        isRedetecting = true
        activeCorner = -1
        scope.launch {
            val detected = withContext(Dispatchers.Default) {
                runCatching { DocumentDetector.detectDocumentCorners(source) }.getOrNull()
            }
            isRedetecting = false
            if (detected != null) {
                corners = sanitizeCorners(detected)
                notice = "已重新识别文档边缘"
            } else {
                notice = "未检测到清晰边缘，请手动拖动角点"
            }
        }
    }

    fun fillWholeImage() {
        if (!canEdit) return
        activeCorner = -1
        corners = CornerPoints.FULL
        notice = "已铺满全图"
    }

    fun confirm() {
        if (!canEdit) return
        val problem = validateQuad(corners)
        if (problem != null) {
            notice = problem
            return
        }
        onConfirmNow(corners)
    }

    // ---- Layout ------------------------------------------------------------
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CropPalette.Background),
    ) {
        CropTopBar(onBack = { onRetakeNow() })

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(CropPalette.Background)
                .onSizeChanged { containerSize = it },
        ) {
            when {
                isLoading -> CropLoadingState()

                bitmap == null || loadFailed -> CropErrorState(onRetake = { onRetakeNow() })

                else -> {
                    val bmp = bitmap
                    val frame = imageBitmap
                    if (bmp != null && frame != null) {
                        // The image fills the entire canvas area with ContentScale.Fit ...
                        Image(
                            bitmap = frame,
                            contentDescription = "待裁剪的原始图片",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                        // ... so imageRect (computed with the identical fit equation) is exact,
                        // and the overlay below shares the same coordinate space and size.
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(dragModifier),
                        ) {
                            if (imageRect.width <= 0f || imageRect.height <= 0f) return@Canvas
                            val points = corners.points().map { it.toDisplay(imageRect) }
                            drawCropScene(
                                points = points,
                                imageRect = imageRect,
                                image = frame,
                                bitmapWidth = bmp.width,
                                bitmapHeight = bmp.height,
                                activeIndex = activeCorner,
                            )
                        }
                    }
                }
            }

            val currentNotice = notice
            if (currentNotice != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp, start = 24.dp, end = 24.dp),
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.74f),
                    border = BorderStroke(1.dp, CropPalette.Outline),
                ) {
                    Text(
                        text = currentNotice,
                        color = CropPalette.OnDark,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
        }

        CropBottomBar(
            isRedetecting = isRedetecting,
            canEdit = canEdit,
            onAutoDetect = { redetect() },
            onFillFull = { fillWholeImage() },
            onRetake = { onRetakeNow() },
            onConfirm = { confirm() },
        )
    }
}

// ---------------------------------------------------------------------------
// Top bar / bottom toolbar
// ---------------------------------------------------------------------------

@Composable
private fun CropTopBar(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.Rounded.ArrowBack,
                contentDescription = "返回重拍",
                tint = CropPalette.OnDark,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "调整切边",
                color = CropPalette.OnDark,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "拖动四个角点，对齐纸张边缘",
                color = CropPalette.OnDarkMuted,
                fontSize = 12.sp,
            )
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = CropPalette.Accent.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, CropPalette.Accent.copy(alpha = 0.4f)),
        ) {
            Text(
                text = "精修",
                color = CropPalette.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun CropBottomBar(
    isRedetecting: Boolean,
    canEdit: Boolean,
    onAutoDetect: () -> Unit,
    onFillFull: () -> Unit,
    onRetake: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = CropPalette.Surface,
        shadowElevation = 12.dp,
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CropToolButton(
                    icon = Icons.Rounded.AutoAwesome,
                    label = "重新检测",
                    description = "重新自动检测文档边缘",
                    enabled = canEdit && !isRedetecting,
                    busy = isRedetecting,
                    onClick = onAutoDetect,
                    modifier = Modifier.weight(1f),
                )
                CropToolButton(
                    icon = Icons.Rounded.Fullscreen,
                    label = "全图铺满",
                    description = "切边恢复为全图铺满",
                    enabled = canEdit && !isRedetecting,
                    onClick = onFillFull,
                    modifier = Modifier.weight(1f),
                )
                CropToolButton(
                    icon = Icons.Rounded.CameraAlt,
                    label = "重拍",
                    description = "重拍原图",
                    enabled = canEdit && !isRedetecting,
                    onClick = onRetake,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(10.dp))

            Button(
                onClick = onConfirm,
                enabled = canEdit && !isRedetecting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CropPalette.ConfirmGreen,
                    contentColor = Color.White,
                    disabledContainerColor = CropPalette.ConfirmGreen.copy(alpha = 0.38f),
                    disabledContentColor = Color.White.copy(alpha = 0.55f),
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "确认切边",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun CropToolButton(
    icon: ImageVector,
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    val active = enabled || busy
    val contentColor = if (active) CropPalette.OnDark else CropPalette.OnDarkMuted.copy(alpha = 0.45f)
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(64.dp),
        shape = RoundedCornerShape(16.dp),
        color = CropPalette.SurfaceElevated,
        border = BorderStroke(1.dp, CropPalette.Outline),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = CropPalette.Accent,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = description,
                    tint = contentColor,
                    modifier = Modifier.size(21.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = label,
                color = contentColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CropLoadingState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(color = CropPalette.Accent, strokeWidth = 3.dp)
        Spacer(Modifier.height(14.dp))
        Text(text = "正在加载原图…", color = CropPalette.OnDarkMuted, fontSize = 13.sp)
    }
}

@Composable
private fun CropErrorState(onRetake: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(CropPalette.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = CropPalette.Error,
                modifier = Modifier.size(38.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = "无法加载原图",
            color = CropPalette.OnDark,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "图片文件可能已被移动或删除，请返回重新拍摄。",
            color = CropPalette.OnDarkMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onRetake,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = CropPalette.Accent,
                contentColor = CropPalette.AccentDeep,
            ),
        ) {
            Icon(
                imageVector = Icons.Rounded.CameraAlt,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(text = "重拍", fontWeight = FontWeight.SemiBold)
        }
    }
}

// ---------------------------------------------------------------------------
// Canvas drawing
// ---------------------------------------------------------------------------

/**
 * Draws, in order: the dim mask outside the quad, perspective third-lines, the
 * glowing quad outline, the magnifier loupe while dragging, and the handles.
 */
private fun DrawScope.drawCropScene(
    points: List<Offset>,
    imageRect: Rect,
    image: ImageBitmap?,
    bitmapWidth: Int,
    bitmapHeight: Int,
    activeIndex: Int,
) {
    if (points.size != 4) return

    // 1) Translucent mask covering everything outside the selected quad.
    val quad = Path().apply {
        moveTo(points[0].x, points[0].y)
        lineTo(points[1].x, points[1].y)
        lineTo(points[2].x, points[2].y)
        lineTo(points[3].x, points[3].y)
        close()
    }
    val mask = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(0f, 0f, size.width, size.height))
        addPath(quad)
    }
    drawPath(mask, color = Color.Black.copy(alpha = 0.62f))

    // 2) Perspective third-lines inside the quad (a subtle alignment aid).
    fun lerp(a: Offset, b: Offset, t: Float): Offset = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    val guideColor = Color.White.copy(alpha = 0.20f)
    val guideStroke = 1.dp.toPx()
    for (t in floatArrayOf(1f / 3f, 2f / 3f)) {
        drawLine(guideColor, lerp(points[0], points[1], t), lerp(points[3], points[2], t), strokeWidth = guideStroke)
        drawLine(guideColor, lerp(points[0], points[3], t), lerp(points[1], points[2], t), strokeWidth = guideStroke)
    }

    // 3) Soft glow behind the crisp teal outline.
    drawPath(
        path = quad,
        color = CropPalette.Accent.copy(alpha = 0.22f),
        style = Stroke(width = 10.dp.toPx(), join = StrokeJoin.Round),
    )
    drawPath(
        path = quad,
        color = CropPalette.Accent,
        style = Stroke(width = 2.5.dp.toPx(), join = StrokeJoin.Round),
    )

    // 4) Magnifier loupe while a corner is being dragged.
    if (activeIndex in CORNER_TL..CORNER_BL) {
        drawCornerMagnifier(
            points = points,
            activeIndex = activeIndex,
            imageRect = imageRect,
            image = image,
            bitmapWidth = bitmapWidth,
            bitmapHeight = bitmapHeight,
        )
    }

    // 5) Four draggable handles with a glowing outer halo.
    for (index in points.indices) {
        val center = points[index]
        val isActive = index == activeIndex
        val haloRadius = if (isActive) 32.dp.toPx() else 25.dp.toPx()
        val midRadius = if (isActive) 20.dp.toPx() else 17.dp.toPx()
        val ringRadius = if (isActive) 14.dp.toPx() else 12.dp.toPx()
        val dotRadius = if (isActive) 7.5.dp.toPx() else 6.5.dp.toPx()

        // Outer glow layers.
        drawCircle(
            color = CropPalette.Accent.copy(alpha = if (isActive) 0.16f else 0.10f),
            radius = haloRadius,
            center = center,
        )
        drawCircle(
            color = CropPalette.Accent.copy(alpha = if (isActive) 0.30f else 0.18f),
            radius = midRadius,
            center = center,
        )
        // Dark backing keeps the handle readable on white paper.
        drawCircle(
            color = Color.Black.copy(alpha = 0.38f),
            radius = ringRadius + 1.5.dp.toPx(),
            center = center,
        )
        drawCircle(
            color = if (isActive) Color.White else CropPalette.Accent,
            radius = ringRadius,
            center = center,
            style = Stroke(width = 2.5.dp.toPx()),
        )
        drawCircle(color = Color.White, radius = dotRadius, center = center)
        drawCircle(color = CropPalette.AccentDeep, radius = dotRadius * 0.42f, center = center)
    }
}

/**
 * Circular magnifier shown while corner [activeIndex] is dragged.
 *
 * The loupe sits near the top edge of the canvas on the horizontally opposite
 * side of the active corner, so the user's finger never hides it. Inside, the
 * source image is enlarged by [MAGNIFIER_ZOOM] around the active corner and the
 * full quad is projected into the same zoomed space to keep both adjacent page
 * edges visible for precise alignment.
 */
private fun DrawScope.drawCornerMagnifier(
    points: List<Offset>,
    activeIndex: Int,
    imageRect: Rect,
    image: ImageBitmap?,
    bitmapWidth: Int,
    bitmapHeight: Int,
) {
    if (image == null || bitmapWidth <= 0 || bitmapHeight <= 0) return
    if (imageRect.width <= 0f || imageRect.height <= 0f) return

    val radius = 58.dp.toPx()
    val margin = 14.dp.toPx()
    val gap = 12.dp.toPx()
    val activePoint = points[activeIndex]

    // Opposite horizontal side, top of the image area.
    val preferLeft = activePoint.x > imageRect.center.x
    val rawX = if (preferLeft) imageRect.left + radius + gap else imageRect.right - radius - gap
    val rawY = imageRect.top + radius + gap
    val minCenter = radius + margin
    val center = Offset(
        x = rawX.coerceIn(minCenter, max(minCenter, size.width - radius - margin)),
        y = rawY.coerceIn(minCenter, max(minCenter, size.height - radius - margin)),
    )

    val circleBounds = Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius)
    val circle = Path().apply { addOval(circleBounds) }

    // Soft drop shadow and dark backdrop behind the loupe.
    drawCircle(
        color = Color.Black.copy(alpha = 0.38f),
        radius = radius + 6.dp.toPx(),
        center = center + Offset(0f, 3.dp.toPx()),
    )
    drawCircle(color = Color(0xFF0F1514), radius = radius, center = center)

    clipPath(circle) {
        // Position of the dragged corner in bitmap pixels.
        val normX = ((activePoint.x - imageRect.left) / imageRect.width).coerceIn(0f, 1f)
        val normY = ((activePoint.y - imageRect.top) / imageRect.height).coerceIn(0f, 1f)
        val cornerPxX = normX * bitmapWidth
        val cornerPxY = normY * bitmapHeight

        // Screen pixels per bitmap pixel at 1x, then multiplied by the zoom factor.
        val zoomScale = (imageRect.width / bitmapWidth) * MAGNIFIER_ZOOM
        val destinationWidth = (bitmapWidth * zoomScale).roundToInt().coerceAtLeast(1)
        val destinationHeight = (bitmapHeight * zoomScale).roundToInt().coerceAtLeast(1)
        val destinationLeft = (center.x - cornerPxX * zoomScale).roundToInt()
        val destinationTop = (center.y - cornerPxY * zoomScale).roundToInt()

        // The enlarged image, translated so the active corner lands on the loupe center.
        drawImage(
            image = image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(bitmapWidth, bitmapHeight),
            dstOffset = IntOffset(destinationLeft, destinationTop),
            dstSize = IntSize(destinationWidth, destinationHeight),
            filterQuality = FilterQuality.Low,
        )

        // Project the whole quad into zoomed space so the cropped edges stay visible.
        val zoomed = points.map { point ->
            Offset(
                x = center.x + (point.x - activePoint.x) * MAGNIFIER_ZOOM,
                y = center.y + (point.y - activePoint.y) * MAGNIFIER_ZOOM,
            )
        }
        val zoomedQuad = Path().apply {
            moveTo(zoomed[0].x, zoomed[0].y)
            lineTo(zoomed[1].x, zoomed[1].y)
            lineTo(zoomed[2].x, zoomed[2].y)
            lineTo(zoomed[3].x, zoomed[3].y)
            close()
        }
        drawPath(
            path = zoomedQuad,
            color = CropPalette.Accent.copy(alpha = 0.20f),
            style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round),
        )
        drawPath(
            path = zoomedQuad,
            color = CropPalette.Accent,
            style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round),
        )

        // Crosshair marking the exact corner location.
        val arm = 14.dp.toPx()
        val crossGap = 4.dp.toPx()
        val shadowStroke = 3.5.dp.toPx()
        val lineStroke = 1.5.dp.toPx()
        val shadow = Color.Black.copy(alpha = 0.55f)
        // Shadows first, then crisp white lines.
        drawLine(shadow, Offset(center.x - arm, center.y), Offset(center.x - crossGap, center.y), shadowStroke)
        drawLine(shadow, Offset(center.x + crossGap, center.y), Offset(center.x + arm, center.y), shadowStroke)
        drawLine(shadow, Offset(center.x, center.y - arm), Offset(center.x, center.y - crossGap), shadowStroke)
        drawLine(shadow, Offset(center.x, center.y + crossGap), Offset(center.x, center.y + arm), shadowStroke)
        drawLine(Color.White, Offset(center.x - arm, center.y), Offset(center.x - crossGap, center.y), lineStroke)
        drawLine(Color.White, Offset(center.x + crossGap, center.y), Offset(center.x + arm, center.y), lineStroke)
        drawLine(Color.White, Offset(center.x, center.y - arm), Offset(center.x, center.y - crossGap), lineStroke)
        drawLine(Color.White, Offset(center.x, center.y + crossGap), Offset(center.x, center.y + arm), lineStroke)
    }

    // Loupe rim: dark outer ring for contrast plus a teal outline.
    drawCircle(
        color = Color.Black.copy(alpha = 0.55f),
        radius = radius + 1.5.dp.toPx(),
        center = center,
        style = Stroke(width = 5.dp.toPx()),
    )
    drawCircle(
        color = CropPalette.Accent,
        radius = radius,
        center = center,
        style = Stroke(width = 3.dp.toPx()),
    )
    // Small accent dot at the rim's lower-right hints that this is a magnifier.
    drawCircle(
        color = CropPalette.Accent,
        radius = 4.dp.toPx(),
        center = Offset(
            x = center.x + (radius + 4.dp.toPx()) * 0.7071f,
            y = center.y + (radius + 4.dp.toPx()) * 0.7071f,
        ),
    )
}

// ---------------------------------------------------------------------------
// Geometry helpers
// ---------------------------------------------------------------------------

/**
 * Exact rectangle occupied by an image drawn with `ContentScale.Fit` inside a
 * container of the given size: uniform scale = min(w-ratio, h-ratio), centered.
 */
private fun computeFitRect(
    containerWidth: Float,
    containerHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
): Rect {
    if (containerWidth <= 0f || containerHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
        return Rect.Zero
    }
    val scale = min(containerWidth / imageWidth, containerHeight / imageHeight)
    val displayedWidth = imageWidth * scale
    val displayedHeight = imageHeight * scale
    val left = (containerWidth - displayedWidth) / 2f
    val top = (containerHeight - displayedHeight) / 2f
    return Rect(left, top, left + displayedWidth, top + displayedHeight)
}

/** Normalized `0f..1f` point -> pixel position inside the displayed [rect]. */
private fun PointNorm.toDisplay(rect: Rect): Offset = Offset(
    x = rect.left + x.coerceIn(0f, 1f) * rect.width,
    y = rect.top + y.coerceIn(0f, 1f) * rect.height,
)

/** Pixel position inside the displayed [rect] -> normalized `0f..1f` point (clamped). */
private fun Offset.toNormalized(rect: Rect): PointNorm {
    if (rect.width <= 0f || rect.height <= 0f) return PointNorm(0f, 0f)
    return PointNorm(
        x = ((x - rect.left) / rect.width).coerceIn(0f, 1f),
        y = ((y - rect.top) / rect.height).coerceIn(0f, 1f),
    )
}

/** TL, TR, BR, BL order used for hit-testing and drawing. */
private fun CornerPoints.points(): List<PointNorm> = listOf(topLeft, topRight, bottomRight, bottomLeft)

private fun CornerPoints.withPoint(index: Int, point: PointNorm): CornerPoints = when (index) {
    CORNER_TL -> copy(topLeft = point)
    CORNER_TR -> copy(topRight = point)
    CORNER_BR -> copy(bottomRight = point)
    CORNER_BL -> copy(bottomLeft = point)
    else -> this
}

/** Clamps every coordinate into `0f..1f`, replacing non-finite values with the full-image fallback. */
private fun sanitizeCorners(corners: CornerPoints): CornerPoints {
    fun fix(point: PointNorm, fallback: PointNorm): PointNorm = PointNorm(
        x = if (point.x.isFinite()) point.x.coerceIn(0f, 1f) else fallback.x,
        y = if (point.y.isFinite()) point.y.coerceIn(0f, 1f) else fallback.y,
    )
    return CornerPoints(
        topLeft = fix(corners.topLeft, CornerPoints.FULL.topLeft),
        topRight = fix(corners.topRight, CornerPoints.FULL.topRight),
        bottomRight = fix(corners.bottomRight, CornerPoints.FULL.bottomRight),
        bottomLeft = fix(corners.bottomLeft, CornerPoints.FULL.bottomLeft),
    )
}

/**
 * Mirrors the acceptance rules of [com.omniscan.app.engine.cv.ImageEnhancer]:
 * non-degenerate area, no collinear neighbours and one consistent turn
 * direction (a convex, non-self-intersecting quad). Returns a user-facing
 * message when the quad is not usable, or `null` when it is fine.
 */
private fun validateQuad(corners: CornerPoints): String? {
    val pts = corners.points()
    var twiceArea = 0f
    for (i in 0 until 4) {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        twiceArea += a.x * b.y - b.x * a.y
    }
    if (abs(twiceArea) / 2f < 0.005f) return "切边区域太小，请拖动角点扩大选区"

    var turnSign = 0
    for (i in 0 until 4) {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        val c = pts[(i + 2) % 4]
        val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        if (abs(cross) < 1e-6f) return "角点共线，请调整切边位置"
        val sign = if (cross > 0f) 1 else -1
        if (turnSign == 0) {
            turnSign = sign
        } else if (turnSign != sign) {
            return "角点不可交叉，请重新调整切边"
        }
    }
    return null
}

// ---------------------------------------------------------------------------
// Bitmap decoding
// ---------------------------------------------------------------------------

/**
 * Decodes the file at [path] with `inSampleSize` chosen so the longest side
 * stays near [maxSide], then applies its EXIF orientation so normalized corners
 * always refer to the same upright image the user sees.
 */
private fun decodeSampledBitmap(path: String, maxSide: Int): Bitmap? {
    val file = File(path)
    if (!file.exists() || !file.isFile) return null

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val options = BitmapFactory.Options().apply {
        inSampleSize = cropInSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeFile(path, options) ?: return null

    val orientation = runCatching {
        ExifInterface(path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    return applyCropExifOrientation(decoded, orientation)
}

private fun cropInSampleSize(width: Int, height: Int, maxSide: Int): Int {
    val longest = max(width, height)
    if (longest <= maxSide || maxSide <= 0) return 1
    return ceil(longest.toDouble() / maxSide.toDouble()).toInt().coerceAtLeast(1)
}

private fun applyCropExifOrientation(source: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return source
    }
    return try {
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (rotated !== source) {
            runCatching { source.recycle() }
        }
        rotated
    } catch (_: Throwable) {
        source
    }
}

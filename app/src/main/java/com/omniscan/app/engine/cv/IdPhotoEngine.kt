package com.omniscan.app.engine.cv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 智能证件照引擎：离线人像分割、换底合成与 6 寸相纸排版。
 *
 * 所有位图处理方法都不会回收或修改调用方传入的 [Bitmap]，返回的位图由调用方持有。
 * 位图处理为同步阻塞调用，请在 IO / Default 线程执行；只有 [segmentPerson] 是挂起函数。
 */
object IdPhotoEngine {

    /** 常用证件照规格。像素按 300 DPI 换算，电子照与冲印排版共用同一尺寸。 */
    enum class IdPhotoSpec(
        val displayName: String,
        val sizeDesc: String,
        val widthPx: Int,
        val heightPx: Int,
    ) {
        ONE_INCH("一寸", "25×35mm", 295, 413),
        SMALL_ONE_INCH("小一寸", "22×32mm", 260, 378),
        BIG_ONE_INCH("大一寸", "33×48mm", 390, 567),
        TWO_INCH("二寸", "35×49mm", 413, 579),
        SMALL_TWO_INCH("小二寸(护照)", "35×45mm", 413, 531),
        DRIVER_LICENSE("驾照/社保", "22×32mm", 260, 378),
        EXAM_RESUME("考试/简历", "35×53mm", 413, 626),
    }

    /** 证件照底色；[secondaryArgb] 非空时按从上到下的方向生成柔和渐变。 */
    enum class IdPhotoBgColor(
        val displayName: String,
        val primaryArgb: Int,
        val secondaryArgb: Int? = null,
    ) {
        WHITE("纯白", 0xFFFFFFFF.toInt()),
        BLUE("证件蓝", 0xFF438EDB.toInt()),
        DEEP_BLUE("深海蓝", 0xFF1E5FA8.toInt()),
        GRADIENT_BLUE("渐变蓝", 0xFF2B7CD3.toInt(), 0xFF7CC1F7.toInt()),
        RED("证件红", 0xFFD92929.toInt()),
        LIGHT_GRAY("高级灰", 0xFFE8ECEF.toInt()),
    }

    /**
     * 人像前景概率图。
     *
     * [confidences] 按行优先排列，长度至少为 `width * height`，每个值在 `0f..1f`，
     * 表示对应像素属于人像前景的置信度。
     */
    data class PersonMask(
        val confidences: FloatArray,
        val width: Int,
        val height: Int,
    )

    // ---------------------------------------------------------------------------------------------
    // 1. 离线人像分割
    // ---------------------------------------------------------------------------------------------

    /**
     * 使用 ML Kit 自拍分割（单图模式）在设备端计算 [source] 的人像前景概率图。
     *
     * 每次调用创建独立的 segmenter，并在 `finally` 中安全关闭，避免共享原生资源竞争。
     * 调用方不得在调用期间回收 [source]。
     */
    suspend fun segmentPerson(source: Bitmap): PersonMask = withContext(Dispatchers.Default) {
        require(!source.isRecycled && source.width > 0 && source.height > 0) {
            "待分割的人像图片无效"
        }

        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        val segmenter = Segmentation.getClient(options)
        try {
            val image = InputImage.fromBitmap(source, 0)
            val result = segmenter.process(image).await()
            val maskWidth = result.width
            val maskHeight = result.height
            val expected = maskWidth * maskHeight
            if (maskWidth <= 0 || maskHeight <= 0 || expected <= 0) {
                throw IllegalStateException("人像分割结果尺寸无效")
            }

            val floatBuffer = result.buffer.asFloatBuffer()
            val available = floatBuffer.remaining()
            if (available < expected) {
                throw IllegalStateException("人像分割结果不完整")
            }
            val raw = FloatArray(available)
            floatBuffer.get(raw)
            val confidences = if (available == expected) raw else raw.copyOf(expected)
            PersonMask(confidences = confidences, width = maskWidth, height = maskHeight)
        } finally {
            runCatching { segmenter.close() }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 2. 换底 + 裁剪 + 美颜合成
    // ---------------------------------------------------------------------------------------------

    /**
     * 将原图与 [mask] 对齐采样，合成为指定规格、指定底色的标准证件照。
     *
     * 映射规则：原图按目标比例居中铺满（cover），再围绕画面中心缩放 [scale]。
     * [offsetXNorm]、[offsetYNorm] 以当前可见原图跨度为单位平移人像，正值分别表示
     * 向右、向下移动；为避免露出原图边缘，平移量会被限制在有效范围内。
     *
     * 前景 alpha 使用 `smoothstep(0.35f, 0.75f, confidence)` 软化发丝边缘；
     * [beautifyLevel] 大于 0 时仅对前景像素做轻微增亮与暖调提气色，背景像素不受影响。
     *
     * @throws IllegalArgumentException 源图、mask 无效或参数不是有限数值。
     */
    fun composeIdPhoto(
        source: Bitmap,
        mask: PersonMask,
        spec: IdPhotoSpec,
        bgColor: IdPhotoBgColor,
        scale: Float = 1f,
        offsetXNorm: Float = 0f,
        offsetYNorm: Float = 0f,
        beautifyLevel: Float = 0.25f,
    ): Bitmap {
        require(!source.isRecycled && source.width > 0 && source.height > 0) {
            "原始人像图片无效"
        }
        require(mask.width > 0 && mask.height > 0) { "人像 mask 尺寸无效" }
        val maskWidth = mask.width
        val maskHeight = mask.height
        val requiredMaskValues = maskWidth * maskHeight
        require(requiredMaskValues > 0 && mask.confidences.size >= requiredMaskValues) {
            "人像 mask 数据长度与尺寸不匹配"
        }
        require(scale.isFinite() && offsetXNorm.isFinite() && offsetYNorm.isFinite() && beautifyLevel.isFinite()) {
            "证件照调节参数必须是有限数值"
        }

        val targetWidth = spec.widthPx
        val targetHeight = spec.heightPx
        require(targetWidth > 0 && targetHeight > 0) { "证件照规格尺寸无效" }

        val sw = source.width
        val sh = source.height
        val zoom = scale.coerceIn(0.5f, 3f)
        val panX = offsetXNorm.coerceIn(-1.5f, 1.5f)
        val panY = offsetYNorm.coerceIn(-1.5f, 1.5f)
        val beauty = beautifyLevel.coerceIn(0f, 1f)

        // 1) 先以 cover 方式确定基准映射，再围绕画面中心按 zoom 深入原图采样。
        val coverScale = max(
            targetWidth.toFloat() / sw.toFloat(),
            targetHeight.toFloat() / sh.toFloat(),
        )
        val imageScale = coverScale * zoom
        val inverseScale = 1f / imageScale
        val horizontalSpan = targetWidth.toFloat() / imageScale
        val verticalSpan = targetHeight.toFloat() / imageScale

        val centerX = axisCenter(sw, horizontalSpan, sw / 2f + panX * horizontalSpan)
        val centerY = axisCenter(sh, verticalSpan, sh / 2f + panY * verticalSpan)
        val centerTargetX = targetWidth / 2f
        val centerTargetY = targetHeight / 2f
        val left = centerX - centerTargetX * inverseScale
        val top = centerY - centerTargetY * inverseScale

        // 2) 只读取实际会被采样到的原图子矩形，控制临时内存。
        val rawLeft = left + (0.5f - centerTargetX) * inverseScale
        val rawRight = left + (targetWidth - 0.5f - centerTargetX) * inverseScale
        val rawTop = top + (0.5f - centerTargetY) * inverseScale
        val rawBottom = top + (targetHeight - 0.5f - centerTargetY) * inverseScale
        val readX0 = floor(rawLeft).toInt().coerceIn(0, sw - 1)
        val readX1 = (floor(rawRight).toInt() + 1).coerceIn(readX0, sw - 1)
        val readY0 = floor(rawTop).toInt().coerceIn(0, sh - 1)
        val readY1 = (floor(rawBottom).toInt() + 1).coerceIn(readY0, sh - 1)
        val readWidth = readX1 - readX0 + 1
        val readHeight = readY1 - readY0 + 1
        val sourceWindow = IntArray(readWidth * readHeight)
        source.getPixels(sourceWindow, 0, readWidth, readX0, readY0, readWidth, readHeight)

        // 3) 背景：纯色或从上到下的渐变。
        val backgroundPixels = IntArray(targetWidth * targetHeight)
        val backgroundBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        try {
            val backgroundCanvas = Canvas(backgroundBitmap)
            if (bgColor.secondaryArgb == null) {
                backgroundCanvas.drawColor(bgColor.primaryArgb)
            } else {
                val gradient = LinearGradient(
                    0f,
                    0f,
                    0f,
                    targetHeight.toFloat(),
                    bgColor.primaryArgb,
                    bgColor.secondaryArgb,
                    Shader.TileMode.CLAMP,
                )
                backgroundCanvas.drawRect(
                    0f,
                    0f,
                    targetWidth.toFloat(),
                    targetHeight.toFloat(),
                    Paint().apply {
                        isAntiAlias = true
                        isDither = true
                        this.shader = gradient
                    },
                )
            }
            backgroundBitmap.getPixels(
                backgroundPixels,
                0,
                targetWidth,
                0,
                0,
                targetWidth,
                targetHeight,
            )
        } finally {
            if (!backgroundBitmap.isRecycled) backgroundBitmap.recycle()
        }

        // 4) 美颜只作用在前景颜色上：轻度提亮 + 极温和暖调，不改动背景。
        val lift = beauty * 14f
        val warmth = beauty * 1.8f
        val addRed = lift + warmth
        val addGreen = lift + 0.25f * warmth
        val addBlue = lift - warmth

        val maskScaleX = maskWidth.toFloat() / sw.toFloat()
        val maskScaleY = maskHeight.toFloat() / sh.toFloat()
        val maskMaxX = (maskWidth - 1).toFloat()
        val maskMaxY = (maskHeight - 1).toFloat()
        val outputPixels = IntArray(targetWidth * targetHeight)

        var outputIndex = 0
        for (ty in 0 until targetHeight) {
            val rawSy = top + (ty + 0.5f - centerTargetY) * inverseScale
            val sy = rawSy.coerceIn(0f, (sh - 1).toFloat())
            val localSy = (sy - readY0).coerceIn(0f, (readHeight - 1).toFloat())

            val maskPosY = ((sy + 0.5f) * maskScaleY - 0.5f).coerceIn(0f, maskMaxY)
            val maskY0 = floor(maskPosY).toInt().coerceAtMost(maskHeight - 1)
            val maskY1 = min(maskY0 + 1, maskHeight - 1)
            val maskFy = (maskPosY - maskY0).coerceIn(0f, 1f)

            for (tx in 0 until targetWidth) {
                val rawSx = left + (tx + 0.5f - centerTargetX) * inverseScale
                val sx = rawSx.coerceIn(0f, (sw - 1).toFloat())
                val localSx = (sx - readX0).coerceIn(0f, (readWidth - 1).toFloat())

                val maskPosX = ((sx + 0.5f) * maskScaleX - 0.5f).coerceIn(0f, maskMaxX)
                val maskX0 = floor(maskPosX).toInt().coerceAtMost(maskWidth - 1)
                val maskX1 = min(maskX0 + 1, maskWidth - 1)
                val maskFx = (maskPosX - maskX0).coerceIn(0f, 1f)

                val topRow = maskY0 * maskWidth
                val bottomRow = maskY1 * maskWidth
                val confidenceTop = lerp(
                    mask.confidences[topRow + maskX0],
                    mask.confidences[topRow + maskX1],
                    maskFx,
                )
                val confidenceBottom = lerp(
                    mask.confidences[bottomRow + maskX0],
                    mask.confidences[bottomRow + maskX1],
                    maskFx,
                )
                val confidence = lerp(confidenceTop, confidenceBottom, maskFy)
                val alpha = smoothAlpha(confidence)

                val background = backgroundPixels[outputIndex]
                if (alpha <= 0.001f) {
                    outputPixels[outputIndex] = background or ALPHA_MASK
                    outputIndex++
                    continue
                }

                val sourcePixel = sampleBilinear(sourceWindow, readWidth, readHeight, localSx, localSy)
                val sourceAlpha = ((sourcePixel ushr 24) and 0xFF) / 255f
                val sourceRed = (sourcePixel ushr 16) and 0xFF
                val sourceGreen = (sourcePixel ushr 8) and 0xFF
                val sourceBlue = sourcePixel and 0xFF
                val beautifiedRed = (sourceRed + addRed).coerceIn(0f, 255f)
                val beautifiedGreen = (sourceGreen + addGreen).coerceIn(0f, 255f)
                val beautifiedBlue = (sourceBlue + addBlue).coerceIn(0f, 255f)

                val effectiveAlpha = alpha * sourceAlpha
                val inverseAlpha = 1f - effectiveAlpha
                val outRed = beautifiedRed * effectiveAlpha + Color.red(background) * inverseAlpha
                val outGreen = beautifiedGreen * effectiveAlpha + Color.green(background) * inverseAlpha
                val outBlue = beautifiedBlue * effectiveAlpha + Color.blue(background) * inverseAlpha
                outputPixels[outputIndex] = ALPHA_MASK or
                    (outRed.roundToInt().coerceIn(0, 255) shl 16) or
                    (outGreen.roundToInt().coerceIn(0, 255) shl 8) or
                    outBlue.roundToInt().coerceIn(0, 255)
                outputIndex++
            }
        }

        return Bitmap.createBitmap(
            outputPixels,
            targetWidth,
            targetHeight,
            Bitmap.Config.ARGB_8888,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 3. 6 寸冲印排版
    // ---------------------------------------------------------------------------------------------

    /**
     * 把单张证件照按 300 DPI 原尺寸排入 1800×1200 px 的 6 寸白底相纸。
     *
     * 一寸、小一寸、驾照规格排 4×2 共 8 张；二寸、大一寸、小二寸、考试规格排 4×1 共 4 张。
     * 每张照片保持规格像素尺寸不缩放，居中留白，并在四周绘制淡灰色裁剪参考框与极简规格角标。
     */
    fun composePrintSheet6Inch(singlePhoto: Bitmap, spec: IdPhotoSpec): Bitmap {
        require(!singlePhoto.isRecycled && singlePhoto.width > 0 && singlePhoto.height > 0) {
            "待排版的证件照无效"
        }

        val layout = layoutFor(spec)
        val sheet = Bitmap.createBitmap(SHEET_WIDTH_PX, SHEET_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.WHITE)

        val startX = (SHEET_WIDTH_PX - layout.gridWidth) / 2f
        val startY = SHEET_TOP_PX + (SHEET_CONTENT_HEIGHT_PX - layout.gridHeight) / 2f

        val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = CUT_GUIDE_COLOR
        }
        val stepX = spec.widthPx + SHEET_GAP_PX
        val stepY = spec.heightPx + SHEET_GAP_PX

        for (index in 0 until layout.photoCount) {
            val column = index % layout.columns
            val row = index / layout.columns
            val left = startX + column * stepX
            val top = startY + row * stepY
            val destination = RectF(
                left,
                top,
                left + spec.widthPx,
                top + spec.heightPx,
            )
            canvas.drawBitmap(singlePhoto, null, destination, photoPaint)

            // 裁剪参考框略向内收，避免与相纸边缘或相邻照片的边线重叠。
            val guide = RectF(
                destination.left + 0.75f,
                destination.top + 0.75f,
                destination.right - 0.75f,
                destination.bottom - 0.75f,
            )
            canvas.drawRect(guide, guidePaint)
        }

        drawSheetLabels(canvas, spec, layout.photoCount)
        return sheet
    }

    /** 返回指定规格在 6 寸相纸上的自动排版张数，供界面提示与排版逻辑保持同源。 */
    fun printSheetPhotoCount(spec: IdPhotoSpec): Int = layoutFor(spec).photoCount

    // ---------------------------------------------------------------------------------------------
    // 内部实现
    // ---------------------------------------------------------------------------------------------

    private const val ALPHA_MASK = 0xFF000000.toInt()
    private const val FOREGROUND_LOW = 0.35f
    private const val FOREGROUND_HIGH = 0.75f

    private const val SHEET_WIDTH_PX = 1800
    private const val SHEET_HEIGHT_PX = 1200
    private const val SHEET_DPI = 300
    private const val SHEET_MARGIN_X_PX = 32f
    private const val SHEET_TOP_PX = 64f
    private const val SHEET_CONTENT_HEIGHT_PX = 1082f
    private const val SHEET_GAP_PX = 24f
    private const val SHEET_SMALL_MAX_COPIES = 8
    private const val SHEET_LARGE_MAX_COPIES = 4
    private const val SHEET_CONTENT_WIDTH_PX = SHEET_WIDTH_PX - SHEET_MARGIN_X_PX * 2f
    private const val CUT_GUIDE_COLOR = 0xFF9AA7A2.toInt()
    private const val LABEL_DIVIDER_COLOR = 0xFFE1E8E6.toInt()

    private data class SheetLayout(
        val columns: Int,
        val rows: Int,
        val gridWidth: Float,
        val gridHeight: Float,
        val photoCount: Int,
    )

    /**
     * 在一寸类规格（高度不超过 445 px）上最多排 8 张，其余规格最多排 4 张。
     * 优先选择能整除目标张数且不溢出的网格，从而保持 4×2 或 4×1 的整齐裁剪间距。
     */
    private fun layoutFor(spec: IdPhotoSpec): SheetLayout {
        val maxCopies = if (spec.heightPx <= 445) SHEET_SMALL_MAX_COPIES else SHEET_LARGE_MAX_COPIES
        for (columns in maxCopies downTo 1) {
            if (maxCopies % columns != 0) continue
            val rows = maxCopies / columns
            val gridWidth = columns * spec.widthPx + (columns - 1) * SHEET_GAP_PX
            val gridHeight = rows * spec.heightPx + (rows - 1) * SHEET_GAP_PX
            if (gridWidth <= SHEET_CONTENT_WIDTH_PX && gridHeight <= SHEET_CONTENT_HEIGHT_PX) {
                return SheetLayout(
                    columns = columns,
                    rows = rows,
                    gridWidth = gridWidth,
                    gridHeight = gridHeight,
                    photoCount = columns * rows,
                )
            }
        }

        // 未来若加入超大规格，退化为可容纳的最多张数，仍保持原尺寸而不是强行缩放。
        var fallback: SheetLayout? = null
        val maxRowsThatFit = (((SHEET_CONTENT_HEIGHT_PX + SHEET_GAP_PX) /
            (spec.heightPx + SHEET_GAP_PX)).toInt()).coerceAtLeast(1)
        for (columns in 1..maxCopies) {
            val rows = min(maxRowsThatFit, maxCopies / columns)
            if (rows <= 0) continue
            val gridWidth = columns * spec.widthPx + (columns - 1) * SHEET_GAP_PX
            val gridHeight = rows * spec.heightPx + (rows - 1) * SHEET_GAP_PX
            if (gridWidth > SHEET_CONTENT_WIDTH_PX || gridHeight > SHEET_CONTENT_HEIGHT_PX) continue
            val candidate = SheetLayout(
                columns = columns,
                rows = rows,
                gridWidth = gridWidth,
                gridHeight = gridHeight,
                photoCount = columns * rows,
            )
            val current = fallback
            if (current == null ||
                candidate.photoCount > current.photoCount ||
                (candidate.photoCount == current.photoCount && candidate.gridWidth > current.gridWidth)
            ) {
                fallback = candidate
            }
        }
        return fallback ?: SheetLayout(
            columns = 1,
            rows = 1,
            gridWidth = spec.widthPx.toFloat(),
            gridHeight = spec.heightPx.toFloat(),
            photoCount = 1,
        )
    }

    private fun drawSheetLabels(canvas: Canvas, spec: IdPhotoSpec, photoCount: Int) {
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1A2825.toInt()
            textSize = 25f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF687772.toInt()
            textSize = 21f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.LEFT
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LABEL_DIVIDER_COLOR
            strokeWidth = 1.5f
        }

        val left = SHEET_MARGIN_X_PX
        val right = SHEET_WIDTH_PX - SHEET_MARGIN_X_PX
        val bottomBaseline = SHEET_HEIGHT_PX - 27f

        canvas.drawText(
            "${spec.displayName}  ·  ${spec.sizeDesc}  ·  ${spec.widthPx}×${spec.heightPx} px",
            left,
            43f,
            titlePaint,
        )
        canvas.drawLine(left, 55f, right, 55f, dividerPaint)

        canvas.drawText(
            "$SHEET_DPI DPI  ·  6 寸相纸 $SHEET_WIDTH_PX×$SHEET_HEIGHT_PX px  ·  共 $photoCount 张",
            left,
            bottomBaseline,
            metaPaint,
        )
        metaPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("沿淡灰线裁剪", right, bottomBaseline, metaPaint)
    }

    /** 围绕目标画面中心平移时，保持采样窗口完整落在原图范围内；放大后允许用户平移取景。 */
    private fun axisCenter(size: Int, span: Float, desired: Float): Float {
        val half = span / 2f
        val safeLimit = size.toFloat() - half
        return if (half * 2f >= size) {
            size / 2f
        } else {
            desired.coerceIn(half, safeLimit)
        }
    }

    private fun smoothAlpha(confidence: Float): Float {
        val t = ((confidence - FOREGROUND_LOW) / (FOREGROUND_HIGH - FOREGROUND_LOW)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun sampleBilinear(
        pixels: IntArray,
        width: Int,
        height: Int,
        x: Float,
        y: Float,
    ): Int {
        val x0 = floor(x).toInt().coerceIn(0, width - 1)
        val y0 = floor(y).toInt().coerceIn(0, height - 1)
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val fx = (x - x0).coerceIn(0f, 1f)
        val fy = (y - y0).coerceIn(0f, 1f)

        val topLeft = pixels[y0 * width + x0]
        val topRight = pixels[y0 * width + x1]
        val bottomLeft = pixels[y1 * width + x0]
        val bottomRight = pixels[y1 * width + x1]

        val alpha = lerp(
            lerp(channel(topLeft, 24), channel(topRight, 24), fx),
            lerp(channel(bottomLeft, 24), channel(bottomRight, 24), fx),
            fy,
        )
        val red = lerp(
            lerp(channel(topLeft, 16), channel(topRight, 16), fx),
            lerp(channel(bottomLeft, 16), channel(bottomRight, 16), fx),
            fy,
        )
        val green = lerp(
            lerp(channel(topLeft, 8), channel(topRight, 8), fx),
            lerp(channel(bottomLeft, 8), channel(bottomRight, 8), fx),
            fy,
        )
        val blue = lerp(
            lerp(channel(topLeft, 0), channel(topRight, 0), fx),
            lerp(channel(bottomLeft, 0), channel(bottomRight, 0), fx),
            fy,
        )

        return (alpha.roundToInt().coerceIn(0, 255) shl 24) or
            (red.roundToInt().coerceIn(0, 255) shl 16) or
            (green.roundToInt().coerceIn(0, 255) shl 8) or
            blue.roundToInt().coerceIn(0, 255)
    }

    private fun channel(pixel: Int, shift: Int): Float = ((pixel ushr shift) and 0xFF).toFloat()

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction
}

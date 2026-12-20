package com.omniscan.app.engine.cv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.omniscan.app.data.model.AnnotationStroke
import com.omniscan.app.data.model.AnnotationTool
import com.omniscan.app.data.model.SignaturePlacement
import com.omniscan.app.data.model.WatermarkConfig
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Canvas / Paint / Bitmap page composition utilities: ID-card A4 sheets,
 * watermarks, signature stamps, privacy annotations and long-image stitching.
 *
 * Everything here is pure Android graphics (no OpenCV) and synchronous; call
 * from a background thread for large pages. Input bitmaps are never recycled
 * or mutated by these functions — every function returns a new mutable
 * ARGB_8888 bitmap owned by the caller. Invalid or recycled inputs degrade to
 * a blank 1x1 white bitmap instead of throwing.
 */
object PageComposer {

    /** A4 sheet width at the reference print resolution (1240 x 1754 px, ~150 dpi). */
    const val A4_WIDTH = 1240

    /** A4 sheet height at the reference print resolution. */
    const val A4_HEIGHT = 1754

    /** A4 width in PostScript points (72 dpi); reference used to scale watermark text. */
    private const val REF_PAGE_WIDTH_PT = 595f

    // =====================================================================
    // 1. ID card front + back on a single A4 sheet
    // =====================================================================

    /**
     * Places the front and back of an ID card one above the other, proportionally
     * scaled and horizontally centered on a white [A4_WIDTH] x [A4_HEIGHT] sheet.
     * Each card gets a subtle rounded-corner drop shadow, and [watermark] is
     * overlaid when enabled. If one side is recycled/empty only the other is
     * placed; if both are unusable a blank A4 sheet is returned.
     */
    fun composeIdCardA4(
        front: Bitmap,
        back: Bitmap,
        watermark: WatermarkConfig? = null,
    ): Bitmap {
        val pageW = A4_WIDTH
        val pageH = A4_HEIGHT
        val base = try {
            Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return blankBitmap()
        }
        val canvas = Canvas(base)
        canvas.drawColor(Color.WHITE)

        val marginX = 96f
        val maxCardHeight = 520f
        val gap = 72f
        val cornerRadius = 20f
        val contentWidth = pageW - marginX * 2f

        // Collect usable sides and compute their proportional placement size.
        val cards = ArrayList<Pair<Bitmap, FloatArray>>()
        for (bitmap in listOf(front, back)) {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) continue
            val scale = min(contentWidth / bitmap.width, maxCardHeight / bitmap.height)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            if (w.isFinite() && h.isFinite() && w >= 1f && h >= 1f) {
                cards.add(bitmap to floatArrayOf(w, h))
            }
        }

        var totalHeight: Float = (gap * max(0, cards.size - 1)).toFloat()
        for (card in cards) totalHeight += card.second[1]
        var top = (pageH - totalHeight) / 2f

        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = 0x22000000
        }
        val clipPath = Path()

        for ((bitmap, size) in cards) {
            val cardW = size[0]
            val cardH = size[1]
            val left = (pageW - cardW) / 2f
            val rect = RectF(left, top, left + cardW, top + cardH)

            // Soft layered shadow under the rounded card.
            for (layer in 3 downTo 1) {
                val grow = layer * 3f
                shadowPaint.color = Color.argb(12, 0, 0, 0)
                canvas.drawRoundRect(
                    RectF(rect.left - grow, rect.top - grow + 4f, rect.right + grow, rect.bottom + grow + 4f),
                    cornerRadius + grow,
                    cornerRadius + grow,
                    shadowPaint,
                )
            }

            // White card backing, then the photo clipped to rounded corners.
            val backingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, backingPaint)
            val save = canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bitmap, null, rect, bitmapPaint)
            canvas.restoreToCount(save)

            // Hairline border for a crisp outline.
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderPaint)

            top += cardH + gap
        }

        if (watermark != null && watermark.enabled) {
            val marked = applyWatermark(base, watermark)
            try {
                base.recycle()
            } catch (_: Throwable) {
            }
            return marked
        }
        return base
    }

    // =====================================================================
    // 2. Text watermark
    // =====================================================================

    /**
     * Draws a semi-transparent text watermark over a copy of [source].
     *
     * - `tile = true`: tiled rows covering the whole page, rotated around its center.
     * - `tile = false`: one centered line, rotated around its center.
     *
     * Text size is `textSizeSp` scaled from the 72 dpi reference page width to
     * the actual image width. [WatermarkConfig.angleDeg] rotates the watermark
     * such that negative values slope upward to the right (the default -30°).
     */
    fun applyWatermark(source: Bitmap, config: WatermarkConfig): Bitmap {
        val out = copyToMutable(source) ?: return blankBitmap()
        if (!config.enabled) return out
        val text = config.text
        if (text.isBlank()) return out

        val alpha = if (config.alpha.isFinite()) config.alpha.coerceIn(0f, 1f) else 0.25f
        if (alpha <= 0f) return out

        val width = out.width.toFloat()
        val height = out.height.toFloat()
        val textSizeSp = if (config.textSizeSp.isFinite()) config.textSizeSp else 18f
        val angle = if (config.angleDeg.isFinite()) config.angleDeg else -30f
        val textPx = (textSizeSp * (width / REF_PAGE_WIDTH_PT)).coerceIn(6f, 400f)
        val alphaInt = (alpha * 255f).roundToInt().coerceIn(0, 255)
        if (alphaInt == 0) return out

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            // The configured alpha replaces any alpha in colorArgb.
            color = (config.colorArgb and 0x00FFFFFF) or (alphaInt shl 24)
            textSize = textPx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val canvas = Canvas(out)
        val cx = width / 2f
        val cy = height / 2f
        val metrics = paint.fontMetrics
        // Offset from a row's vertical midpoint to the text baseline.
        val baselineOffset = -(metrics.ascent + metrics.descent) / 2f

        canvas.save()
        canvas.rotate(angle, cx, cy)
        if (!config.tile) {
            canvas.drawText(text, cx, cy + baselineOffset, paint)
        } else {
            val textWidth = paint.measureText(text)
            if (textWidth <= 0f) {
                canvas.restore()
                return out
            }
            val stepX = max(textWidth + textPx * 2.5f, textPx * 4f)
            val stepY = max(textPx * 4.5f, 24f)
            // Rotated rectangle diagonal: guarantees full coverage in the rotated frame.
            val diagonal = hypot(width.toDouble(), height.toDouble()).toFloat()
            val half = diagonal / 2f
            var row = 0
            var y = cy - half - stepY
            while (y <= cy + half + stepY) {
                // Brick-like stagger so adjacent rows do not line up vertically.
                val rowShift = if (row % 2 == 0) 0f else stepX / 2f
                var x = cx - half - stepX + rowShift
                while (x <= cx + half + stepX) {
                    canvas.drawText(text, x, y + baselineOffset, paint)
                    x += stepX
                }
                y += stepY
                row++
            }
        }
        canvas.restore()
        return out
    }

    // =====================================================================
    // 3. Signature stamp
    // =====================================================================

    /**
     * Composites a transparent signature PNG onto a copy of [source].
     *
     * [SignaturePlacement.centerXNorm] / [centerYNorm] locate the stamp center
     * and [SignaturePlacement.widthNorm] gives its width as a fraction of page
     * width; height follows the signature bitmap's aspect ratio. The stamp is
     * rotated by [SignaturePlacement.rotationDeg] (clockwise) about its center.
     * A recycled/empty signature returns an unchanged copy.
     */
    fun applySignature(source: Bitmap, signatureBitmap: Bitmap, placement: SignaturePlacement): Bitmap {
        val out = copyToMutable(source) ?: return blankBitmap()
        if (signatureBitmap.isRecycled || signatureBitmap.width <= 0 || signatureBitmap.height <= 0) return out

        val pageW = out.width.toFloat()
        val pageH = out.height.toFloat()
        val widthNorm = if (placement.widthNorm.isFinite()) placement.widthNorm else 0.25f
        if (widthNorm <= 0f) return out
        val centerXNorm = if (placement.centerXNorm.isFinite()) placement.centerXNorm else 0.75f
        val centerYNorm = if (placement.centerYNorm.isFinite()) placement.centerYNorm else 0.85f
        val rotation = if (placement.rotationDeg.isFinite()) placement.rotationDeg else 0f

        val sigWidth = widthNorm.coerceAtMost(4f) * pageW
        val sigHeight = sigWidth * signatureBitmap.height / signatureBitmap.width.toFloat()
        if (sigWidth < 1f || sigHeight < 1f || !sigHeight.isFinite()) return out

        val centerX = centerXNorm.coerceIn(-1f, 2f) * pageW
        val centerY = centerYNorm.coerceIn(-1f, 2f) * pageH

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dst = RectF(
            centerX - sigWidth / 2f,
            centerY - sigHeight / 2f,
            centerX + sigWidth / 2f,
            centerY + sigHeight / 2f,
        )
        val canvas = Canvas(out)
        val save = canvas.save()
        canvas.rotate(rotation, centerX, centerY)
        canvas.drawBitmap(signatureBitmap, null, dst, paint)
        canvas.restoreToCount(save)
        return out
    }

    // =====================================================================
    // 4. Freehand annotations
    // =====================================================================

    /**
     * Renders [strokes] over a copy of [source].
     *
     * - [AnnotationTool.HIGHLIGHT]: semi-transparent marker stroke with round joins.
     * - [AnnotationTool.PEN]: solid freehand ink stroke.
     * - [AnnotationTool.MOSAIC]: true pixelation along the path — each sampled
     *   area of the page is downscaled to block resolution and redrawn with
     *   nearest-neighbor upscaling, irreversibly destroying the original pixels
     *   in that region of the returned bitmap.
     * - [AnnotationTool.NONE] (or empty points) is ignored.
     *
     * Stroke coordinates and widths are normalized to the page size.
     */
    fun applyAnnotations(source: Bitmap, strokes: List<AnnotationStroke>): Bitmap {
        val out = copyToMutable(source) ?: return blankBitmap()
        if (strokes.isEmpty()) return out

        val canvas = Canvas(out)
        val pageW = out.width.toFloat()
        val pageH = out.height.toFloat()

        for (stroke in strokes) {
            if (stroke.tool == AnnotationTool.NONE) continue
            if (stroke.points.isEmpty()) continue

            // Normalized -> pixel samples; drop non-finite points.
            val pixelPoints = ArrayList<FloatArray>(stroke.points.size)
            for (p in stroke.points) {
                if (p.x.isFinite() && p.y.isFinite()) {
                    pixelPoints.add(floatArrayOf(p.x * pageW, p.y * pageH))
                }
            }
            if (pixelPoints.isEmpty()) continue

            val widthNorm = if (stroke.strokeWidthNorm.isFinite()) {
                stroke.strokeWidthNorm.coerceIn(0.001f, 0.6f)
            } else {
                0.02f
            }
            val strokeWidth = max(1f, widthNorm * pageW)

            when (stroke.tool) {
                AnnotationTool.HIGHLIGHT -> {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = withAlpha(stroke.colorArgb, 0.42f)
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.SQUARE
                        strokeJoin = Paint.Join.ROUND
                        this.strokeWidth = strokeWidth
                    }
                    drawPolyline(canvas, pixelPoints, paint)
                }
                AnnotationTool.PEN -> {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        // Fully transparent input is treated as opaque so a pen stroke is never invisible.
                        color = if (Color.alpha(stroke.colorArgb) == 0) {
                            stroke.colorArgb or 0xFF000000.toInt()
                        } else {
                            stroke.colorArgb
                        }
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.ROUND
                        strokeJoin = Paint.Join.ROUND
                        this.strokeWidth = strokeWidth
                    }
                    drawPolyline(canvas, pixelPoints, paint)
                }
                AnnotationTool.MOSAIC -> applyMosaicStroke(out, pixelPoints, strokeWidth)
                AnnotationTool.NONE -> Unit
            }
        }
        return out
    }

    // =====================================================================
    // 5. Long-image stitching
    // =====================================================================

    /**
     * Stacks all usable [bitmaps] vertically into one tall HD image.
     *
     * Every page is scaled to width [maxWidth] (aspect ratio preserved) and
     * separated by [spacingPx] of white. Returns a blank 1x1 bitmap when no
     * usable page remains.
     */
    fun stitchLongImage(bitmaps: List<Bitmap>, maxWidth: Int = 1440, spacingPx: Int = 16): Bitmap {
        val pages = bitmaps.filter { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (pages.isEmpty()) return blankBitmap()

        val outWidth = maxWidth.coerceAtLeast(1)
        val gap = spacingPx.coerceAtLeast(0)

        val heights = LongArray(pages.size)
        var totalHeight = 0L
        for (i in pages.indices) {
            val page = pages[i]
            val pageHeight = max(1L, (page.height.toDouble() * outWidth / page.width).roundToLong())
            heights[i] = pageHeight
            totalHeight += pageHeight
            if (i > 0) totalHeight += gap
        }
        if (totalHeight <= 0L || totalHeight > Int.MAX_VALUE - 8) return blankBitmap()

        val outHeight = totalHeight.toInt()
        val out = try {
            Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return blankBitmap()
        }
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        var top = 0L
        for (i in pages.indices) {
            val page = pages[i]
            val pageHeight = heights[i]
            val dst = RectF(0f, top.toFloat(), outWidth.toFloat(), (top + pageHeight).toFloat())
            canvas.drawBitmap(page, null, dst, paint)
            top += pageHeight + gap
        }
        return out
    }

    // =====================================================================
    // Internal drawing helpers
    // =====================================================================

    /** Draws a polyline; a single point is rendered as a dot via drawPoint using the paint's cap. */
    private fun drawPolyline(canvas: Canvas, points: List<FloatArray>, paint: Paint) {
        if (points.size == 1) {
            canvas.drawPoint(points[0][0], points[0][1], paint)
            return
        }
        val path = Path()
        path.moveTo(points[0][0], points[0][1])
        for (i in 1 until points.size) {
            path.lineTo(points[i][0], points[i][1])
        }
        canvas.drawPath(path, paint)
    }

    /**
     * Replaces pixels along the stroke path with mosaic blocks.
     *
     * The path is resampled at a fine step; for each sample a square region of
     * radius `half` is read from [page], reduced to a grid of `block`-sized
     * cells (area-averaged by the bilinear downscale), and drawn back scaled up
     * with bitmap filtering disabled, producing crisp square blocks.
     */
    private fun applyMosaicStroke(page: Bitmap, points: List<FloatArray>, strokeWidth: Float) {
        val pageW = page.width
        val pageH = page.height
        if (pageW < 2 || pageH < 2) return

        val block = max(4, (strokeWidth * 0.5f).roundToInt()).coerceAtMost(96)
        val half = max(block * 1.5f, strokeWidth * 0.75f)
        val step = max(block * 0.6f, 1f)

        // Resample the polyline so gaps between touch samples are still covered.
        val samples = ArrayList<FloatArray>()
        if (points.size == 1) {
            samples.add(points[0])
        } else {
            for (i in 0 until points.size - 1) {
                val x0 = points[i][0]
                val y0 = points[i][1]
                val x1 = points[i + 1][0]
                val y1 = points[i + 1][1]
                val distance = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
                val segments = max(1, (distance / step).toInt())
                for (k in 0 until segments) {
                    val t = k.toFloat() / segments
                    samples.add(floatArrayOf(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t))
                }
            }
            samples.add(points[points.size - 1])
        }

        val pixelPaint = Paint().apply {
            isAntiAlias = false
            isFilterBitmap = false // nearest-neighbor upscale -> hard mosaic blocks
            isDither = false
        }
        val canvas = Canvas(page)

        for (sample in samples) {
            val left = (sample[0] - half).roundToInt().coerceIn(0, pageW - 1)
            val top = (sample[1] - half).roundToInt().coerceIn(0, pageH - 1)
            val right = (sample[0] + half).roundToInt().coerceIn(left + 1, pageW)
            val bottom = (sample[1] + half).roundToInt().coerceIn(top + 1, pageH)
            val regionW = right - left
            val regionH = bottom - top
            if (regionW < 2 || regionH < 2) continue

            val cols = max(1, regionW / block)
            val rows = max(1, regionH / block)
            // Region is already no larger than one block per pixel: nothing to mosaic.
            if (cols >= regionW && rows >= regionH) continue

            val region = try {
                // Copies the region's pixels out of `page` before it is overwritten.
                Bitmap.createBitmap(page, left, top, regionW, regionH)
            } catch (_: Throwable) {
                continue
            }
            val small = try {
                Bitmap.createScaledBitmap(region, cols, rows, true)
            } catch (_: Throwable) {
                region.recycle()
                continue
            }
            canvas.drawBitmap(
                small,
                null,
                RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()),
                pixelPaint,
            )
            if (small !== region) {
                try {
                    small.recycle()
                } catch (_: Throwable) {
                }
            }
            try {
                region.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    /** Returns [colorArgb] with its alpha multiplied by [factor] (clamped to 16..200). */
    private fun withAlpha(colorArgb: Int, factor: Float): Int {
        val baseAlpha = Color.alpha(colorArgb).let { if (it == 0) 255 else it }
        val alpha = (baseAlpha * factor).roundToInt().coerceIn(16, 200)
        return Color.argb(alpha, Color.red(colorArgb), Color.green(colorArgb), Color.blue(colorArgb))
    }

    /**
     * Creates a new mutable ARGB_8888 bitmap containing [source] drawn on a
     * white background. Returns null when [source] is unusable.
     */
    private fun copyToMutable(source: Bitmap): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        return try {
            val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            out
        } catch (_: Throwable) {
            null
        }
    }

    private fun blankBitmap(): Bitmap =
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
}

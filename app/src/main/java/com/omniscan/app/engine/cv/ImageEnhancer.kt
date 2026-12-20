package com.omniscan.app.engine.cv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.PointNorm
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Perspective correction and document enhancement ("scan filters").
 *
 * Every OpenCV-backed entry point is allocation-safe: native buffers are
 * tracked in a [MatBag] and released in `finally`, and any failure (missing
 * native library, odd bitmap config, OpenCV exception) falls back to a pure
 * Android Canvas / [ColorMatrix] implementation so the editor never crashes.
 *
 * Bitmaps passed in are never recycled or mutated; callers own every returned
 * bitmap. All methods are synchronous and should be called off the main thread.
 */
object ImageEnhancer {

    /** Minimum accepted document quad area as a fraction of the source image. */
    private const val MIN_QUAD_AREA = 0.005

    /** A quad whose corners are all within this normalized distance of FULL is a no-op crop. */
    private const val FULL_TOLERANCE = 0.015

    /** Maximum warped output side; larger results are proportionally downscaled to avoid OOM. */
    private const val MAX_OUTPUT_SIDE = 8192

    /** Minimum useful warped output side; smaller quads fall back to a plain copy. */
    private const val MIN_OUTPUT_SIDE = 8

    // =====================================================================
    // 1. Perspective correction
    // =====================================================================

    /**
     * Flattens the document quadrilateral described by [corners] into an
     * upright rectangle using a cubic-interpolated perspective warp.
     *
     * Output size takes the larger of the two horizontal edges as width and
     * the larger of the two vertical edges as height. When [corners] is
     * invalid, degenerate, nearly [CornerPoints.FULL], or OpenCV is not
     * available, a plain copy of [source] is returned instead.
     */
    fun warpPerspective(source: Bitmap, corners: CornerPoints): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return blankBitmap()
        if (!DocumentDetector.isOpenCvReady()) return safeCopy(source)
        if (!isUsableQuad(corners) || isNearlyFull(corners)) return safeCopy(source)

        var argb: Bitmap? = null
        val bag = MatBag()
        try {
            val argbBitmap = toArgb8888(source)
            argb = argbBitmap
            val srcMat = bag.keep(Mat())
            Utils.bitmapToMat(argbBitmap, srcMat)

            val w = srcMat.cols().toDouble()
            val h = srcMat.rows().toDouble()
            val tl = toPixel(corners.topLeft, w, h)
            val tr = toPixel(corners.topRight, w, h)
            val br = toPixel(corners.bottomRight, w, h)
            val bl = toPixel(corners.bottomLeft, w, h)

            val widthTop = distance(tl, tr)
            val widthBottom = distance(bl, br)
            val heightLeft = distance(tl, bl)
            val heightRight = distance(tr, br)
            val rawW = max(widthTop, widthBottom).roundToInt()
            val rawH = max(heightLeft, heightRight).roundToInt()
            if (rawW < MIN_OUTPUT_SIDE || rawH < MIN_OUTPUT_SIDE) return safeCopy(source)

            // Guard against pathologically huge destinations.
            val longest = max(rawW, rawH)
            val factor = if (longest > MAX_OUTPUT_SIDE) MAX_OUTPUT_SIDE.toDouble() / longest else 1.0
            val outW = max(MIN_OUTPUT_SIDE, (rawW * factor).roundToInt())
            val outH = max(MIN_OUTPUT_SIDE, (rawH * factor).roundToInt())

            val srcPts = bag.keep(MatOfPoint2f(tl, tr, br, bl))
            val dstPts = bag.keep(
                MatOfPoint2f(
                    Point(0.0, 0.0),
                    Point(outW.toDouble(), 0.0),
                    Point(outW.toDouble(), outH.toDouble()),
                    Point(0.0, outH.toDouble()),
                ),
            )
            val transform = bag.keep(Imgproc.getPerspectiveTransform(srcPts, dstPts))
            val warped = bag.keep(Mat())
            Imgproc.warpPerspective(
                srcMat,
                warped,
                transform,
                Size(outW.toDouble(), outH.toDouble()),
                Imgproc.INTER_CUBIC,
                Core.BORDER_CONSTANT,
                Scalar(255.0, 255.0, 255.0, 255.0),
            )

            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            try {
                Utils.matToBitmap(warped, out)
            } catch (t: Throwable) {
                out.recycle()
                throw t
            }
            return out
        } catch (_: Throwable) {
            return safeCopy(source)
        } finally {
            bag.releaseAll()
            if (argb != null && argb !== source) {
                try {
                    argb.recycle()
                } catch (_: Throwable) {
                }
            }
        }
    }

    // =====================================================================
    // 2. Filters + tone + rotation
    // =====================================================================

    /**
     * Applies one of the six scan filters, then brightness / contrast and a
     * clockwise rotation.
     *
     * @param brightness additive offset in `-1f..1f`, mapped to `-100..100` (out of 255).
     * @param contrast multiplicative contrast in `0.5f..2f`; `1f` leaves the image unchanged.
     * @param rotationDeg clockwise rotation; only 0/90/180/270 are applied.
     */
    fun applyFilter(
        source: Bitmap,
        filter: FilterType,
        brightness: Float = 0f,
        contrast: Float = 1f,
        rotationDeg: Int = 0,
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return blankBitmap()
        val safeBrightness = if (brightness.isFinite()) brightness.coerceIn(-1f, 1f) else 0f
        val safeContrast = if (contrast.isFinite()) contrast.coerceIn(0.5f, 2f) else 1f
        val rotation = normalizeRotation(rotationDeg)

        if (!DocumentDetector.isOpenCvReady()) {
            return fallbackColorMatrix(source, filter, safeBrightness, safeContrast, rotation)
        }

        var argb: Bitmap? = null
        val bag = MatBag()
        try {
            val argbBitmap = toArgb8888(source)
            argb = argbBitmap
            val rgba = bag.keep(Mat())
            Utils.bitmapToMat(argbBitmap, rgba)

            // Work in 3-channel BGR; alpha is restored to opaque 255 on the way out.
            val bgr = bag.keep(Mat())
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)

            val filtered = when (filter) {
                FilterType.ORIGINAL -> bgr
                FilterType.MAGIC_COLOR -> filterMagicColor(bgr, bag)
                FilterType.BLACK_WHITE -> filterBlackWhite(bgr, bag)
                FilterType.GRAYSCALE -> filterGrayscale(bgr, bag)
                FilterType.SHADOW_REMOVAL -> filterShadowRemoval(bgr, bag)
                FilterType.SHARPEN -> filterSharpen(bgr, bag)
            }
            val toned = applyTone(filtered, safeBrightness, safeContrast, bag)
            val rotated = applyRotation(toned, rotation, bag)

            val rgbaOut = bag.keep(Mat())
            Imgproc.cvtColor(rotated, rgbaOut, Imgproc.COLOR_BGR2RGBA)

            val result = Bitmap.createBitmap(rgbaOut.cols(), rgbaOut.rows(), Bitmap.Config.ARGB_8888)
            try {
                Utils.matToBitmap(rgbaOut, result)
            } catch (t: Throwable) {
                result.recycle()
                throw t
            }
            return result
        } catch (_: Throwable) {
            return fallbackColorMatrix(source, filter, safeBrightness, safeContrast, rotation)
        } finally {
            bag.releaseAll()
            if (argb != null && argb !== source) {
                try {
                    argb.recycle()
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * Full page pipeline: perspective correction from [corners], then
     * [filter], brightness / contrast and rotation.
     */
    fun processPage(
        original: Bitmap,
        corners: CornerPoints,
        filter: FilterType,
        brightness: Float = 0f,
        contrast: Float = 1f,
        rotationDeg: Int = 0,
    ): Bitmap {
        val warped = warpPerspective(original, corners)
        return try {
            applyFilter(warped, filter, brightness, contrast, rotationDeg)
        } finally {
            // warpPerspective always returns a fresh bitmap; release the intermediate.
            if (warped !== original) {
                try {
                    warped.recycle()
                } catch (_: Throwable) {
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // OpenCV filters (input and output are 8UC3 BGR Mats owned by the bag)
    // ---------------------------------------------------------------------

    /**
     * MAGIC_COLOR: CLAHE on the Lab L channel, gentle saturation and contrast
     * lift, then an Unsharp Mask for crisp text edges.
     */
    private fun filterMagicColor(bgr: Mat, bag: MatBag): Mat {
        val lab = bag.keep(Mat())
        Imgproc.cvtColor(bgr, lab, Imgproc.COLOR_BGR2Lab)
        val labChannels = ArrayList<Mat>()
        Core.split(lab, labChannels)
        for (channel in labChannels) bag.keep(channel)

        val lEqualized = bag.keep(Mat())
        val claheL = Imgproc.createCLAHE(2.5, Size(8.0, 8.0))
        try {
            claheL.apply(labChannels[0], lEqualized)
        } finally {
            claheL.collectGarbage()
        }
        val mergedLab = bag.keep(Mat())
        Core.merge(listOf(lEqualized, labChannels[1], labChannels[2]), mergedLab)
        val balanced = bag.keep(Mat())
        Imgproc.cvtColor(mergedLab, balanced, Imgproc.COLOR_Lab2BGR)

        // Light saturation boost (HSV S x 1.16).
        val hsv = bag.keep(Mat())
        Imgproc.cvtColor(balanced, hsv, Imgproc.COLOR_BGR2HSV)
        val hsvChannels = ArrayList<Mat>()
        Core.split(hsv, hsvChannels)
        for (channel in hsvChannels) bag.keep(channel)
        val sBoosted = bag.keep(Mat())
        Core.convertScaleAbs(hsvChannels[1], sBoosted, 1.16, 0.0)
        val boostedHsv = bag.keep(Mat())
        Core.merge(listOf(hsvChannels[0], sBoosted, hsvChannels[2]), boostedHsv)
        val saturated = bag.keep(Mat())
        Imgproc.cvtColor(boostedHsv, saturated, Imgproc.COLOR_HSV2BGR)

        // Gentle contrast lift with a slight darkening of the shadow end.
        val contrasted = bag.keep(Mat())
        saturated.convertTo(contrasted, saturated.type(), 1.06, -5.0)

        // Unsharp Mask: amount 0.55, sigma 1.2.
        val blurred = bag.keep(Mat())
        Imgproc.GaussianBlur(contrasted, blurred, Size(0.0, 0.0), 1.2)
        val sharpened = bag.keep(Mat())
        Core.addWeighted(contrasted, 1.55, blurred, -0.55, 0.0, sharpened)
        return sharpened
    }

    /**
     * BLACK_WHITE: grayscale + light Gaussian denoise + adaptive Gaussian
     * threshold (block 21, C 10) for a crisp black-on-white scan.
     */
    private fun filterBlackWhite(bgr: Mat, bag: MatBag): Mat {
        val gray = bag.keep(Mat())
        Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)

        val denoised = bag.keep(Mat())
        Imgproc.GaussianBlur(gray, denoised, Size(3.0, 3.0), 0.0)

        val binary = bag.keep(Mat())
        Imgproc.adaptiveThreshold(
            denoised,
            binary,
            255.0,
            Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
            Imgproc.THRESH_BINARY,
            21,
            10.0,
        )
        val out = bag.keep(Mat())
        Imgproc.cvtColor(binary, out, Imgproc.COLOR_GRAY2BGR)
        return out
    }

    /**
     * GRAYSCALE: luminance conversion with CLAHE local contrast and a mild
     * levels stretch so text stays deep and paper stays bright.
     */
    private fun filterGrayscale(bgr: Mat, bag: MatBag): Mat {
        val gray = bag.keep(Mat())
        Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)

        val equalized = bag.keep(Mat())
        val clahe = Imgproc.createCLAHE(2.5, Size(8.0, 8.0))
        try {
            clahe.apply(gray, equalized)
        } finally {
            clahe.collectGarbage()
        }

        val contrasted = bag.keep(Mat())
        equalized.convertTo(contrasted, equalized.type(), 1.10, -10.0)

        val out = bag.keep(Mat())
        Imgproc.cvtColor(contrasted, out, Imgproc.COLOR_GRAY2BGR)
        return out
    }

    /**
     * SHADOW_REMOVAL: estimates the uneven illumination background per channel
     * with a large-kernel dilate + median blur, then divides the original by
     * that background (normalised to 255). Paper becomes evenly white while
     * ink and colored stamps survive; a final levels stretch bleaches residual
     * gray cast.
     */
    private fun filterShadowRemoval(bgr: Mat, bag: MatBag): Mat {
        val w = bgr.cols()
        val h = bgr.rows()
        val minSide = min(w, h)

        var dilateK = max(15, minSide / 16)
        if (dilateK % 2 == 0) dilateK += 1
        dilateK = dilateK.coerceAtMost(101)
        var medianK = (minSide / 60).coerceIn(7, 25)
        if (medianK % 2 == 0) medianK += 1

        val channels = ArrayList<Mat>()
        Core.split(bgr, channels)
        for (channel in channels) bag.keep(channel)

        val kernel = bag.keep(
            Imgproc.getStructuringElement(
                Imgproc.MORPH_RECT,
                Size(dilateK.toDouble(), dilateK.toDouble()),
            ),
        )
        val normalizedChannels = ArrayList<Mat>()
        for (channel in channels) {
            val dilated = bag.keep(Mat())
            Imgproc.dilate(channel, dilated, kernel)

            val background = bag.keep(Mat())
            Imgproc.medianBlur(dilated, background, medianK)

            val normalized = bag.keep(Mat())
            // dst = saturate(channel * 255 / background); zero divisors yield 0 safely.
            Core.divide(channel, background, normalized, 255.0)
            normalizedChannels.add(normalized)
        }
        val merged = bag.keep(Mat())
        Core.merge(normalizedChannels, merged)

        val bleached = bag.keep(Mat())
        merged.convertTo(bleached, merged.type(), 1.12, -14.0)
        return bleached
    }

    /**
     * SHARPEN ("toner saving"): Unsharp Mask high-pass sharpening followed by
     * a LUT that keeps ink dark, ramps light grays up, and clips any near-white
     * paper background to pure white so less toner is used when printing.
     */
    private fun filterSharpen(bgr: Mat, bag: MatBag): Mat {
        val blurred = bag.keep(Mat())
        Imgproc.GaussianBlur(bgr, blurred, Size(0.0, 0.0), 1.0)

        val sharpened = bag.keep(Mat())
        Core.addWeighted(bgr, 1.6, blurred, -0.6, 0.0, sharpened)

        // [0..185] unchanged, [185..222] stretched to 255, [>=222] pure white.
        val lut = bag.keep(Mat(1, 256, CvType.CV_8UC1))
        val lutData = ByteArray(256)
        for (i in 0..255) {
            val v = when {
                i <= 185 -> i
                i >= 222 -> 255
                else -> 185 + ((i - 185) * 70 + 18) / 37
            }
            lutData[i] = v.coerceIn(0, 255).toByte()
        }
        lut.put(0, 0, lutData)

        val whitened = bag.keep(Mat())
        Core.LUT(sharpened, lut, whitened)
        return whitened
    }

    /** Applies contrast (alpha) and brightness (beta, 0..255 scale) in one saturating pass. */
    private fun applyTone(input: Mat, brightness: Float, contrast: Float, bag: MatBag): Mat {
        if (abs(brightness) < 1e-4f && abs(contrast - 1f) < 1e-4f) return input
        val dst = bag.keep(Mat())
        input.convertTo(dst, input.type(), contrast.toDouble(), brightness * 100.0)
        return dst
    }

    /** Clockwise rotation by a multiple of 90 degrees; returns the input for 0 degrees. */
    private fun applyRotation(input: Mat, rotationDeg: Int, bag: MatBag): Mat {
        val code = when (rotationDeg) {
            90 -> Core.ROTATE_90_CLOCKWISE
            180 -> Core.ROTATE_180
            270 -> Core.ROTATE_90_COUNTERCLOCKWISE
            else -> return input
        }
        val dst = bag.keep(Mat())
        Core.rotate(input, dst, code)
        return dst
    }

    // =====================================================================
    // 3. Pure-Android fallback (no OpenCV required)
    // =====================================================================

    /**
     * ColorMatrix/Canvas implementation used when OpenCV native is not ready
     * or the native pipeline throws. It approximates each preset with
     * saturation/contrast/brightness and applies rotation via the canvas.
     */
    private fun fallbackColorMatrix(
        source: Bitmap,
        filter: FilterType,
        brightness: Float,
        contrast: Float,
        rotation: Int,
    ): Bitmap {
        try {
            if (source.isRecycled || source.width <= 0 || source.height <= 0) return blankBitmap()

            // Preset tuning: saturation, internal contrast gain, internal brightness lift.
            val saturation: Float
            val presetContrast: Float
            val presetBrightness: Float
            when (filter) {
                FilterType.ORIGINAL -> {
                    saturation = 1f; presetContrast = 1f; presetBrightness = 0f
                }
                FilterType.MAGIC_COLOR -> {
                    saturation = 1.15f; presetContrast = 1.12f; presetBrightness = 10f
                }
                FilterType.BLACK_WHITE -> {
                    saturation = 0f; presetContrast = 1.8f; presetBrightness = 20f
                }
                FilterType.GRAYSCALE -> {
                    saturation = 0f; presetContrast = 1.25f; presetBrightness = 6f
                }
                FilterType.SHADOW_REMOVAL -> {
                    saturation = 1.05f; presetContrast = 1.35f; presetBrightness = 30f
                }
                FilterType.SHARPEN -> {
                    saturation = 0.85f; presetContrast = 1.3f; presetBrightness = 35f
                }
            }

            val totalContrast = (contrast * presetContrast).coerceIn(0.1f, 4f)
            // ColorMatrix scales around 0, so add a pivot offset that keeps mid-gray 128
            // near 128, and map brightness -1..1 to -100..100.
            val translate = 128f * (1f - totalContrast) + brightness * 100f + presetBrightness

            val saturationMatrix = ColorMatrix().apply { setSaturation(saturation) }
            val scaleMatrix = ColorMatrix().apply {
                setScale(totalContrast, totalContrast, totalContrast, 1f)
            }
            val translateMatrix = ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, translate,
                    0f, 1f, 0f, 0f, translate,
                    0f, 0f, 1f, 0f, translate,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            val combined = ColorMatrix()
            combined.set(saturationMatrix)
            combined.postConcat(scaleMatrix)
            combined.postConcat(translateMatrix)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(combined)
                isDither = true
            }

            val swap = rotation == 90 || rotation == 270
            val outW = if (swap) source.height else source.width
            val outH = if (swap) source.width else source.height
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            val save = canvas.save()
            canvas.translate(outW / 2f, outH / 2f)
            canvas.rotate(rotation.toFloat())
            canvas.drawBitmap(source, -source.width / 2f, -source.height / 2f, paint)
            canvas.restoreToCount(save)
            return out
        } catch (_: Throwable) {
            return safeCopy(source)
        }
    }

    // =====================================================================
    // 4. Geometry / bitmap helpers
    // =====================================================================

    private fun normalizeRotation(rotationDeg: Int): Int {
        val normalized = ((rotationDeg % 360) + 360) % 360
        return when (normalized) {
            90 -> 90
            180 -> 180
            270 -> 270
            else -> 0
        }
    }

    /** Clamps a normalized corner into pixel space; coordinates outside the image are clamped to its bounds. */
    private fun toPixel(p: PointNorm, w: Double, h: Double): Point = Point(
        (p.x.toDouble() * w).coerceIn(0.0, w),
        (p.y.toDouble() * h).coerceIn(0.0, h),
    )

    private fun distance(a: Point, b: Point): Double = hypot(a.x - b.x, a.y - b.y)

    /** True when the quad is finite, in range, strictly convex and not vanishingly small. */
    private fun isUsableQuad(c: CornerPoints): Boolean {
        val pts = listOf(c.topLeft, c.topRight, c.bottomRight, c.bottomLeft)
        for (p in pts) {
            if (!p.x.isFinite() || !p.y.isFinite()) return false
            if (p.x < -0.25f || p.x > 1.25f || p.y < -0.25f || p.y > 1.25f) return false
        }
        var cx = 0.0
        var cy = 0.0
        for (p in pts) {
            cx += p.x
            cy += p.y
        }
        cx /= 4.0
        cy /= 4.0
        val angular = pts.sortedBy { atan2(it.y - cy, it.x - cx) }

        // Signed shoelace area and turn direction consistency.
        var twiceArea = 0.0
        for (i in 0 until 4) {
            val a = angular[i]
            val b = angular[(i + 1) % 4]
            twiceArea += a.x.toDouble() * b.y - b.x.toDouble() * a.y
        }
        val area = abs(twiceArea) / 2.0
        if (area < MIN_QUAD_AREA) return false

        var sign = 0
        for (i in 0 until 4) {
            val a = angular[i]
            val b = angular[(i + 1) % 4]
            val d = angular[(i + 2) % 4]
            val cross = (b.x - a.x).toDouble() * (d.y - b.y) - (b.y - a.y).toDouble() * (d.x - b.x)
            if (abs(cross) < 1e-7) return false
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (sign != s) return false
        }
        return true
    }

    /** True when every corner is within [FULL_TOLERANCE] of [CornerPoints.FULL]. */
    private fun isNearlyFull(c: CornerPoints): Boolean {
        fun near(p: PointNorm, q: PointNorm): Boolean =
            hypot((p.x - q.x).toDouble(), (p.y - q.y).toDouble()) <= FULL_TOLERANCE
        return near(c.topLeft, CornerPoints.FULL.topLeft) &&
            near(c.topRight, CornerPoints.FULL.topRight) &&
            near(c.bottomRight, CornerPoints.FULL.bottomRight) &&
            near(c.bottomLeft, CornerPoints.FULL.bottomLeft)
    }

    /** Returns an ARGB_8888 view of [source] (the same instance when already ARGB_8888). */
    private fun toArgb8888(source: Bitmap): Bitmap {
        if (source.config == Bitmap.Config.ARGB_8888) return source
        val copied = try {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Throwable) {
            null
        }
        if (copied != null) return copied
        // Last resort (e.g. hardware bitmaps that refuse copy): redraw into a software bitmap.
        val manual = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        manual.eraseColor(Color.WHITE)
        Canvas(manual).drawBitmap(source, 0f, 0f, null)
        return manual
    }

    /** Always returns a brand-new bitmap with the same pixels as [source] (never throws). */
    private fun safeCopy(source: Bitmap): Bitmap {
        try {
            if (source.isRecycled || source.width <= 0 || source.height <= 0) return blankBitmap()
            val copy = source.copy(Bitmap.Config.ARGB_8888, true)
            if (copy != null) return copy
            val manual = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            manual.eraseColor(Color.WHITE)
            Canvas(manual).drawBitmap(source, 0f, 0f, null)
            return manual
        } catch (_: Throwable) {
            return blankBitmap()
        }
    }

    private fun blankBitmap(): Bitmap =
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    /** Collects native [Mat] instances and releases them in reverse creation order. */
    private class MatBag {
        private val mats = ArrayList<Mat>()

        fun <T : Mat> keep(mat: T): T {
            mats.add(mat)
            return mat
        }

        fun releaseAll() {
            for (i in mats.indices.reversed()) {
                try {
                    mats[i].release()
                } catch (_: Throwable) {
                }
            }
            mats.clear()
        }
    }
}

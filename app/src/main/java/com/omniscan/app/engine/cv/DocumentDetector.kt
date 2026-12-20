package com.omniscan.app.engine.cv

import android.graphics.Bitmap
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.PointNorm
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max

/**
 * Document boundary (quadrilateral) detection built on OpenCV 4.10.
 *
 * The detector is intentionally stateless: every call allocates its own native
 * buffers and releases all of them in a `finally` block, so it is safe to call
 * from a background coroutine while the camera preview keeps streaming frames.
 * Any OpenCV failure (including a missing native library) degrades to `null`
 * instead of crashing the capture flow.
 */
object DocumentDetector {

    /** Longest side of the working copy used for detection; larger inputs are downscaled. */
    private const val MAX_DETECT_SIDE = 640.0

    /** Only the largest N contours are examined as document candidates. */
    private const val MAX_CONTOUR_CANDIDATES = 10

    /** A valid document quad must cover at least this fraction of the frame. */
    private const val MIN_AREA_RATIO = 0.08

    /** A quad covering almost the entire frame is treated as "no document" noise. */
    private const val MAX_AREA_RATIO = 0.98

    /** Approximate polygon tolerance as a fraction of contour perimeter. */
    private const val APPROX_EPSILON_RATIO = 0.02

    @Volatile
    private var nativeAvailable: Boolean = false

    /**
     * Returns true when OpenCV native code can be called.
     *
     * The first call tries to load the bundled native library through
     * [OpenCVLoader.initLocal]. A failed attempt is not cached so that a later
     * call (for example after the native library finished installing) can
     * succeed. No exception escapes this method.
     */
    fun isOpenCvReady(): Boolean {
        if (nativeAvailable) return true
        return try {
            val loaded = OpenCVLoader.initLocal()
            if (loaded) nativeAvailable = true
            loaded
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Detects the largest plausible document quadrilateral in [bitmap].
     *
     * Pipeline: downscale to 640px -> grayscale -> 5x5 Gaussian blur -> Canny ->
     * morphological close -> findContours -> top-10 by area -> approxPolyDP ->
     * convex 4-point check with 8%..98% frame area -> clockwise ordering
     * (top-left, top-right, bottom-right, bottom-left) -> normalize to `0f..1f`.
     *
     * @return normalized corners, or `null` when nothing qualifies or OpenCV
     *   is unavailable / throws.
     */
    fun detectDocumentCorners(bitmap: Bitmap?): CornerPoints? {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        if (!isOpenCvReady()) return null

        val bag = MatBag()
        var argb: Bitmap? = null
        try {
            val argbBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
                bitmap
            } else {
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            }
            argb = argbBitmap

            // 1) Bitmap -> RGBA Mat, then downscale so the long edge is at most 640px.
            val rgba = bag.keep(Mat())
            Utils.bitmapToMat(argbBitmap, rgba)

            val longSide = max(rgba.cols(), rgba.rows()).toDouble()
            val work = bag.keep(Mat())
            if (longSide > MAX_DETECT_SIDE) {
                val scale = MAX_DETECT_SIDE / longSide
                Imgproc.resize(
                    rgba,
                    work,
                    Size(max(1.0, rgba.cols() * scale), max(1.0, rgba.rows() * scale)),
                    0.0,
                    0.0,
                    Imgproc.INTER_AREA,
                )
            } else {
                rgba.copyTo(work)
            }
            if (work.empty() || work.cols() < 8 || work.rows() < 8) return null

            // 2) Grayscale -> Gaussian blur (5x5) -> Canny.
            val gray = bag.keep(Mat())
            Imgproc.cvtColor(work, gray, Imgproc.COLOR_RGBA2GRAY)

            val blurred = bag.keep(Mat())
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)

            val edges = bag.keep(Mat())
            Imgproc.Canny(blurred, edges, 50.0, 150.0)

            // 3) Morphological close to bridge broken edges.
            val kernel = bag.keep(Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0)))
            val closed = bag.keep(Mat())
            Imgproc.morphologyEx(edges, closed, Imgproc.MORPH_CLOSE, kernel)

            // 4) Contours.
            val contours = ArrayList<MatOfPoint>()
            val hierarchy = bag.keep(Mat())
            Imgproc.findContours(
                closed,
                contours,
                hierarchy,
                Imgproc.RETR_LIST,
                Imgproc.CHAIN_APPROX_SIMPLE,
            )
            for (contour in contours) bag.keep(contour)

            val imageArea = work.cols().toDouble() * work.rows().toDouble()
            if (imageArea <= 0.0) return null

            // 5) Top-10 contours by area.
            val candidates = contours
                .sortedByDescending { Imgproc.contourArea(it) }
                .take(MAX_CONTOUR_CANDIDATES)

            for (contour in candidates) {
                val contourArea = Imgproc.contourArea(contour)
                if (contourArea <= 0.0) continue
                val coarseRatio = contourArea / imageArea
                if (coarseRatio < MIN_AREA_RATIO || coarseRatio > MAX_AREA_RATIO) continue

                // 6) Approximate to a polygon and require exactly four vertices.
                val contour2f = bag.keep(MatOfPoint2f(*contour.toArray()))
                val approx = bag.keep(MatOfPoint2f())
                val perimeter = Imgproc.arcLength(contour2f, true)
                if (perimeter <= 0.0) continue
                Imgproc.approxPolyDP(contour2f, approx, APPROX_EPSILON_RATIO * perimeter, true)

                val vertices = approx.toArray()
                if (vertices.size != 4) continue

                // 7) Convexity + consistent clockwise order (TL, TR, BR, BL).
                val ordered = orderClockwise(vertices) ?: continue

                // 8) Area check on the approximated quad itself.
                val quadRatio = polygonArea(ordered) / imageArea
                if (quadRatio < MIN_AREA_RATIO || quadRatio > MAX_AREA_RATIO) continue

                // 9) Normalize to 0f..1f.
                val w = work.cols().toDouble()
                val h = work.rows().toDouble()
                fun norm(p: Point): PointNorm = PointNorm(
                    (p.x / w).toFloat().coerceIn(0f, 1f),
                    (p.y / h).toFloat().coerceIn(0f, 1f),
                )
                return CornerPoints(
                    topLeft = norm(ordered[0]),
                    topRight = norm(ordered[1]),
                    bottomRight = norm(ordered[2]),
                    bottomLeft = norm(ordered[3]),
                )
            }
            return null
        } catch (_: Throwable) {
            return null
        } finally {
            bag.releaseAll()
            if (argb != null && argb !== bitmap) {
                try {
                    argb.recycle()
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * Exponential smoothing of document corners for real-time preview overlays.
     *
     * The result is `previous + alpha * (current - previous)` applied per
     * coordinate. Null handling keeps the overlay stable:
     * - no previous frame -> current (sanitized)
     * - a dropped detection -> previous (sanitized), so the box does not flicker
     *
     * @param alpha interpolation factor in `0f..1f`; larger follows the input faster.
     */
    fun smoothCorners(previous: CornerPoints?, current: CornerPoints?, alpha: Float = 0.35f): CornerPoints? {
        val prev = sanitizeCorners(previous)
        val cur = sanitizeCorners(current)
        if (prev == null) return cur
        if (cur == null) return prev
        val a = if (alpha.isFinite()) alpha.coerceIn(0f, 1f) else 0.35f
        fun lerp(p: PointNorm, c: PointNorm): PointNorm = PointNorm(
            p.x + (c.x - p.x) * a,
            p.y + (c.y - p.y) * a,
        )
        return CornerPoints(
            topLeft = lerp(prev.topLeft, cur.topLeft),
            topRight = lerp(prev.topRight, cur.topRight),
            bottomRight = lerp(prev.bottomRight, cur.bottomRight),
            bottomLeft = lerp(prev.bottomLeft, cur.bottomLeft),
        )
    }

    // ---------------------------------------------------------------------
    // Internal helpers
    // ---------------------------------------------------------------------

    /**
     * Sorts four quad vertices clockwise as seen on screen (y grows downward)
     * and returns them starting from the top-left-most corner, or `null` if
     * the points are not a strictly convex quadrilateral.
     */
    private fun orderClockwise(points: Array<Point>): Array<Point>? {
        if (points.size != 4) return null
        var sx = 0.0
        var sy = 0.0
        for (p in points) {
            sx += p.x
            sy += p.y
        }
        val cx = sx / 4.0
        val cy = sy / 4.0

        // In screen coordinates (y down), increasing atan2 sweeps clockwise.
        val byAngle = points.sortedBy { atan2(it.y - cy, it.x - cx) }
        val ordered: List<Point> = when {
            isStrictlyConvexClockwise(byAngle) -> byAngle
            isStrictlyConvexClockwise(byAngle.reversed()) -> byAngle.reversed()
            else -> return null
        }

        // Rotate so the first vertex is the top-left-most one (min x + y).
        var start = 0
        var best = Double.MAX_VALUE
        for (i in ordered.indices) {
            val sum = ordered[i].x + ordered[i].y
            if (sum < best) {
                best = sum
                start = i
            }
        }
        return Array(4) { ordered[(start + it) % 4] }
    }

    /** True when every consecutive edge turn is clockwise (positive cross in y-down space). */
    private fun isStrictlyConvexClockwise(pts: List<Point>): Boolean {
        if (pts.size != 4) return false
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross <= 1e-6) return false
        }
        return true
    }

    /** Shoelace area of a simple quadrilateral. */
    private fun polygonArea(pts: Array<Point>): Double {
        var twice = 0.0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            twice += a.x * b.y - b.x * a.y
        }
        return abs(twice) / 2.0
    }

    /** Replaces non-finite coordinates with the FULL fallback so overlays never draw NaN. */
    private fun sanitizeCorners(corners: CornerPoints?): CornerPoints? {
        if (corners == null) return null
        fun fix(p: PointNorm, fallback: PointNorm): PointNorm = PointNorm(
            if (p.x.isFinite()) p.x.coerceIn(0f, 1f) else fallback.x,
            if (p.y.isFinite()) p.y.coerceIn(0f, 1f) else fallback.y,
        )
        return CornerPoints(
            topLeft = fix(corners.topLeft, CornerPoints.FULL.topLeft),
            topRight = fix(corners.topRight, CornerPoints.FULL.topRight),
            bottomRight = fix(corners.bottomRight, CornerPoints.FULL.bottomRight),
            bottomLeft = fix(corners.bottomLeft, CornerPoints.FULL.bottomLeft),
        )
    }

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

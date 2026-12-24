package com.omniscan.app.engine.cv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * OmniScan 高阶图像工具引擎：试卷去手写、书籍双页拆分、智能物体计数。
 *
 * 所有入口都是无状态的同步方法，不修改或回收调用方传入的 [Bitmap]，返回值归调用方所有。
 * OpenCV 路径中的每个 [Mat] 都由 [MatBag] 登记并在 `finally` 中释放；当 OpenCV 尚未
 * 就绪、原生库缺失或任意一步抛出异常时，会自动降级为纯 Kotlin / Android Canvas 实现，
 * 而不是让工具页崩溃。位图重活请在 IO / Default 调度器调用。
 */
object AdvancedScannerEngine {

    /** 试卷去手写模式。 */
    enum class EraseMode(val displayName: String) {
        COLOR_INK("擦除蓝红彩笔"),
        ALL_HANDWRITING("强力去手写(含铅笔)"),
    }

    /** 计数结果中的一个物体质心；坐标归一化到 `0f..1f`。 */
    data class CountPoint(val id: Int, val xNorm: Float, val yNorm: Float)

    private const val MAX_COUNT_RESULTS = 300
    private const val COUNT_MAX_SIDE = 960.0
    private const val ERASE_FALLBACK_MAX_SIDE = 1280
    private const val SPLIT_FALLBACK_MAX_SIDE = 1280
    private const val SPINE_FALLBACK_MAX_SIDE = 640
    private const val COUNT_FALLBACK_MAX_SIDE = 520

    // =====================================================================
    // 1. 试卷去手写
    // =====================================================================

    /**
     * 擦除试卷上的手写笔迹并还原纸面。
     *
     * [EraseMode.COLOR_INK] 通过 HSV 饱和度识别彩色笔迹并避开极暗的黑色印刷体；
     * [EraseMode.ALL_HANDWRITING] 在此基础上结合局部纸面估计，额外检测浅灰、低饱和、
     * 中低对比度的铅笔像素，同时保护高对比度或接近纯黑的印刷文字核心。
     *
     * @param strength `0f..1f`；越大阈值越宽松、形态学覆盖略大、纸面漂白略强。
     */
    fun eraseHandwriting(
        source: Bitmap,
        mode: EraseMode = EraseMode.COLOR_INK,
        strength: Float = 0.6f,
    ): Bitmap {
        if (!isUsable(source)) return blankBitmap()
        val safeStrength = sanitizeStrength(strength)
        if (!DocumentDetector.isOpenCvReady()) {
            return eraseHandwritingFallback(source, mode, safeStrength)
        }
        return try {
            eraseHandwritingOpenCv(source, mode, safeStrength)
        } catch (_: Throwable) {
            eraseHandwritingFallback(source, mode, safeStrength)
        }
    }

    private fun eraseHandwritingOpenCv(
        source: Bitmap,
        mode: EraseMode,
        strength: Float,
    ): Bitmap {
        val argb = toArgbBitmap(source)
        val bag = MatBag()
        try {
            val rgba = bag.keep(Mat())
            Utils.bitmapToMat(argb.bitmap, rgba)
            val bgr = bag.keep(Mat())
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)

            val w = bgr.cols()
            val h = bgr.rows()
            val minSide = min(w, h).toFloat()

            val hsv = bag.keep(Mat())
            Imgproc.cvtColor(bgr, hsv, Imgproc.COLOR_BGR2HSV)
            val saturation = bag.keep(Mat())
            Core.extractChannel(hsv, saturation, 1)
            val value = bag.keep(Mat())
            Core.extractChannel(hsv, value, 2)
            val gray = bag.keep(Mat())
            Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)

            // 阈值随强度平滑变化：强度越大，越能覆盖浅色/低饱和笔迹。
            val satThreshold = lerp(78f, 32f, strength)
            val darkCut = lerp(46f, 18f, strength)
            val lowRatio = lerp(0.055f, 0.022f, strength)
            val highRatio = lerp(0.36f, 0.64f, strength)

            val colorMask = bag.keep(Mat())
            Core.inRange(
                hsv,
                Scalar(0.0, satThreshold.toDouble(), darkCut.toDouble()),
                Scalar(180.0, 255.0, 255.0),
                colorMask,
            )

            val paperBackground = estimatePaperBackground(bgr, bag)
            val finalMask = bag.keep(Mat())
            var printProtection: Mat? = null

            if (mode == EraseMode.COLOR_INK) {
                colorMask.copyTo(finalMask)
            } else {
                val bgGray = bag.keep(Mat())
                Imgproc.cvtColor(paperBackground, bgGray, Imgproc.COLOR_BGR2GRAY)
                val grayF = bag.keep(Mat())
                gray.convertTo(grayF, CvType.CV_32F)
                val bgGrayF = bag.keep(Mat())
                bgGray.convertTo(bgGrayF, CvType.CV_32F)
                val bgSafe = bag.keep(Mat())
                Core.add(bgGrayF, Scalar(1.0), bgSafe)

                // darkness = (背景亮度 - 当前亮度) / 背景亮度，正值代表比纸面更暗。
                val diff = bag.keep(Mat())
                Core.subtract(bgGrayF, grayF, diff)
                val contrastRatio = bag.keep(Mat())
                Core.divide(diff, bgSafe, contrastRatio)

                val gtLow = bag.keep(Mat())
                Core.compare(
                    contrastRatio,
                    Scalar((lowRatio - 0.0005).toDouble()),
                    gtLow,
                    Core.CMP_GT,
                )
                val leHigh = bag.keep(Mat())
                Core.compare(
                    contrastRatio,
                    Scalar((highRatio + 0.0005).toDouble()),
                    leHigh,
                    Core.CMP_LE,
                )
                val ratioBand = bag.keep(Mat())
                Core.bitwise_and(gtLow, leHigh, ratioBand)

                val notTooDark = bag.keep(Mat())
                Core.inRange(
                    value,
                    Scalar((darkCut + 1f).toDouble()),
                    Scalar(255.0),
                    notTooDark,
                )
                val lowSaturation = bag.keep(Mat())
                Core.inRange(
                    saturation,
                    Scalar(0.0),
                    Scalar((satThreshold + 30f).toDouble().coerceAtMost(255.0)),
                    lowSaturation,
                )
                val pencilBand = bag.keep(Mat())
                Core.bitwise_and(ratioBand, notTooDark, pencilBand)
                val pencil = bag.keep(Mat())
                Core.bitwise_and(pencilBand, lowSaturation, pencil)

                // 印刷体保护：低饱和 +（高对比度或近乎纯黑）的像素视为黑色印刷核心。
                val highContrast = bag.keep(Mat())
                Core.compare(
                    contrastRatio,
                    Scalar((highRatio + 0.02).toDouble()),
                    highContrast,
                    Core.CMP_GT,
                )
                val pureDark = bag.keep(Mat())
                Core.inRange(value, Scalar(0.0), Scalar(darkCut.toDouble()), pureDark)
                val strongInk = bag.keep(Mat())
                Core.bitwise_or(highContrast, pureDark, strongInk)
                val protect = bag.keep(Mat())
                Core.bitwise_and(strongInk, lowSaturation, protect)
                printProtection = protect

                val inverseProtect = bag.keep(Mat())
                Core.bitwise_not(protect, inverseProtect)
                val pencilWithoutPrint = bag.keep(Mat())
                Core.bitwise_and(pencil, inverseProtect, pencilWithoutPrint)
                Core.bitwise_or(colorMask, pencilWithoutPrint, finalMask)
            }

            // 轻量椭圆膨胀覆盖笔迹抗锯齿边缘，并把被保护的印刷核心抠回来。
            val dilateSize = oddAtLeast(
                (minSide / 600f * (1f + 2f * strength)).roundToInt(),
                3,
                11,
            )
            val dilateKernel = bag.keep(
                Imgproc.getStructuringElement(
                    Imgproc.MORPH_ELLIPSE,
                    Size(dilateSize.toDouble(), dilateSize.toDouble()),
                ),
            )
            val grownMask = bag.keep(Mat())
            Imgproc.dilate(finalMask, grownMask, dilateKernel)

            val coveredMask = bag.keep(Mat())
            val protection = printProtection
            if (protection != null) {
                val inverse = bag.keep(Mat())
                Core.bitwise_not(protection, inverse)
                Core.bitwise_and(grownMask, inverse, coveredMask)
            } else {
                grownMask.copyTo(coveredMask)
            }

            // 轻微高斯柔化掩码边缘，用纸面背景做逐像素 Alpha 混合。
            val softMask = bag.keep(Mat())
            Imgproc.GaussianBlur(coveredMask, softMask, Size(0.0, 0.0), (0.9 + 1.3 * strength).toDouble())
            val maskF = bag.keep(Mat())
            softMask.convertTo(maskF, CvType.CV_32F, 1.0 / 255.0)
            val mask3 = bag.keep(Mat())
            Core.merge(listOf(maskF, maskF, maskF), mask3)

            val sourceF = bag.keep(Mat())
            bgr.convertTo(sourceF, CvType.CV_32FC3)
            val backgroundF = bag.keep(Mat())
            paperBackground.convertTo(backgroundF, CvType.CV_32FC3)
            val delta = bag.keep(Mat())
            Core.subtract(backgroundF, sourceF, delta)
            val maskedDelta = bag.keep(Mat())
            Core.multiply(delta, mask3, maskedDelta)
            val blendedF = bag.keep(Mat())
            Core.add(sourceF, maskedDelta, blendedF)
            val blended = bag.keep(Mat())
            blendedF.convertTo(blended, CvType.CV_8UC3)

            // 轻度漂白纸面：深色印刷体基本不动，浅色纸面平滑抬到更接近白色。
            val lut = bag.keep(Mat(1, 256, CvType.CV_8UC1))
            val bleach = 0.10f + 0.22f * strength
            val lutData = ByteArray(256)
            for (i in 0..255) {
                lutData[i] = if (i <= 150) {
                    i.toByte()
                } else {
                    (i + (255 - i) * bleach).roundToInt().coerceIn(0, 255).toByte()
                }
            }
            lut.put(0, 0, lutData)
            val bleached = bag.keep(Mat())
            Core.LUT(blended, lut, bleached)

            return bgrMatToBitmap(bleached, bag)
        } finally {
            bag.releaseAll()
            releaseArgbBitmap(argb)
        }
    }

    /** 纯 Kotlin 降级：在最长边 1280 的工作副本上做局部纸面估计、掩码膨胀与混合。 */
    private fun eraseHandwritingFallback(
        source: Bitmap,
        mode: EraseMode,
        strength: Float,
    ): Bitmap {
        val argb = runCatching { toArgbBitmap(source) }.getOrNull() ?: return safeCopy(source)
        try {
            val workInfo = scaleForFallback(argb.bitmap, ERASE_FALLBACK_MAX_SIDE)
            val work = workInfo.first
            try {
                val w = work.width
                val h = work.height
                val pixels = IntArray(w * h)
                work.getPixels(pixels, 0, w, 0, 0, w, h)

                val paper = estimateFallbackPaper(pixels, w, h)
                val bgLuma = paper.luma
                val bgR = paper.r
                val bgG = paper.g
                val bgB = paper.b

                val satThreshold = lerp(78f, 32f, strength)
                val darkCut = lerp(46f, 18f, strength)
                val lowRatio = lerp(0.055f, 0.022f, strength)
                val highRatio = lerp(0.36f, 0.64f, strength)
                val lowSatLimit = (satThreshold + 30f).coerceAtMost(255f)

                val mask = ByteArray(w * h)
                val protected = ByteArray(w * h)
                val count = w * h
                for (i in 0 until count) {
                    val color = pixels[i]
                    val r = (color shr 16) and 0xFF
                    val g = (color shr 8) and 0xFF
                    val b = color and 0xFF
                    val maxC = max(r, max(g, b))
                    val minC = min(r, min(g, b))
                    val sat = if (maxC <= 0) 0f else (maxC - minC) * 255f / maxC
                    val luma = 0.299f * r + 0.587f * g + 0.114f * b
                    val bg = max(bgLuma[i], 1f)
                    val ratio = (bg - luma) / bg

                    var hit = sat > satThreshold && maxC > darkCut
                    if (mode == EraseMode.ALL_HANDWRITING) {
                        val isProtected = sat < lowSatLimit &&
                            ((ratio > highRatio + 0.02f) || maxC < darkCut)
                        if (isProtected) protected[i] = 1
                        val pencil = sat < lowSatLimit &&
                            ratio > lowRatio && ratio <= highRatio && maxC > darkCut
                        if (pencil && !isProtected) hit = true
                    }
                    if (hit) mask[i] = 1
                }

                val dilateRadius = if (strength >= 0.75f) 2 else 1
                val grown = dilateBinary(mask, w, h, dilateRadius)
                if (mode == EraseMode.ALL_HANDWRITING) {
                    for (i in 0 until count) {
                        if (protected[i].toInt() != 0) grown[i] = 0
                    }
                }
                val soft = boxBlurMask(grown, w, h, if (strength >= 0.75f) 2 else 1)
                val bleach = 0.10f + 0.22f * strength
                val outPixels = IntArray(count)
                for (i in 0 until count) {
                    val color = pixels[i]
                    val r = (color shr 16) and 0xFF
                    val g = (color shr 8) and 0xFF
                    val b = color and 0xFF
                    val coverage = ((soft[i].toInt() and 0xFF) / 255f).coerceIn(0f, 1f)

                    val paperR = bleachPaperChannel(bgR[i].roundToInt(), bleach)
                    val paperG = bleachPaperChannel(bgG[i].roundToInt(), bleach)
                    val paperB = bleachPaperChannel(bgB[i].roundToInt(), bleach)

                    val originalR = bleachOriginalChannel(r, bleach)
                    val originalG = bleachOriginalChannel(g, bleach)
                    val originalB = bleachOriginalChannel(b, bleach)

                    val nr = (originalR + (paperR - originalR) * coverage).roundToInt().coerceIn(0, 255)
                    val ng = (originalG + (paperG - originalG) * coverage).roundToInt().coerceIn(0, 255)
                    val nb = (originalB + (paperB - originalB) * coverage).roundToInt().coerceIn(0, 255)
                    outPixels[i] = Color.argb(255, nr, ng, nb)
                }

                val result = pixelsToBitmap(outPixels, w, h, source.width, source.height)
                if (result != null) return result
            } finally {
                if (workInfo.second && !work.isRecycled) work.recycle()
            }
        } catch (_: Throwable) {
            // 落到下方安全复制。
        } finally {
            releaseArgbBitmap(argb)
        }
        return safeCopy(source)
    }

    // =====================================================================
    // 2. 书籍中缝检测与双页拆分
    // =====================================================================

    /**
     * 在水平 35%..65% 范围内分析垂直投影平均亮度曲线，返回书脊中缝归一化 X 坐标。
     * 曲线无明显暗谷、图像过小或 OpenCV 异常时回退到 `0.5f`。
     */
    fun detectBookSpineNorm(source: Bitmap): Float {
        if (!isUsable(source)) return 0.5f
        if (!DocumentDetector.isOpenCvReady()) return detectBookSpineFallback(source)
        return try {
            detectBookSpineOpenCv(source)
        } catch (_: Throwable) {
            detectBookSpineFallback(source)
        }
    }

    private fun detectBookSpineOpenCv(source: Bitmap): Float {
        val argb = toArgbBitmap(source)
        val bag = MatBag()
        try {
            val rgba = bag.keep(Mat())
            Utils.bitmapToMat(argb.bitmap, rgba)
            val gray = bag.keep(Mat())
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)

            val w = gray.cols()
            val h = gray.rows()
            val scale = min(1.0, 768.0 / w.toDouble())
            val gw = max(1, (w * scale).roundToInt())
            val gh = max(1, (h * scale).roundToInt())
            val small = bag.keep(Mat())
            if (gw != w || gh != h) {
                Imgproc.resize(gray, small, Size(gw.toDouble(), gh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            } else {
                gray.copyTo(small)
            }
            if (gw < 20 || gh < 4) return 0.5f

            val bytes = ByteArray(gw * gh)
            small.get(0, 0, bytes)
            val y0 = (gh * 0.06).toInt().coerceIn(0, gh - 1)
            val y1 = (gh * 0.94).toInt().coerceIn(y0 + 1, gh)
            val rows = (y1 - y0).coerceAtLeast(1)
            val curve = FloatArray(gw)
            for (x in 0 until gw) {
                var sum = 0L
                var y = y0
                while (y < y1) {
                    sum += (bytes[y * gw + x].toInt() and 0xFF).toLong()
                    y++
                }
                curve[x] = sum.toFloat() / rows
            }
            return locateSpine(curve) ?: 0.5f
        } finally {
            bag.releaseAll()
            releaseArgbBitmap(argb)
        }
    }

    private fun detectBookSpineFallback(source: Bitmap): Float {
        val argb = runCatching { toArgbBitmap(source) }.getOrNull() ?: return 0.5f
        try {
            val workInfo = scaleForFallback(argb.bitmap, SPINE_FALLBACK_MAX_SIDE)
            val work = workInfo.first
            try {
                val w = work.width
                val h = work.height
                if (w < 20 || h < 2) return 0.5f
                val pixels = IntArray(w * h)
                work.getPixels(pixels, 0, w, 0, 0, w, h)
                val y0 = (h * 0.06).toInt().coerceIn(0, h - 1)
                val y1 = (h * 0.94).toInt().coerceIn(y0 + 1, h)
                val rows = (y1 - y0).coerceAtLeast(1)
                val curve = FloatArray(w)
                for (x in 0 until w) {
                    var sum = 0L
                    for (y in y0 until y1) {
                        val c = pixels[y * w + x]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        sum += (299 * r + 587 * g + 114 * b) / 1000
                    }
                    curve[x] = sum.toFloat() / rows
                }
                return locateSpine(curve) ?: 0.5f
            } finally {
                if (workInfo.second && !work.isRecycled) work.recycle()
            }
        } catch (_: Throwable) {
            return 0.5f
        } finally {
            releaseArgbBitmap(argb)
        }
    }

    /** 对亮度曲线做滑动平滑、暗谷查找与抛物线亚像素细化。返回 null 表示没有可信暗谷。 */
    private fun locateSpine(curve: FloatArray): Float? {
        val n = curve.size
        if (n < 20) return null
        val half = max(1, (n * 0.012f).roundToInt())
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + curve[i]
        val smooth = FloatArray(n)
        for (i in 0 until n) {
            val a = (i - half).coerceAtLeast(0)
            val b = (i + half + 1).coerceAtMost(n)
            smooth[i] = ((prefix[b] - prefix[a]) / (b - a)).toFloat()
        }

        val lo = (n * 0.35f).toInt().coerceIn(0, n - 1)
        val hi = (n * 0.65f).toInt().coerceIn(lo, n - 1)
        var minIndex = lo
        for (i in lo..hi) {
            if (smooth[i] < smooth[minIndex]) minIndex = i
        }

        fun averageRange(from: Float, to: Float): Double {
            val a = (n * from).toInt().coerceIn(0, n - 1)
            val b = (n * to).toInt().coerceIn(a + 1, n)
            var sum = 0.0
            for (i in a until b) sum += smooth[i]
            return sum / (b - a)
        }

        val shoulder = max(averageRange(0.20f, 0.32f), averageRange(0.68f, 0.80f))
        val valley = smooth[minIndex].toDouble()
        // 没有足够暗的谷（空白纸/纯色背景）时保留默认中线，避免被普通阴影带偏。
        if (shoulder - valley < 3.0) return null
        if (minIndex > lo && minIndex < hi) {
            val left = smooth[minIndex - 1].toDouble()
            val center = smooth[minIndex].toDouble()
            val right = smooth[minIndex + 1].toDouble()
            val denom = left - 2.0 * center + right
            if (denom > 1e-4) {
                val delta = (0.5 * (left - right) / denom).coerceIn(-0.75, 0.75)
                return (((minIndex + delta + 0.5) / n).toFloat()).coerceIn(0.35f, 0.65f)
            }
        }
        return (((minIndex + 0.5f) / n).toFloat()).coerceIn(0.35f, 0.65f)
    }

    /**
     * 按归一化中缝位置把摊开的书图拆成左右两页。
     *
     * [removeSpineShadow] 为 true 时，先对每一页估计大尺度光照背景，再用逐通道背景除法
     * 压平中缝暗影与纸面光照梯度；随后回到原始页面尺寸。
     */
    fun splitBookPages(
        source: Bitmap,
        spineXNorm: Float = 0.5f,
        removeSpineShadow: Boolean = true,
    ): Pair<Bitmap, Bitmap> {
        if (!isUsable(source)) return blankBitmap() to blankBitmap()
        val norm = if (spineXNorm.isFinite()) spineXNorm.coerceIn(0.05f, 0.95f) else 0.5f
        if (!DocumentDetector.isOpenCvReady()) {
            return splitBookPagesFallback(source, norm, removeSpineShadow)
        }
        return try {
            splitBookPagesOpenCv(source, norm, removeSpineShadow)
        } catch (_: Throwable) {
            splitBookPagesFallback(source, norm, removeSpineShadow)
        }
    }

    private fun splitBookPagesOpenCv(
        source: Bitmap,
        spineXNorm: Float,
        removeSpineShadow: Boolean,
    ): Pair<Bitmap, Bitmap> {
        val argb = toArgbBitmap(source)
        val bag = MatBag()
        try {
            val rgba = bag.keep(Mat())
            Utils.bitmapToMat(argb.bitmap, rgba)
            val bgr = bag.keep(Mat())
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)

            val w = bgr.cols()
            val h = bgr.rows()
            val splitX = (w * spineXNorm.toDouble()).roundToInt().coerceIn(1, w - 1)

            val leftSource = bag.keep(Mat())
            val leftView = bgr.submat(0, 0, splitX, h)
            try {
                leftView.copyTo(leftSource)
            } finally {
                leftView.release()
            }
            val rightSource = bag.keep(Mat())
            val rightView = bgr.submat(0, splitX, h, w - splitX)
            try {
                rightView.copyTo(rightSource)
            } finally {
                rightView.release()
            }

            val leftMat = if (removeSpineShadow) removeShadowOpenCv(leftSource, bag) else leftSource
            val rightMat = if (removeSpineShadow) removeShadowOpenCv(rightSource, bag) else rightSource
            val leftBitmap = bgrMatToBitmap(leftMat, bag)
            val rightBitmap = bgrMatToBitmap(rightMat, bag)
            return leftBitmap to rightBitmap
        } finally {
            bag.releaseAll()
            releaseArgbBitmap(argb)
        }
    }

    /** 大尺度膨胀 + 中值滤波估计光照场，然后逐通道除法去阴影。 */
    private fun removeShadowOpenCv(page: Mat, bag: MatBag): Mat {
        val illumination = estimateIlluminationBackground(page, bag)
        val normalized = bag.keep(Mat())
        Core.divide(page, illumination, normalized, 255.0)
        val bleached = bag.keep(Mat())
        normalized.convertTo(bleached, CvType.CV_8UC3, 1.02, 3.0)
        return bleached
    }

    private fun splitBookPagesFallback(
        source: Bitmap,
        spineXNorm: Float,
        removeSpineShadow: Boolean,
    ): Pair<Bitmap, Bitmap> {
        val argb = runCatching { toArgbBitmap(source) }.getOrNull()
            ?: return safeCopy(source) to safeCopy(source)
        var leftBase: Bitmap? = null
        var rightBase: Bitmap? = null
        try {
            val w = argb.bitmap.width
            val h = argb.bitmap.height
            val splitX = (w * spineXNorm.toDouble()).roundToInt().coerceIn(1, w - 1)
            leftBase = Bitmap.createBitmap(argb.bitmap, 0, 0, splitX, h)
            rightBase = Bitmap.createBitmap(argb.bitmap, splitX, 0, w - splitX, h)
            val left = if (removeSpineShadow) removeShadowFallback(leftBase) else safeCopy(leftBase)
            val right = if (removeSpineShadow) removeShadowFallback(rightBase) else safeCopy(rightBase)
            return left to right
        } catch (_: Throwable) {
            return safeCopy(source) to safeCopy(source)
        } finally {
            leftBase?.let { if (!it.isRecycled) it.recycle() }
            rightBase?.let { if (!it.isRecycled) it.recycle() }
            releaseArgbBitmap(argb)
        }
    }

    private fun removeShadowFallback(source: Bitmap): Bitmap {
        val argb = runCatching { toArgbBitmap(source) }.getOrNull() ?: return safeCopy(source)
        try {
            val workInfo = scaleForFallback(argb.bitmap, SPLIT_FALLBACK_MAX_SIDE)
            val work = workInfo.first
            try {
                val w = work.width
                val h = work.height
                val pixels = IntArray(w * h)
                work.getPixels(pixels, 0, w, 0, 0, w, h)
                val paper = estimateFallbackPaper(pixels, w, h)
                val outPixels = IntArray(w * h)
                for (i in 0 until w * h) {
                    val color = pixels[i]
                    val r = ((color shr 16) and 0xFF).toFloat()
                    val g = ((color shr 8) and 0xFF).toFloat()
                    val b = (color and 0xFF).toFloat()
                    var nr = (r * 255f / max(paper.r[i], 1f)).coerceIn(0f, 255f)
                    var ng = (g * 255f / max(paper.g[i], 1f)).coerceIn(0f, 255f)
                    var nb = (b * 255f / max(paper.b[i], 1f)).coerceIn(0f, 255f)
                    nr = bleachOriginalChannel(nr.roundToInt(), 0.16f).toFloat()
                    ng = bleachOriginalChannel(ng.roundToInt(), 0.16f).toFloat()
                    nb = bleachOriginalChannel(nb.roundToInt(), 0.16f).toFloat()
                    outPixels[i] = Color.argb(
                        255,
                        nr.roundToInt().coerceIn(0, 255),
                        ng.roundToInt().coerceIn(0, 255),
                        nb.roundToInt().coerceIn(0, 255),
                    )
                }
                return pixelsToBitmap(outPixels, w, h, source.width, source.height) ?: safeCopy(source)
            } finally {
                if (workInfo.second && !work.isRecycled) work.recycle()
            }
        } catch (_: Throwable) {
            return safeCopy(source)
        } finally {
            releaseArgbBitmap(argb)
        }
    }

    // =====================================================================
    // 3. 智能物体计数
    // =====================================================================

    /**
     * 检测图中可计数物体的质心。
     *
     * OpenCV 路径先把最长边压到 960px，再做灰度/高斯/自适应或 Otsu 阈值、形态学开闭、
     * 外部轮廓过滤；对明显大于中位面积的粘连轮廓，再在轮廓 ROI 上使用距离变换局部极大值
     * 进行拆分。返回点按从上到下、从左到右的视觉顺序编号，最多 [MAX_COUNT_RESULTS] 个。
     */
    fun detectCountableObjects(
        source: Bitmap,
        sensitivity: Float = 0.5f,
    ): List<CountPoint> {
        if (!isUsable(source)) return emptyList()
        val safeSensitivity = sanitizeSensitivity(sensitivity)
        if (!DocumentDetector.isOpenCvReady()) {
            return detectCountableObjectsFallback(source, safeSensitivity)
        }
        return try {
            detectCountableObjectsOpenCv(source, safeSensitivity)
        } catch (_: Throwable) {
            detectCountableObjectsFallback(source, safeSensitivity)
        }
    }

    private fun detectCountableObjectsOpenCv(
        source: Bitmap,
        sensitivity: Float,
    ): List<CountPoint> {
        val argb = toArgbBitmap(source)
        val bag = MatBag()
        try {
            val rgbaFull = bag.keep(Mat())
            Utils.bitmapToMat(argb.bitmap, rgbaFull)
            val longSide = max(rgbaFull.cols(), rgbaFull.rows()).toDouble()
            val scale = min(1.0, COUNT_MAX_SIDE / longSide)
            val workRgba = bag.keep(Mat())
            if (scale < 1.0) {
                Imgproc.resize(
                    rgbaFull,
                    workRgba,
                    Size(
                        max(1.0, rgbaFull.cols() * scale),
                        max(1.0, rgbaFull.rows() * scale),
                    ),
                    0.0,
                    0.0,
                    Imgproc.INTER_AREA,
                )
            } else {
                rgbaFull.copyTo(workRgba)
            }

            val w = workRgba.cols()
            val h = workRgba.rows()
            if (w < 8 || h < 8) return emptyList()
            val pixelCount = w.toDouble() * h.toDouble()

            val gray = bag.keep(Mat())
            Imgproc.cvtColor(workRgba, gray, Imgproc.COLOR_RGBA2GRAY)
            val blurred = bag.keep(Mat())
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)

            val otsuMask = bag.keep(Mat())
            Imgproc.threshold(
                blurred,
                otsuMask,
                0.0,
                255.0,
                Imgproc.THRESH_BINARY_INV + Imgproc.THRESH_OTSU,
            )
            val rawMask = bag.keep(Mat())
            var foregroundRatio = Core.countNonZero(otsuMask).toDouble() / pixelCount
            if (foregroundRatio > 0.55) {
                Core.bitwise_not(otsuMask, rawMask)
                foregroundRatio = 1.0 - foregroundRatio
            } else {
                otsuMask.copyTo(rawMask)
            }

            // 极端曝光或前景占比过小时，改用局部自适应阈值，避免 Otsu 被大面积底色带偏。
            if (foregroundRatio < 0.003 || foregroundRatio > 0.92) {
                val block = oddAtLeast(min(w, h) / 8, 15, 61)
                val adaptiveC = 8.0 - 5.0 * sensitivity
                val adaptive = bag.keep(Mat())
                Imgproc.adaptiveThreshold(
                    blurred,
                    adaptive,
                    255.0,
                    Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                    Imgproc.THRESH_BINARY_INV,
                    block,
                    adaptiveC,
                )
                val adaptiveRatio = Core.countNonZero(adaptive).toDouble() / pixelCount
                if (adaptiveRatio in 0.002..0.60) {
                    adaptive.copyTo(rawMask)
                } else if (adaptiveRatio > 0.60) {
                    Core.bitwise_not(adaptive, rawMask)
                }
            }

            val openSize = if (sensitivity > 0.68f) 3 else 5
            val closeSize = if (sensitivity > 0.78f) 3 else 5
            val openKernel = bag.keep(
                Imgproc.getStructuringElement(
                    Imgproc.MORPH_ELLIPSE,
                    Size(openSize.toDouble(), openSize.toDouble()),
                ),
            )
            val closeKernel = bag.keep(
                Imgproc.getStructuringElement(
                    Imgproc.MORPH_ELLIPSE,
                    Size(closeSize.toDouble(), closeSize.toDouble()),
                ),
            )
            val opened = bag.keep(Mat())
            Imgproc.morphologyEx(rawMask, opened, Imgproc.MORPH_OPEN, openKernel)
            val cleaned = bag.keep(Mat())
            Imgproc.morphologyEx(opened, cleaned, Imgproc.MORPH_CLOSE, closeKernel)

            val contours = ArrayList<MatOfPoint>()
            val hierarchy = bag.keep(Mat())
            Imgproc.findContours(
                cleaned,
                contours,
                hierarchy,
                Imgproc.RETR_EXTERNAL,
                Imgproc.CHAIN_APPROX_SIMPLE,
            )
            for (contour in contours) bag.keep(contour)

            val minAreaRatio = lerp(0.00016f, 0.00005f, sensitivity)
            val minArea = pixelCount * minAreaRatio
            val maxArea = pixelCount * 0.30
            val candidates = ArrayList<ContourCandidate>()
            for (contour in contours) {
                val area = Imgproc.contourArea(contour)
                if (area < minArea || area > maxArea) continue
                val rect = Imgproc.boundingRect(contour)
                if (rect.width < 2 || rect.height < 2) continue
                if (rect.width > w * 0.90 || rect.height > h * 0.90) continue
                var touching = 0
                if (rect.x <= 1) touching++
                if (rect.y <= 1) touching++
                if (rect.x + rect.width >= w - 1) touching++
                if (rect.y + rect.height >= h - 1) touching++
                if (touching == 4) continue
                if (touching >= 3 && area > pixelCount * 0.12) continue
                val moments = Imgproc.moments(contour)
                if (moments.m00 <= 1e-3) continue
                candidates.add(ContourCandidate(contour, rect, area))
            }
            if (candidates.isEmpty()) return emptyList()

            candidates.sortByDescending { it.area }
            val medianArea = candidates[candidates.size / 2].area
            val mergedThreshold = max(minArea * 8.0, medianArea * 2.2)
            val rawPoints = ArrayList<Pair<Float, Float>>(min(candidates.size, MAX_COUNT_RESULTS))

            for (candidate in candidates) {
                if (rawPoints.size >= MAX_COUNT_RESULTS) break
                if (candidate.area > mergedThreshold) {
                    val remaining = MAX_COUNT_RESULTS - rawPoints.size
                    if (remaining >= 2) {
                        val peaks = distancePeaksInContour(
                            mask = cleaned,
                            rect = candidate.rect,
                            medianArea = medianArea,
                            fullWidth = w,
                            fullHeight = h,
                            limit = min(64, remaining),
                            bag = bag,
                        )
                        if (peaks.size >= 2) {
                            for (peak in peaks) {
                                if (rawPoints.size >= MAX_COUNT_RESULTS) break
                                rawPoints.add(peak)
                            }
                            continue
                        }
                    }
                }
                val moments = Imgproc.moments(candidate.contour)
                if (moments.m00 > 1e-3) {
                    rawPoints.add(
                        ((moments.m10 / moments.m00) / w).toFloat().coerceIn(0f, 1f) to
                            ((moments.m01 / moments.m00) / h).toFloat().coerceIn(0f, 1f),
                    )
                }
            }
            return toCountPoints(rawPoints)
        } finally {
            bag.releaseAll()
            releaseArgbBitmap(argb)
        }
    }

    /** 对粘连轮廓 ROI 做距离变换，取高距离值的局部极大值（贪心非极大值抑制）。 */
    private fun distancePeaksInContour(
        mask: Mat,
        rect: Rect,
        medianArea: Double,
        fullWidth: Int,
        fullHeight: Int,
        limit: Int,
        bag: MatBag,
    ): List<Pair<Float, Float>> {
        if (rect.width < 3 || rect.height < 3) return emptyList()
        val roiMask = bag.keep(Mat())
        val view = mask.submat(rect)
        try {
            view.copyTo(roiMask)
        } finally {
            view.release()
        }
        val distance = bag.keep(Mat())
        Imgproc.distanceTransform(roiMask, distance, Imgproc.DIST_L2, 5)
        val rw = roiMask.cols()
        val rh = roiMask.rows()
        val data = FloatArray(rw * rh)
        distance.get(0, 0, data)
        val maxDistance = data.maxOrNull() ?: return emptyList()
        if (maxDistance < 1.5f) return emptyList()

        val radius = sqrt((medianArea / PI).coerceAtLeast(1.0))
        val minDistance = (radius * 0.9).coerceIn(3.0, 36.0)
        val peakThreshold = max(1.0f, maxDistance * 0.42f)
        val candidates = ArrayList<Peak>()
        for (y in 0 until rh) {
            val rowOffset = y * rw
            for (x in 0 until rw) {
                val v = data[rowOffset + x]
                if (v >= peakThreshold) candidates.add(Peak(v, x, y))
            }
        }
        candidates.sortByDescending { it.value }
        val accepted = ArrayList<Peak>(min(limit, 16))
        for (peak in candidates) {
            if (accepted.size >= limit) break
            var farEnough = true
            for (other in accepted) {
                if (hypot((peak.x - other.x).toDouble(), (peak.y - other.y).toDouble()) < minDistance) {
                    farEnough = false
                    break
                }
            }
            if (farEnough) accepted.add(peak)
        }
        return accepted.map { peak ->
            ((rect.x + peak.x + 0.5) / fullWidth).toFloat().coerceIn(0f, 1f) to
                ((rect.y + peak.y + 0.5) / fullHeight).toFloat().coerceIn(0f, 1f)
        }
    }

    /**
     * 纯 Kotlin 降级计数：在最长边 520px 的工作副本上做 Otsu 阈值、3x3 开闭、
     * 四连通域分析；对明显偏大的粘连域按中位面积估算数量并做小型 k-means 拆分质心。
     */
    private fun detectCountableObjectsFallback(
        source: Bitmap,
        sensitivity: Float,
    ): List<CountPoint> {
        val argb = runCatching { toArgbBitmap(source) }.getOrNull() ?: return emptyList()
        try {
            val workInfo = scaleForFallback(argb.bitmap, COUNT_FALLBACK_MAX_SIDE)
            val work = workInfo.first
            try {
                val w = work.width
                val h = work.height
                if (w < 8 || h < 8) return emptyList()
                val pixels = IntArray(w * h)
                work.getPixels(pixels, 0, w, 0, 0, w, h)
                val luma = IntArray(w * h)
                val histogram = IntArray(256)
                for (i in pixels.indices) {
                    val c = pixels[i]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    val l = (299 * r + 587 * g + 114 * b) / 1000
                    luma[i] = l
                    histogram[l]++
                }

                val total = w * h
                var totalSum = 0.0
                for (i in 0..255) totalSum += i.toDouble() * histogram[i]
                var sumB = 0.0
                var weightB = 0
                var maxBetween = -1.0
                var threshold = 127
                for (t in 0..255) {
                    weightB += histogram[t]
                    if (weightB == 0) continue
                    val weightF = total - weightB
                    if (weightF == 0) break
                    sumB += t.toDouble() * histogram[t]
                    val meanB = sumB / weightB
                    val meanF = (totalSum - sumB) / weightF
                    val diff = meanB - meanF
                    val between = weightB.toDouble() * weightF * diff * diff
                    if (between > maxBetween) {
                        maxBetween = between
                        threshold = t
                    }
                }

                var foreground = 0
                for (l in luma) if (l <= threshold) foreground++
                val invert = foreground > total / 2
                var mask = ByteArray(total)
                for (i in 0 until total) {
                    val dark = luma[i] <= threshold
                    mask[i] = if (if (invert) !dark else dark) 1 else 0
                }
                // 开运算：去噪并切断细小粘连；闭运算：填补物体内部小孔。
                mask = morph3x3(mask, w, h, erode = true)
                mask = morph3x3(mask, w, h, erode = false)
                mask = morph3x3(mask, w, h, erode = false)
                mask = morph3x3(mask, w, h, erode = true)

                val minArea = total * lerp(0.00055f, 0.00016f, sensitivity)
                val maxArea = total * 0.28

                val visited = ByteArray(total)
                val queue = IntArray(total)
                val components = ArrayList<Component>()
                for (start in 0 until total) {
                    if (mask[start].toInt() == 0 || visited[start].toInt() != 0) continue
                    var head = 0
                    var tail = 0
                    queue[tail++] = start
                    visited[start] = 1
                    val member = ArrayList<Int>()
                    var sumX = 0f
                    var sumY = 0f
                    var minX = w
                    var maxX = -1
                    var minY = h
                    var maxY = -1
                    while (head < tail) {
                        val idx = queue[head++]
                        member.add(idx)
                        val x = idx % w
                        val y = idx / w
                        sumX += x
                        sumY += y
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                        if (x > 0) {
                            val n = idx - 1
                            if (mask[n].toInt() != 0 && visited[n].toInt() == 0) {
                                visited[n] = 1
                                queue[tail++] = n
                            }
                        }
                        if (x + 1 < w) {
                            val n = idx + 1
                            if (mask[n].toInt() != 0 && visited[n].toInt() == 0) {
                                visited[n] = 1
                                queue[tail++] = n
                            }
                        }
                        if (y > 0) {
                            val n = idx - w
                            if (mask[n].toInt() != 0 && visited[n].toInt() == 0) {
                                visited[n] = 1
                                queue[tail++] = n
                            }
                        }
                        if (y + 1 < h) {
                            val n = idx + w
                            if (mask[n].toInt() != 0 && visited[n].toInt() == 0) {
                                visited[n] = 1
                                queue[tail++] = n
                            }
                        }
                    }
                    val area = member.size
                    if (area < minArea || area > maxArea) continue
                    val boxW = maxX - minX + 1
                    val boxH = maxY - minY + 1
                    if (boxW > w * 0.92 || boxH > h * 0.92) continue
                    var touching = 0
                    if (minX <= 1) touching++
                    if (maxX >= w - 2) touching++
                    if (minY <= 1) touching++
                    if (maxY >= h - 2) touching++
                    if (touching == 4) continue
                    if (touching >= 3 && area > total * 0.12) continue
                    val memberArray = IntArray(area) { member[it] }
                    components.add(Component(memberArray, area, sumX, sumY))
                }
                if (components.isEmpty()) return emptyList()

                components.sortByDescending { it.area }
                val medianArea = components[components.size / 2].area.toFloat()
                val rawPoints = ArrayList<Pair<Float, Float>>()
                for (component in components) {
                    if (rawPoints.size >= MAX_COUNT_RESULTS) break
                    val merged = component.area > medianArea * 2.3f && component.area > minArea * 3f
                    if (merged) {
                        val estimated = (component.area / medianArea).roundToInt().coerceIn(2, 18)
                        if (rawPoints.size + estimated > MAX_COUNT_RESULTS) continue
                        val centers = kMeansCentroids(component.pixels, w, estimated)
                        for (center in centers) {
                            rawPoints.add((center.first / w).coerceIn(0f, 1f) to (center.second / h).coerceIn(0f, 1f))
                        }
                    } else {
                        rawPoints.add(
                            ((component.sumX / component.area) / w).coerceIn(0f, 1f) to
                                ((component.sumY / component.area) / h).coerceIn(0f, 1f),
                        )
                    }
                }
                return toCountPoints(rawPoints)
            } finally {
                if (workInfo.second && !work.isRecycled) work.recycle()
            }
        } catch (_: Throwable) {
            return emptyList()
        } finally {
            releaseArgbBitmap(argb)
        }
    }

    private fun kMeansCentroids(pixels: IntArray, width: Int, k: Int): List<Pair<Float, Float>> {
        if (pixels.isEmpty() || k <= 0) return emptyList()
        val count = pixels.size
        val centersX = FloatArray(k)
        val centersY = FloatArray(k)
        for (j in 0 until k) {
            val index = (j.toLong() * count / k).toInt().coerceIn(0, count - 1)
            centersX[j] = (pixels[index] % width).toFloat()
            centersY[j] = (pixels[index] / width).toFloat()
        }
        val sumsX = FloatArray(k)
        val sumsY = FloatArray(k)
        val counts = IntArray(k)
        repeat(7) {
            sumsX.fill(0f)
            sumsY.fill(0f)
            counts.fill(0)
            for (pixel in pixels) {
                val x = (pixel % width).toFloat()
                val y = (pixel / width).toFloat()
                var best = 0
                var bestDist = Float.MAX_VALUE
                for (j in 0 until k) {
                    val dx = x - centersX[j]
                    val dy = y - centersY[j]
                    val d = dx * dx + dy * dy
                    if (d < bestDist) {
                        bestDist = d
                        best = j
                    }
                }
                sumsX[best] += x
                sumsY[best] += y
                counts[best]++
            }
            for (j in 0 until k) {
                if (counts[j] > 0) {
                    centersX[j] = sumsX[j] / counts[j]
                    centersY[j] = sumsY[j] / counts[j]
                }
            }
        }
        return List(k) { centersX[it] to centersY[it] }
    }

    /**
     * 在原图副本上绘制高对比度编号圆点与右下角总数角标，用于预览、导出与分享。
     * 编号顺序与 [detectCountableObjects] 一致：按从上到下、从左到右排列。输入位图不会被修改。
     */
    fun renderCountResult(source: Bitmap, points: List<CountPoint>): Bitmap {
        if (!isUsable(source)) return blankBitmap()
        val w = source.width
        val h = source.height
        val out = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return blankBitmap()
        }
        try {
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(
                source,
                0f,
                0f,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )

            val safePoints = points
                .filter { it.xNorm.isFinite() && it.yNorm.isFinite() }
                .sortedWith(
                    compareBy<CountPoint> { (it.yNorm.coerceIn(0f, 1f) / 0.05f).toInt() }
                        .thenBy { it.xNorm },
                )

            val minSide = min(w, h).toFloat()
            val radius = (minSide * 0.018f)
                .coerceIn(10f, 56f)
                .coerceAtMost(minSide * 0.12f)
                .coerceAtLeast(minSide * 0.02f)
                .coerceAtLeast(1f)

            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(80, 0, 0, 0)
            }
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.rgb(17, 24, 39)
            }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = Color.rgb(255, 213, 79)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            for ((index, point) in safePoints.withIndex()) {
                val cx = (point.xNorm.coerceIn(0f, 1f) * w).coerceIn(radius, w - radius)
                val cy = (point.yNorm.coerceIn(0f, 1f) * h).coerceIn(radius, h - radius)
                canvas.drawCircle(cx + radius * 0.08f, cy + radius * 0.14f, radius * 1.10f, shadowPaint)
                canvas.drawCircle(cx, cy, radius * 1.10f, ringPaint)
                canvas.drawCircle(cx, cy, radius * 0.92f, fillPaint)

                val label = (index + 1).toString()
                var textSize = radius * 1.08f
                if (label.length >= 3) textSize *= 0.82f else if (label.length == 2) textSize *= 0.94f
                textPaint.textSize = textSize
                val measured = textPaint.measureText(label)
                if (measured > radius * 1.55f && measured > 0f) {
                    textPaint.textSize = textSize * (radius * 1.55f / measured)
                }
                val fm = textPaint.fontMetrics
                canvas.drawText(label, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
            }

            // 右下角总数角标（即使总数为 0 也绘制，方便空结果导出时仍可辨认）。
            val totalText = "总数 ${safePoints.size}"
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = Color.WHITE
            textPaint.textSize = radius * 1.12f
            var textWidth = textPaint.measureText(totalText)
            val maxPillWidth = (w - radius * 0.8f).coerceAtLeast(1f)
            if (textWidth + radius * 1.3f > maxPillWidth) {
                textPaint.textSize *= (maxPillWidth / (textWidth + radius * 1.3f)).coerceIn(0.35f, 1f)
                textWidth = textPaint.measureText(totalText)
            }
            val fm = textPaint.fontMetrics
            val textHeight = fm.descent - fm.ascent
            val padH = radius * 0.65f
            val padV = radius * 0.38f
            val pillW = textWidth + padH * 2f
            val pillH = textHeight + padV * 2f
            val margin = radius * 0.6f
            val left = (w - pillW - margin).coerceAtLeast(radius * 0.2f)
            val top = (h - pillH - margin).coerceAtLeast(radius * 0.2f)
            val pillRect = RectF(left, top, left + pillW, top + pillH)
            val pillFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(235, 17, 24, 39)
            }
            val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, radius * 0.09f)
                color = Color.WHITE
            }
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillFill)
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillStroke)
            canvas.drawText(totalText, left + padH, top + padV - fm.ascent, textPaint)
            return out
        } catch (_: Throwable) {
            if (!out.isRecycled) out.recycle()
            return safeCopy(source)
        }
    }

    // =====================================================================
    // OpenCV 背景估计辅助
    // =====================================================================

    /** 大核闭运算 + 中值滤波得到的纸面背景（先缩小提速，再平滑放大回原尺寸）。 */
    private fun estimatePaperBackground(bgr: Mat, bag: MatBag): Mat {
        val w = bgr.cols()
        val h = bgr.rows()
        val longSide = max(w, h).toDouble()
        val scale = min(1.0, 720.0 / longSide)
        val sw = max(1, (w * scale).roundToInt())
        val sh = max(1, (h * scale).roundToInt())
        val small = bag.keep(Mat())
        Imgproc.resize(
            bgr,
            small,
            Size(sw.toDouble(), sh.toDouble()),
            0.0,
            0.0,
            if (scale < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR,
        )
        val closeSize = oddAtLeast(min(sw, sh) / 14, 11, 31)
        val closeKernel = bag.keep(
            Imgproc.getStructuringElement(
                Imgproc.MORPH_RECT,
                Size(closeSize.toDouble(), closeSize.toDouble()),
            ),
        )
        val closed = bag.keep(Mat())
        Imgproc.morphologyEx(small, closed, Imgproc.MORPH_CLOSE, closeKernel)
        val median = bag.keep(Mat())
        Imgproc.medianBlur(closed, median, oddAtLeast(min(sw, sh) / 90, 5, 7))

        val full = bag.keep(Mat())
        if (sw != w || sh != h) {
            Imgproc.resize(median, full, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        } else {
            median.copyTo(full)
        }
        val smooth = bag.keep(Mat())
        val sigma = (min(w, h) / 700.0).coerceIn(1.0, 3.5)
        Imgproc.GaussianBlur(full, smooth, Size(0.0, 0.0), sigma)
        return smooth
    }

    /** 膨胀 + 中值滤波得到的光照场，用于背景除法去阴影。 */
    private fun estimateIlluminationBackground(bgr: Mat, bag: MatBag): Mat {
        val w = bgr.cols()
        val h = bgr.rows()
        val longSide = max(w, h).toDouble()
        val scale = min(1.0, 720.0 / longSide)
        val sw = max(1, (w * scale).roundToInt())
        val sh = max(1, (h * scale).roundToInt())
        val small = bag.keep(Mat())
        Imgproc.resize(
            bgr,
            small,
            Size(sw.toDouble(), sh.toDouble()),
            0.0,
            0.0,
            if (scale < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR,
        )
        val dilateSize = oddAtLeast(min(sw, sh) / 13, 15, 61)
        val dilateKernel = bag.keep(
            Imgproc.getStructuringElement(
                Imgproc.MORPH_RECT,
                Size(dilateSize.toDouble(), dilateSize.toDouble()),
            ),
        )
        val dilated = bag.keep(Mat())
        Imgproc.dilate(small, dilated, dilateKernel)
        val median = bag.keep(Mat())
        Imgproc.medianBlur(dilated, median, oddAtLeast(min(sw, sh) / 90, 5, 7))

        val full = bag.keep(Mat())
        if (sw != w || sh != h) {
            Imgproc.resize(median, full, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        } else {
            median.copyTo(full)
        }
        val smooth = bag.keep(Mat())
        val sigma = (min(w, h) / 550.0).coerceIn(1.5, 4.0)
        Imgproc.GaussianBlur(full, smooth, Size(0.0, 0.0), sigma)
        return smooth
    }

    private fun bgrMatToBitmap(bgr: Mat, bag: MatBag): Bitmap {
        val rgba = bag.keep(Mat())
        Imgproc.cvtColor(bgr, rgba, Imgproc.COLOR_BGR2RGBA)
        val out = Bitmap.createBitmap(rgba.cols(), rgba.rows(), Bitmap.Config.ARGB_8888)
        try {
            Utils.matToBitmap(rgba, out)
        } catch (t: Throwable) {
            if (!out.isRecycled) out.recycle()
            throw t
        }
        return out
    }

    // =====================================================================
    // 纯 Kotlin 降级辅助：纸面估计、掩码形态学、位图转换
    // =====================================================================

    private data class FallbackPaper(
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val luma: FloatArray,
    )

    /**
     * 用大块局部最大值近似大核闭运算，再用 3x3 网格平均近似中值/平滑，
     * 最后双线性插值到每个像素，得到平滑的纸面背景估计。
     */
    private fun estimateFallbackPaper(pixels: IntArray, w: Int, h: Int): FallbackPaper {
        val gw = (w / 8).coerceIn(1, 160)
        val gh = (h / 8).coerceIn(1, 160)
        val blockW = ceil(w.toDouble() / gw).toInt().coerceAtLeast(1)
        val blockH = ceil(h.toDouble() / gh).toInt().coerceAtLeast(1)
        val gridCount = gw * gh
        val gridR = FloatArray(gridCount)
        val gridG = FloatArray(gridCount)
        val gridB = FloatArray(gridCount)

        for (y in 0 until h) {
            val gy = min(y / blockH, gh - 1)
            val rowBase = gy * gw
            for (x in 0 until w) {
                val gx = min(x / blockW, gw - 1)
                val gi = rowBase + gx
                val color = pixels[y * w + x]
                val r = ((color shr 16) and 0xFF).toFloat()
                val g = ((color shr 8) and 0xFF).toFloat()
                val b = (color and 0xFF).toFloat()
                if (r > gridR[gi]) gridR[gi] = r
                if (g > gridG[gi]) gridG[gi] = g
                if (b > gridB[gi]) gridB[gi] = b
            }
        }

        // 3x3 均值让局部最大值网格更接近中值滤波后的柔和纸面。
        fun blurGrid(grid: FloatArray): FloatArray {
            if (gw < 3 || gh < 3) return grid
            val out = FloatArray(gridCount)
            for (y in 0 until gh) {
                val y0 = (y - 1).coerceAtLeast(0)
                val y1 = (y + 1).coerceAtMost(gh - 1)
                for (x in 0 until gw) {
                    val x0 = (x - 1).coerceAtLeast(0)
                    val x1 = (x + 1).coerceAtMost(gw - 1)
                    var sum = 0f
                    var count = 0
                    for (yy in y0..y1) {
                        val base = yy * gw
                        for (xx in x0..x1) {
                            sum += grid[base + xx]
                            count++
                        }
                    }
                    out[y * gw + x] = sum / count
                }
            }
            return out
        }

        val bgGridR = blurGrid(gridR)
        val bgGridG = blurGrid(gridG)
        val bgGridB = blurGrid(gridB)
        val count = w * h
        val outR = FloatArray(count)
        val outG = FloatArray(count)
        val outB = FloatArray(count)
        val outLuma = FloatArray(count)

        for (y in 0 until h) {
            val fy = ((y + 0.5f) / blockH - 0.5f).coerceIn(0f, (gh - 1).toFloat())
            val y0 = fy.toInt().coerceIn(0, gh - 1)
            val y1 = min(y0 + 1, gh - 1)
            val ty = fy - y0
            val row0 = y0 * gw
            val row1 = y1 * gw
            for (x in 0 until w) {
                val fx = ((x + 0.5f) / blockW - 0.5f).coerceIn(0f, (gw - 1).toFloat())
                val x0 = fx.toInt().coerceIn(0, gw - 1)
                val x1 = min(x0 + 1, gw - 1)
                val tx = fx - x0
                val idx = y * w + x
                val r = bilinear(bgGridR[row0 + x0], bgGridR[row0 + x1], bgGridR[row1 + x0], bgGridR[row1 + x1], tx, ty)
                val g = bilinear(bgGridG[row0 + x0], bgGridG[row0 + x1], bgGridG[row1 + x0], bgGridG[row1 + x1], tx, ty)
                val b = bilinear(bgGridB[row0 + x0], bgGridB[row0 + x1], bgGridB[row1 + x0], bgGridB[row1 + x1], tx, ty)
                outR[idx] = r
                outG[idx] = g
                outB[idx] = b
                outLuma[idx] = 0.299f * r + 0.587f * g + 0.114f * b
            }
        }
        return FallbackPaper(outR, outG, outB, outLuma)
    }

    private fun bilinear(v00: Float, v10: Float, v01: Float, v11: Float, tx: Float, ty: Float): Float {
        val top = v00 + (v10 - v00) * tx
        val bottom = v01 + (v11 - v01) * tx
        return top + (bottom - top) * ty
    }

    private fun dilateBinary(mask: ByteArray, w: Int, h: Int, radius: Int): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var hit = false
                val y0 = (y - radius).coerceAtLeast(0)
                val y1 = (y + radius).coerceAtMost(h - 1)
                val x0 = (x - radius).coerceAtLeast(0)
                val x1 = (x + radius).coerceAtMost(w - 1)
                var yy = y0
                while (yy <= y1 && !hit) {
                    val base = yy * w
                    var xx = x0
                    while (xx <= x1) {
                        if (mask[base + xx].toInt() != 0) {
                            hit = true
                            break
                        }
                        xx++
                    }
                    yy++
                }
                if (hit) out[y * w + x] = 1
            }
        }
        return out
    }

    /** 用积分图对二值/覆盖掩码做盒式均值，输出 0..255 的软边缘覆盖。 */
    private fun boxBlurMask(mask: ByteArray, w: Int, h: Int, radius: Int): ByteArray {
        val stride = w + 1
        val integral = IntArray(stride * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0
            val rowBase = (y + 1) * stride
            val prevBase = y * stride
            val maskBase = y * w
            for (x in 0 until w) {
                rowSum += mask[maskBase + x].toInt() and 0xFF
                integral[rowBase + x + 1] = integral[prevBase + x + 1] + rowSum
            }
        }
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val y0 = (y - radius).coerceAtLeast(0)
            val y1 = (y + radius).coerceAtMost(h - 1)
            for (x in 0 until w) {
                val x0 = (x - radius).coerceAtLeast(0)
                val x1 = (x + radius).coerceAtMost(w - 1)
                val sum = integral[(y1 + 1) * stride + x1 + 1] -
                    integral[y0 * stride + x1 + 1] -
                    integral[(y1 + 1) * stride + x0] +
                    integral[y0 * stride + x0]
                val area = (x1 - x0 + 1) * (y1 - y0 + 1)
                out[y * w + x] = (sum / area).coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    private fun morph3x3(mask: ByteArray, w: Int, h: Int, erode: Boolean): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var ones = 0
                val y0 = (y - 1).coerceAtLeast(0)
                val y1 = (y + 1).coerceAtMost(h - 1)
                val x0 = (x - 1).coerceAtLeast(0)
                val x1 = (x + 1).coerceAtMost(w - 1)
                for (yy in y0..y1) {
                    val base = yy * w
                    for (xx in x0..x1) {
                        if (mask[base + xx].toInt() != 0) ones++
                    }
                }
                val total = (y1 - y0 + 1) * (x1 - x0 + 1)
                out[y * w + x] = if (erode) {
                    if (ones == total) 1 else 0
                } else {
                    if (ones > 0) 1 else 0
                }
            }
        }
        return out
    }

    private fun bleachOriginalChannel(value: Int, bleach: Float): Int =
        if (value <= 150) value else (value + (255 - value) * bleach).roundToInt().coerceIn(0, 255)

    private fun bleachPaperChannel(value: Int, bleach: Float): Int {
        val clamped = value.coerceIn(0, 255)
        return (clamped + (255 - clamped) * (0.25f + bleach)).roundToInt().coerceIn(0, 255)
    }

    // =====================================================================
    // 位图/数学实用方法
    // =====================================================================

    private data class ArgbBitmap(val bitmap: Bitmap, val owned: Boolean)

    private fun isUsable(bitmap: Bitmap): Boolean =
        !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0

    private fun sanitizeStrength(raw: Float): Float =
        if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0.6f

    private fun sanitizeSensitivity(raw: Float): Float =
        if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0.5f

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /** 限制到 [minimum]..[maximum] 并保证结果为奇数（用于 OpenCV 核尺寸）。 */
    private fun oddAtLeast(raw: Int, minimum: Int, maximum: Int): Int {
        val lo = minimum.coerceAtLeast(3)
        val hi = maximum.coerceAtLeast(lo).let { if (it % 2 == 0) it - 1 else it }.coerceAtLeast(lo)
        var value = raw.coerceIn(lo, hi)
        if (value % 2 == 0) {
            value = if (value < hi) value + 1 else value - 1
        }
        return value.coerceAtLeast(3)
    }

    private fun toArgbBitmap(source: Bitmap): ArgbBitmap {
        if (source.config == Bitmap.Config.ARGB_8888) return ArgbBitmap(source, false)
        val copy = source.copy(Bitmap.Config.ARGB_8888, false)
        if (copy != null) return ArgbBitmap(copy, true)
        val manual = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(manual)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        return ArgbBitmap(manual, true)
    }

    private fun releaseArgbBitmap(argb: ArgbBitmap) {
        if (!argb.owned || argb.bitmap.isRecycled) return
        try {
            argb.bitmap.recycle()
        } catch (_: Throwable) {
        }
    }

    /** 返回（工作位图, 是否新建）；当最长边不超过 [maxSide] 时直接复用 [source]。 */
    private fun scaleForFallback(source: Bitmap, maxSide: Int): Pair<Bitmap, Boolean> {
        val longest = max(source.width, source.height)
        if (longest <= maxSide) return source to false
        val factor = maxSide.toFloat() / longest
        val tw = max(1, (source.width * factor).roundToInt())
        val th = max(1, (source.height * factor).roundToInt())
        val scaled = Bitmap.createScaledBitmap(source, tw, th, true)
        return if (scaled !== source) scaled to true else source to false
    }

    /** 把工作尺寸的像素数组转成位图，并按需放大回原始宽高。 */
    private fun pixelsToBitmap(pixels: IntArray, w: Int, h: Int, targetW: Int, targetH: Int): Bitmap? {
        val small = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return null
        }
        small.setPixels(pixels, 0, w, 0, 0, w, h)
        if (w == targetW && h == targetH) return small
        return try {
            val scaled = Bitmap.createScaledBitmap(small, targetW, targetH, true)
            if (scaled !== small && !small.isRecycled) small.recycle()
            scaled
        } catch (_: Throwable) {
            if (!small.isRecycled) small.recycle()
            null
        }
    }

    private fun safeCopy(source: Bitmap): Bitmap {
        if (!isUsable(source)) return blankBitmap()
        return try {
            val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            out
        } catch (_: Throwable) {
            blankBitmap()
        }
    }

    private fun blankBitmap(): Bitmap =
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    private fun toCountPoints(rawPoints: List<Pair<Float, Float>>): List<CountPoint> {
        val sorted = rawPoints
            .filter { it.first.isFinite() && it.second.isFinite() }
            .map { it.first.coerceIn(0f, 1f) to it.second.coerceIn(0f, 1f) }
            .sortedWith(
                compareBy<Pair<Float, Float>> { (it.second / 0.05f).toInt() }.thenBy { it.first },
            )
            .take(MAX_COUNT_RESULTS)
        return sorted.mapIndexed { index, (x, y) ->
            CountPoint(id = index + 1, xNorm = x, yNorm = y)
        }
    }

    // =====================================================================
    // 内部数据结构与 Mat 释放器
    // =====================================================================

    private data class Peak(val value: Float, val x: Int, val y: Int)

    private data class ContourCandidate(
        val contour: MatOfPoint,
        val rect: Rect,
        val area: Double,
    )

    private data class Component(
        val pixels: IntArray,
        val area: Int,
        val sumX: Float,
        val sumY: Float,
    )

    /** 记录本次调用创建的全部 [Mat]，在 finally 中逆序释放。 */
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

package com.omniscan.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer as AndroidPdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.omniscan.app.data.model.WatermarkConfig
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.rendering.PDFRenderer as PdfBoxRenderer
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OmniScan v2.0 高阶 PDF 处理引擎：压缩瘦身、解密去密码、添加页码与文字水印。
 *
 * 所有公开方法均为 `suspend` 并在 [Dispatchers.IO] 上执行。页面渲染优先使用系统
 * [android.graphics.pdf.PdfRenderer]，失败时自动回退到 PDFBox 渲染器；PDF 的保存、
 * 字体与图像编码使用 pdfbox-android 2.x API（`PDType1Font.HELVETICA`、`JPEGFactory`）。
 *
 * 资源约定：每页位图在写入后立即 `recycle()`，`PDDocument` / 内容流 / 文件描述符全部在
 * `finally` 中关闭；输出文件先写入同目录临时文件，成功后再原子替换目标文件。
 */
class PdfAdvancedEngine(private val context: Context) {

    private val appContext: Context = context.applicationContext

    /** 压缩等级：目标渲染 DPI 与重建 PDF 时的 JPEG 质量。 */
    enum class CompressionLevel(
        val displayName: String,
        val desc: String,
        val targetDpi: Float,
        val jpegQuality: Float,
    ) {
        HIGH_QUALITY("高清轻度压缩", "150 DPI · 保留清晰细节", 150f, 0.80f),
        BALANCED("均衡压缩 (推荐)", "120 DPI · 体积与清晰度兼顾", 120f, 0.65f),
        EXTREME("极限瘦身", "96 DPI · 适合微信/邮件快速发送", 96f, 0.45f),
    }

    /** 压缩结果与原文件对比所需的数据。 */
    data class CompressResult(
        val outputFile: File,
        val originalBytes: Long,
        val compressedBytes: Long,
        val pageCount: Int,
    )

    // ---------------------------------------------------------------------------------------------
    // 1. PDF 压缩瘦身
    // ---------------------------------------------------------------------------------------------

    /**
     * 将输入 PDF 逐页按 [CompressionLevel.targetDpi] 渲染为白底位图，再以指定 JPEG 质量重建
     * 瘦身 PDF，并原子写入 [outputFile]。
     *
     * @param onProgress 回调 `(已完成页数, 总页数)`；开始渲染前也会回调一次 `(0, 总页数)`。
     * 回调在 IO 线程触发，UI 层应使用线程安全的状态容器（如 StateFlow）接收。
     * @throws IOException 输入为空/加密/损坏、页面渲染失败或输出写入失败。
     */
    suspend fun compressPdfUri(
        uri: Uri,
        outputFile: File,
        level: CompressionLevel,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): CompressResult = withContext(Dispatchers.IO) {
        ensurePdfBoxReady()
        val target = outputFile.absoluteFile
        val inputPdf = copyUriToTempPdf(uri)
        try {
            val originalBytes = inputPdf.length()
            val built = try {
                buildCompressedDocument(
                    inputPdf = inputPdf,
                    level = level,
                    onProgress = onProgress,
                    useSystemRenderer = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidPasswordException) {
                throw encryptedPdfException(e, "压缩")
            } catch (e: Exception) {
                Log.w(TAG, "系统 PdfRenderer 压缩失败，回退到 PDFBox 渲染", e)
                try {
                    buildCompressedDocument(
                        inputPdf = inputPdf,
                        level = level,
                        onProgress = onProgress,
                        useSystemRenderer = false,
                    )
                } catch (fallback: CancellationException) {
                    throw fallback
                } catch (fallback: InvalidPasswordException) {
                    throw encryptedPdfException(fallback, "压缩")
                } catch (fallback: Exception) {
                    throw IOException(
                        "PDF 压缩失败：${fallback.readableMessage("无法读取或渲染该 PDF")}",
                        fallback,
                    )
                }
            }

            val (document, pageCount) = built
            try {
                if (pageCount <= 0) throw IOException("该 PDF 不包含可压缩的页面")
                saveDocumentAtomically(document, target)
            } finally {
                closeQuietly(document)
            }

            val compressedBytes = target.length()
            if (compressedBytes <= 0L) throw IOException("压缩结果为空，请重试")
            CompressResult(
                outputFile = target,
                originalBytes = originalBytes,
                compressedBytes = compressedBytes,
                pageCount = pageCount,
            )
        } finally {
            deleteQuietly(inputPdf)
        }
    }

    /** 在独立的 PDDocument 中构建压缩结果；系统渲染失败时文档会被关闭，由调用方重建。 */
    private suspend fun buildCompressedDocument(
        inputPdf: File,
        level: CompressionLevel,
        onProgress: (Int, Int) -> Unit,
        useSystemRenderer: Boolean,
    ): Pair<PDDocument, Int> {
        val document = PDDocument()
        try {
            val pageCount = if (useSystemRenderer) {
                appendCompressedPagesWithAndroid(inputPdf, document, level, onProgress)
            } else {
                appendCompressedPagesWithPdfBox(inputPdf, document, level, onProgress)
            }
            return document to pageCount
        } catch (t: Throwable) {
            closeQuietly(document)
            throw t
        }
    }

    /** 系统 PdfRenderer 路径：白底位图 → JPEG 嵌入 → 立即回收位图。 */
    private suspend fun appendCompressedPagesWithAndroid(
        inputPdf: File,
        document: PDDocument,
        level: CompressionLevel,
        onProgress: (Int, Int) -> Unit,
    ): Int {
        val descriptor = ParcelFileDescriptor.open(inputPdf, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val renderer = AndroidPdfRenderer(descriptor)
            try {
                val pageCount = renderer.pageCount
                if (pageCount <= 0) return 0
                onProgress(0, pageCount)
                val scale = level.targetDpi / POINTS_PER_INCH
                for (index in 0 until pageCount) {
                    currentCoroutineContext().ensureActive()
                    val page = renderer.openPage(index)
                    try {
                        val width = ceil(page.width * scale).toInt().coerceAtLeast(1)
                        val height = ceil(page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(
                                bitmap,
                                null,
                                null,
                                AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                            )
                            appendBitmapPage(
                                document = document,
                                bitmap = bitmap,
                                pageWidthPt = width * POINTS_PER_INCH / level.targetDpi,
                                pageHeightPt = height * POINTS_PER_INCH / level.targetDpi,
                                jpegQuality = level.jpegQuality,
                            )
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    } finally {
                        closeQuietly(page)
                    }
                    onProgress(index + 1, pageCount)
                }
                return pageCount
            } finally {
                closeQuietly(renderer)
            }
        } finally {
            closeQuietly(descriptor)
        }
    }

    /** PDFBox 回退路径：把带透明通道的渲染结果铺白底后嵌入，确保 JPEG 不出现黑底。 */
    private suspend fun appendCompressedPagesWithPdfBox(
        inputPdf: File,
        document: PDDocument,
        level: CompressionLevel,
        onProgress: (Int, Int) -> Unit,
    ): Int {
        val source = loadPdfBoxDocument(inputPdf)
        try {
            val renderer = PdfBoxRenderer(source)
            val pageCount = source.numberOfPages
            if (pageCount <= 0) return 0
            onProgress(0, pageCount)
            for (index in 0 until pageCount) {
                currentCoroutineContext().ensureActive()
                val rendered = renderer.renderImageWithDPI(index, level.targetDpi)
                var opaque: Bitmap? = null
                try {
                    if (rendered.width <= 0 || rendered.height <= 0) {
                        throw IOException("第 ${index + 1} 页渲染尺寸无效")
                    }
                    val flattened = Bitmap.createBitmap(
                        rendered.width,
                        rendered.height,
                        Bitmap.Config.ARGB_8888,
                    )
                    opaque = flattened
                    val canvas = Canvas(flattened)
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(rendered, 0f, 0f, null)
                    appendBitmapPage(
                        document = document,
                        bitmap = flattened,
                        pageWidthPt = flattened.width * POINTS_PER_INCH / level.targetDpi,
                        pageHeightPt = flattened.height * POINTS_PER_INCH / level.targetDpi,
                        jpegQuality = level.jpegQuality,
                    )
                } finally {
                    opaque?.let { if (!it.isRecycled) it.recycle() }
                    if (!rendered.isRecycled) rendered.recycle()
                }
                onProgress(index + 1, pageCount)
            }
            return pageCount
        } finally {
            closeQuietly(source)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 2. PDF 解密去密码
    // ---------------------------------------------------------------------------------------------

    /**
     * 使用原密码打开加密 PDF，移除全部安全设置并输出无密码 PDF。
     *
     * @throws IOException 密码错误时抛出带中文提示的异常；文件损坏或输出失败同样抛出 [IOException]。
     */
    suspend fun decryptPdfUri(
        uri: Uri,
        password: String,
        outputFile: File,
    ): File = withContext(Dispatchers.IO) {
        ensurePdfBoxReady()
        val target = outputFile.absoluteFile
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("无法打开所选 PDF 文件")
        val document = try {
            input.use { stream -> PDDocument.load(stream, password) }
        } catch (e: InvalidPasswordException) {
            throw IOException("密码错误，请核对原 PDF 密码后重试", e)
        } catch (e: IOException) {
            throw IOException("无法读取该 PDF，文件可能已损坏或格式不受支持", e)
        }
        try {
            document.isAllSecurityToBeRemoved = true
            saveDocumentAtomically(document, target)
        } finally {
            closeQuietly(document)
        }
        if (target.length() <= 0L) throw IOException("解密结果为空，请重试")
        target
    }

    // ---------------------------------------------------------------------------------------------
    // 3. 添加页码与文字水印
    // ---------------------------------------------------------------------------------------------

    /**
     * 在已有 PDF 上叠加页码和/或文字水印，并原子写入 [outputFile]。
     *
     * 处理策略：
     * - 仅添加页码：直接以 `AppendMode.APPEND` 无损叠加，使用 [PDType1Font.HELVETICA]；
     * - 启用文字水印：逐页渲染为白底位图，用 Android Canvas 绘制中文水印（彻底避免 Type1 字体
     *   不支持中文导致的乱码或异常），重建 PDF 后再叠加矢量页码；
     * - 两者都未启用：直接复制原 PDF，避免无意义重编码。
     *
     * [pageNumberFormat] 支持 1 个或 2 个 `%d` 占位符：`"%d / %d"` 生成 `1 / 10`，
     * `"- %d -"` 生成 `- 1 -`；非法格式自动回退为 `"%d / %d"`。格式仅允许 ASCII 可打印字符。
     *
     * @param watermark 为 null、`enabled=false` 或文案空白时不绘制水印。
     * @throws IOException 输入已加密、页面渲染失败或输出写入失败。
     */
    suspend fun addPageNumbersAndWatermark(
        uri: Uri,
        outputFile: File,
        addPageNumbers: Boolean,
        pageNumberFormat: String = "%d / %d",
        watermark: WatermarkConfig? = null,
    ): File = withContext(Dispatchers.IO) {
        ensurePdfBoxReady()
        val target = outputFile.absoluteFile
        val effectiveWatermark = watermark?.takeIf { it.enabled && it.text.isNotBlank() }

        if (!addPageNumbers && effectiveWatermark == null) {
            copyUriAtomically(uri, target)
            return@withContext target
        }

        // 仅页码：无损追加内容流，不重新渲染页面。
        if (effectiveWatermark == null) {
            val document = loadDocumentForOverlay(uri)
            try {
                if (document.numberOfPages <= 0) throw IOException("该 PDF 不包含可处理的页面")
                appendPageNumbers(document, pageNumberFormat)
                saveDocumentAtomically(document, target)
            } finally {
                closeQuietly(document)
            }
            if (target.length() <= 0L) throw IOException("处理结果为空，请重试")
            return@withContext target
        }

        // 含文字水印：逐页 Canvas 绘制，保证中文 100% 清晰显示不乱码。
        val inputPdf = copyUriToTempPdf(uri)
        try {
            val built = try {
                buildWatermarkedDocument(
                    inputPdf = inputPdf,
                    watermark = effectiveWatermark,
                    useSystemRenderer = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidPasswordException) {
                throw encryptedPdfException(e, "添加页码和水印")
            } catch (e: Exception) {
                Log.w(TAG, "系统 PdfRenderer 水印渲染失败，回退到 PDFBox 渲染", e)
                try {
                    buildWatermarkedDocument(
                        inputPdf = inputPdf,
                        watermark = effectiveWatermark,
                        useSystemRenderer = false,
                    )
                } catch (fallback: CancellationException) {
                    throw fallback
                } catch (fallback: InvalidPasswordException) {
                    throw encryptedPdfException(fallback, "添加页码和水印")
                } catch (fallback: Exception) {
                    throw IOException(
                        "添加页码或水印失败：${fallback.readableMessage("无法读取或渲染该 PDF")}",
                        fallback,
                    )
                }
            }

            val (document, _) = built
            try {
                if (document.numberOfPages <= 0) throw IOException("该 PDF 不包含可处理的页面")
                if (addPageNumbers) appendPageNumbers(document, pageNumberFormat)
                saveDocumentAtomically(document, target)
            } finally {
                closeQuietly(document)
            }
        } finally {
            deleteQuietly(inputPdf)
        }
        if (target.length() <= 0L) throw IOException("处理结果为空，请重试")
        target
    }

    private suspend fun buildWatermarkedDocument(
        inputPdf: File,
        watermark: WatermarkConfig,
        useSystemRenderer: Boolean,
    ): Pair<PDDocument, Int> {
        val document = PDDocument()
        try {
            val pageCount = if (useSystemRenderer) {
                appendWatermarkedPagesWithAndroid(inputPdf, document, watermark)
            } else {
                appendWatermarkedPagesWithPdfBox(inputPdf, document, watermark)
            }
            return document to pageCount
        } catch (t: Throwable) {
            closeQuietly(document)
            throw t
        }
    }

    private suspend fun appendWatermarkedPagesWithAndroid(
        inputPdf: File,
        document: PDDocument,
        watermark: WatermarkConfig,
    ): Int {
        val descriptor = ParcelFileDescriptor.open(inputPdf, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val renderer = AndroidPdfRenderer(descriptor)
            try {
                val pageCount = renderer.pageCount
                if (pageCount <= 0) return 0
                val scale = WATERMARK_RENDER_DPI / POINTS_PER_INCH
                for (index in 0 until pageCount) {
                    currentCoroutineContext().ensureActive()
                    val page = renderer.openPage(index)
                    try {
                        val width = ceil(page.width * scale).toInt().coerceAtLeast(1)
                        val height = ceil(page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(
                                bitmap,
                                null,
                                null,
                                AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                            )
                            drawWatermark(bitmap, watermark)
                            appendBitmapPage(
                                document = document,
                                bitmap = bitmap,
                                pageWidthPt = width * POINTS_PER_INCH / WATERMARK_RENDER_DPI,
                                pageHeightPt = height * POINTS_PER_INCH / WATERMARK_RENDER_DPI,
                                jpegQuality = WATERMARK_JPEG_QUALITY,
                            )
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    } finally {
                        closeQuietly(page)
                    }
                }
                return pageCount
            } finally {
                closeQuietly(renderer)
            }
        } finally {
            closeQuietly(descriptor)
        }
    }

    private suspend fun appendWatermarkedPagesWithPdfBox(
        inputPdf: File,
        document: PDDocument,
        watermark: WatermarkConfig,
    ): Int {
        val source = loadPdfBoxDocument(inputPdf)
        try {
            val renderer = PdfBoxRenderer(source)
            val pageCount = source.numberOfPages
            if (pageCount <= 0) return 0
            for (index in 0 until pageCount) {
                currentCoroutineContext().ensureActive()
                val rendered = renderer.renderImageWithDPI(index, WATERMARK_RENDER_DPI)
                var opaque: Bitmap? = null
                try {
                    if (rendered.width <= 0 || rendered.height <= 0) {
                        throw IOException("第 ${index + 1} 页渲染尺寸无效")
                    }
                    val flattened = Bitmap.createBitmap(
                        rendered.width,
                        rendered.height,
                        Bitmap.Config.ARGB_8888,
                    )
                    opaque = flattened
                    val canvas = Canvas(flattened)
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(rendered, 0f, 0f, null)
                    drawWatermark(flattened, watermark)
                    appendBitmapPage(
                        document = document,
                        bitmap = flattened,
                        pageWidthPt = flattened.width * POINTS_PER_INCH / WATERMARK_RENDER_DPI,
                        pageHeightPt = flattened.height * POINTS_PER_INCH / WATERMARK_RENDER_DPI,
                        jpegQuality = WATERMARK_JPEG_QUALITY,
                    )
                } finally {
                    opaque?.let { if (!it.isRecycled) it.recycle() }
                    if (!rendered.isRecycled) rendered.recycle()
                }
            }
            return pageCount
        } finally {
            closeQuietly(source)
        }
    }

    /**
     * 在已有页面内容之上追加居中底部页码。
     *
     * 针对页面 `/Rotate`（0/90/180/270）换算文字矩阵，使页码在旋转后的可视页面中始终
     * 位于底部正中且保持正立；坐标以 CropBox 左下角为基准。
     */
    private fun appendPageNumbers(document: PDDocument, pageNumberFormat: String) {
        val totalPages = document.numberOfPages
        if (totalPages <= 0) return
        val font = PDType1Font.HELVETICA
        for (index in 0 until totalPages) {
            val page = document.getPage(index)
            val label = formatPageNumber(pageNumberFormat, index + 1, totalPages)
            val box = page.cropBox ?: page.mediaBox
            val pageWidth = box.width
            val pageHeight = box.height
            if (pageWidth <= 0f || pageHeight <= 0f) continue

            val rotation = normalizeRotation(page.rotation)
            val quarterTurn = rotation == 90 || rotation == 270
            val visibleWidth = if (quarterTurn) pageHeight else pageWidth
            val visibleHeight = if (quarterTurn) pageWidth else pageHeight
            if (visibleWidth <= 0f || visibleHeight <= 0f) continue

            val fontSize = (min(visibleWidth, visibleHeight) * 0.016f).coerceIn(7f, 12f)
            val bottomMargin = min(visibleHeight * 0.08f, fontSize * 1.9f).coerceAtLeast(6f)
            val textWidth = font.getStringWidth(label) / 1000f * fontSize

            // 先求可视坐标中的基线起点，再根据旋转角度映射回未旋转的 PDF 用户空间。
            val startX: Float
            val startY: Float
            when (rotation) {
                0 -> {
                    startX = (pageWidth - textWidth) / 2f
                    startY = bottomMargin
                }
                90 -> {
                    startX = pageWidth - bottomMargin
                    startY = (pageHeight - textWidth) / 2f
                }
                180 -> {
                    startX = (pageWidth + textWidth) / 2f
                    startY = pageHeight - bottomMargin
                }
                else -> {
                    startX = bottomMargin
                    startY = (pageHeight + textWidth) / 2f
                }
            }

            val contentStream = PDPageContentStream(
                document,
                page,
                AppendMode.APPEND,
                true,
                true,
            )
            try {
                contentStream.beginText()
                try {
                    contentStream.setFont(font, fontSize)
                    contentStream.setNonStrokingColor(0.32f, 0.32f, 0.32f)
                    contentStream.setTextMatrix(
                        Matrix.getRotateInstance(
                            Math.toRadians(rotation.toDouble()).toFloat(),
                            box.lowerLeftX + startX,
                            box.lowerLeftY + startY,
                        ),
                    )
                    contentStream.showText(label)
                } finally {
                    contentStream.endText()
                }
            } finally {
                contentStream.close()
            }
        }
    }

    private fun normalizeRotation(rawRotation: Int): Int {
        val normalized = ((rawRotation % 360) + 360) % 360
        return when (normalized) {
            90, 180, 270 -> normalized
            else -> 0
        }
    }

    /** 把页码模板安全地格式化为纯 ASCII 标签；非法模板回退为默认的 `1 / 10` 样式。 */
    private fun formatPageNumber(template: String, page: Int, total: Int): String {
        val placeholderCount = "%d".toRegex().findAll(template).count()
        val valid = template.length in 1..32 &&
            template.all { it.code in 0x20..0x7E } &&
            placeholderCount in 1..2 &&
            template.count { it == '%' } == placeholderCount
        val safeTemplate = if (valid) template else DEFAULT_PAGE_NUMBER_FORMAT
        val safeCount = "%d".toRegex().findAll(safeTemplate).count()
        return if (safeCount == 1) {
            String.format(Locale.US, safeTemplate, page)
        } else {
            String.format(Locale.US, safeTemplate, page, total)
        }
    }

    /**
     * 使用 Android Canvas 在页面位图上绘制清晰中文水印。
     *
     * `alpha` 与 `colorArgb` 自带 alpha 相乘；字号按位图宽度相对 595pt 参考页等比缩放；
     * 平铺步长设置下限，保证任何尺寸页面上的绘制次数有界。
     */
    private fun drawWatermark(bitmap: Bitmap, config: WatermarkConfig) {
        val text = config.text.trim()
        if (text.isEmpty() || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return

        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        val density = (width / REFERENCE_PAGE_WIDTH_PT).coerceAtLeast(0.5f)
        val requestedSize = config.textSizeSp.takeIf { it.isFinite() && it > 0f } ?: 22f
        val textSizePx = max(10f, requestedSize * density)
        val colorAlpha = Color.alpha(config.colorArgb) / 255f
        val configuredAlpha = config.alpha.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.25f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = textSizePx
            color = config.colorArgb
            // 必须在 color 赋值之后设置 alpha，否则会被颜色自带 alpha 覆盖。
            alpha = (colorAlpha * configuredAlpha * 255f).roundToInt().coerceIn(0, 255)
        }
        if (paint.alpha <= 0) return

        val textWidth = paint.measureText(text)
        if (!textWidth.isFinite() || textWidth <= 0f) return
        val metrics = paint.fontMetrics
        val textHeight = (metrics.descent - metrics.ascent).coerceAtLeast(1f)
        val baselineOffset = -(metrics.ascent + metrics.descent) / 2f
        val angle = if (config.angleDeg.isFinite()) config.angleDeg else -30f

        val canvas = Canvas(bitmap)
        canvas.save()
        try {
            canvas.rotate(angle, width / 2f, height / 2f)
            if (config.tile) {
                val diagonal = hypot(width, height)
                val stepX = max(textWidth + textHeight * 2.5f, width / 4.5f)
                val stepY = max(textHeight * 4.5f, height / 7f)
                val centerX = width / 2f
                val centerY = height / 2f
                var y = centerY - diagonal
                while (y <= centerY + diagonal) {
                    var x = centerX - diagonal
                    while (x <= centerX + diagonal) {
                        canvas.drawText(text, x, y + baselineOffset, paint)
                        x += stepX
                    }
                    y += stepY
                }
            } else {
                canvas.drawText(
                    text,
                    width / 2f - textWidth / 2f,
                    height / 2f + baselineOffset,
                    paint,
                )
            }
        } finally {
            canvas.restore()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // PDF 页面构建 / 文档加载
    // ---------------------------------------------------------------------------------------------

    /** 将一个页面位图以 JPEG 嵌入新建页面，页面尺寸保持与原 DPI 对应的物理尺寸一致。 */
    private fun appendBitmapPage(
        document: PDDocument,
        bitmap: Bitmap,
        pageWidthPt: Float,
        pageHeightPt: Float,
        jpegQuality: Float,
    ) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw IOException("页面位图无效")
        }
        if (pageWidthPt <= 0f || pageHeightPt <= 0f || !pageWidthPt.isFinite() || !pageHeightPt.isFinite()) {
            throw IOException("页面尺寸无效")
        }
        val page = PDPage(PDRectangle(pageWidthPt, pageHeightPt))
        val image = JPEGFactory.createFromImage(
            document,
            bitmap,
            jpegQuality.coerceIn(0.05f, 1f),
        )
        val contentStream = PDPageContentStream(document, page)
        try {
            contentStream.drawImage(image, 0f, 0f, pageWidthPt, pageHeightPt)
        } finally {
            contentStream.close()
        }
        document.addPage(page)
    }

    private fun loadPdfBoxDocument(file: File): PDDocument = try {
        PDDocument.load(file)
    } catch (e: InvalidPasswordException) {
        throw e
    } catch (e: IOException) {
        throw IOException("无法读取 PDF 文件，可能已损坏或格式不受支持", e)
    }

    private fun loadDocumentForOverlay(uri: Uri): PDDocument {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("无法打开所选 PDF 文件")
        return input.use { stream ->
            try {
                PDDocument.load(stream)
            } catch (e: InvalidPasswordException) {
                throw encryptedPdfException(e, "添加页码和水印")
            } catch (e: IOException) {
                throw IOException("无法读取该 PDF，文件可能已损坏或格式不受支持", e)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 输入复制 / 原子保存 / 资源与 PDFBox 初始化
    // ---------------------------------------------------------------------------------------------

    /** 将 [uri] 内容完整复制到缓存目录的临时 PDF；调用方负责删除。 */
    private fun copyUriToTempPdf(uri: Uri): File {
        val cacheDir = appContext.cacheDir
        if (!cacheDir.exists() && !cacheDir.mkdirs() && !cacheDir.isDirectory) {
            throw IOException("无法创建应用缓存目录")
        }
        val temp = File.createTempFile("omniscan_advanced_in_", ".pdf", cacheDir)
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("无法打开所选 PDF 文件")
            input.use { source ->
                FileOutputStream(temp).use { output -> source.copyTo(output) }
            }
            if (temp.length() <= 0L) throw IOException("所选 PDF 文件为空")
            return temp
        } catch (t: Throwable) {
            deleteQuietly(temp)
            throw t
        }
    }

    /** 不解析 PDF，直接原子复制到目标文件（用于未启用任何处理的透传场景）。 */
    private fun copyUriAtomically(uri: Uri, outputFile: File) {
        val target = prepareTargetFile(outputFile)
        val temp = createTempInTargetDir(target)
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("无法打开所选 PDF 文件")
            input.use { source ->
                FileOutputStream(temp).use { output -> source.copyTo(output) }
            }
            if (temp.length() <= 0L) throw IOException("所选 PDF 文件为空")
            moveReplacing(temp, target)
            if (target.length() <= 0L) throw IOException("复制结果为空，请重试")
        } finally {
            deleteQuietly(temp)
        }
    }

    /** 先保存到同目录临时文件，再原子替换 [outputFile]；失败不会留下半截产物。 */
    private fun saveDocumentAtomically(document: PDDocument, outputFile: File) {
        val target = prepareTargetFile(outputFile)
        val temp = createTempInTargetDir(target)
        try {
            document.save(temp)
            if (temp.length() <= 0L) throw IOException("生成的 PDF 为空")
            moveReplacing(temp, target)
        } finally {
            deleteQuietly(temp)
        }
    }

    private fun prepareTargetFile(outputFile: File): File {
        val target = outputFile.absoluteFile
        if (target.isDirectory) throw IOException("输出路径是目录: ${target.absolutePath}")
        val parent = target.parentFile
            ?: throw IOException("无效的输出路径: ${target.absolutePath}")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("无法创建输出目录: ${parent.absolutePath}")
        }
        if (!parent.isDirectory) throw IOException("输出目录不可用: ${parent.absolutePath}")
        return target
    }

    private fun createTempInTargetDir(target: File): File = try {
        File.createTempFile("omniscan_advanced_out_", ".tmp", target.parentFile)
    } catch (e: IOException) {
        throw IOException("无法在输出目录创建临时文件", e)
    }

    private fun moveReplacing(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** pdfbox-android 在使用字体/资源前需要初始化一次（幂等，线程安全）。 */
    private fun ensurePdfBoxReady() {
        if (pdfBoxInitialized) return
        synchronized(pdfBoxInitLock) {
            if (pdfBoxInitialized) return
            try {
                PDFBoxResourceLoader.init(appContext)
            } catch (e: Exception) {
                Log.w(TAG, "PDFBoxResourceLoader 初始化失败", e)
            }
            pdfBoxInitialized = true
        }
    }

    private fun encryptedPdfException(cause: Throwable, action: String): IOException =
        IOException("该 PDF 已加密，请先使用「PDF 解密去密码」移除密码后再$action", cause)

    private fun Throwable.readableMessage(fallback: String): String =
        message?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

    private fun deleteQuietly(file: File) {
        try {
            if (file.exists()) file.delete()
        } catch (e: Exception) {
            Log.w(TAG, "清理临时文件失败: ${file.absolutePath}", e)
        }
    }

    private fun closeQuietly(closeable: AutoCloseable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (e: Exception) {
            Log.w(TAG, "关闭资源失败", e)
        }
    }

    private companion object {
        private const val TAG = "PdfAdvancedEngine"
        private const val POINTS_PER_INCH = 72f
        private const val REFERENCE_PAGE_WIDTH_PT = 595f
        private const val DEFAULT_PAGE_NUMBER_FORMAT = "%d / %d"

        /** 含中文水印时逐页渲染所用 DPI：兼顾水印清晰度与单页内存占用。 */
        private const val WATERMARK_RENDER_DPI = 180f
        private const val WATERMARK_JPEG_QUALITY = 0.92f

        @Volatile
        private var pdfBoxInitialized = false
        private val pdfBoxInitLock = Any()
    }
}

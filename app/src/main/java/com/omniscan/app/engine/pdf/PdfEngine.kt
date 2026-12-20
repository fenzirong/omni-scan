package com.omniscan.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer as AndroidPdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.omniscan.app.data.model.ExportOptions
import com.omniscan.app.data.model.PdfPageSize
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.model.WatermarkConfig
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.font.Standard14Fonts
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.rendering.PDFRenderer as PdfBoxRenderer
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
 * OmniScan PDF 输出引擎。
 *
 * 所有公开方法均为 `suspend`，并统一切换到 [Dispatchers.IO] 执行；调用方可在主线程安全调用。
 * 文档处理使用 pdfbox-android（`com.tom_roush.pdfbox.*`），页面渲染优先使用系统
 * [android.graphics.pdf.PdfRenderer]（中文嵌字准确、速度快），失败时自动回退到 PDFBox 渲染器。
 *
 * 资源约定：
 * - 每个 [PDDocument]、内容流、输入流都在 `finally` 中关闭；
 * - 每页解码出的 [Bitmap] 在写入图像后立即 `recycle()`，避免多页导出时 OOM；
 * - 输出文件先写入同目录临时文件，成功后再原子替换目标文件，失败不会留下半截产物。
 */
class PdfEngine(private val context: Context) {

    private val appContext: Context = context.applicationContext

    // ---------------------------------------------------------------------------------------------
    // 1. 图片页导出 PDF
    // ---------------------------------------------------------------------------------------------

    /**
     * 将扫描页按顺序导出为 PDF。
     *
     * @param pages 页面列表；为空时抛出 [IllegalArgumentException]。
     * @param outputFile 输出文件；父目录不存在时自动创建。
     * @param options 页面尺寸、留白、JPEG 质量、水印、不可见 OCR 文本层、密码保护等选项。
     * @return 写入完成的 [outputFile]。
     */
    suspend fun exportPagesToPdf(
        pages: List<ScanPage>,
        outputFile: File,
        options: ExportOptions = ExportOptions(),
    ): File = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) throw IllegalArgumentException("没有可导出的页面")
        ensurePdfBoxReady()

        val jpegQuality = options.jpegQuality.coerceIn(1, 100) / 100f
        val marginPt = if (options.marginPt.isFinite()) options.marginPt.coerceAtLeast(0f) else 0f
        val watermark = options.watermark?.takeIf { it.enabled && it.text.isNotBlank() }
        val password = options.password?.takeIf { it.isNotBlank() }

        val document = PDDocument()
        try {
            for ((index, scanPage) in pages.withIndex()) {
                currentCoroutineContext().ensureActive()

                // 解码失败/文件缺失时内部回退 originalImagePath；两者都不可用才抛出 IOException。
                val decoded = decodeScanPageBitmap(scanPage, index)
                var bitmap: Bitmap = decoded
                try {
                    // 水印需要可变位图；透明图/不可变图会先铺白底复制一份，原图由调用方回收。
                    val prepared = prepareBitmapForExport(decoded, needsWatermark = watermark != null)
                    if (prepared !== decoded) {
                        decoded.recycle()
                        bitmap = prepared
                    }
                    if (watermark != null) {
                        drawWatermark(bitmap, watermark)
                    }

                    val (pdfPage, imageRect) = createImagePage(
                        document = document,
                        bitmap = bitmap,
                        pageSize = options.pageSize,
                        marginPt = marginPt,
                        jpegQuality = jpegQuality,
                    )
                    document.addPage(pdfPage)

                    if (options.embedOcrText && scanPage.ocrText.isNotBlank()) {
                        // 内部整体 try-catch：文本层写入失败绝不影响图片页导出。
                        appendInvisibleOcrText(document, pdfPage, scanPage.ocrText, imageRect)
                    }
                } finally {
                    // PDImageXObject 已完成 JPEG 编码，位图像素不再需要，逐页立即释放。
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }

            if (password != null) {
                protectDocument(document, password)
            }
            saveDocument(document, outputFile)
        } finally {
            closeQuietly(document)
        }
        outputFile
    }

    // ---------------------------------------------------------------------------------------------
    // 2. 合并多个 PDF
    // ---------------------------------------------------------------------------------------------

    /**
     * 将多个 PDF [Uri] 按顺序合并为一个 PDF。
     *
     * 通过逐页 [PDDocument.importPage] 导入：每个来源文档读入内存后即可关闭输入流，
     * 不依赖 `PDFMergerUtility` 对 InputStream 生命周期的要求，也便于逐页响应协程取消。
     *
     * @param password 非空时对合并结果启用 128 位密码保护；空或 null 表示不加密。
     */
    suspend fun mergePdfUris(
        uris: List<Uri>,
        outputFile: File,
        password: String? = null,
    ): File = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) throw IllegalArgumentException("没有可合并的 PDF 文件")
        ensurePdfBoxReady()

        val merged = PDDocument()
        try {
            for ((sourceIndex, uri) in uris.withIndex()) {
                currentCoroutineContext().ensureActive()
                val source = openDocument(uri)
                try {
                    val pageCount = source.numberOfPages
                    if (pageCount == 0) {
                        Log.w(TAG, "跳过不含页面的 PDF（第 ${sourceIndex + 1} 个）: $uri")
                        continue
                    }
                    for (pageIndex in 0 until pageCount) {
                        currentCoroutineContext().ensureActive()
                        merged.importPage(source.getPage(pageIndex))
                    }
                } finally {
                    closeQuietly(source)
                }
            }

            if (merged.numberOfPages == 0) throw IOException("所选 PDF 均不包含页面")

            val effectivePassword = password?.takeIf { it.isNotBlank() }
            if (effectivePassword != null) {
                protectDocument(merged, effectivePassword)
            }
            saveDocument(merged, outputFile)
        } finally {
            closeQuietly(merged)
        }
        outputFile
    }

    // ---------------------------------------------------------------------------------------------
    // 3. 拆分 PDF（提取指定页）
    // ---------------------------------------------------------------------------------------------

    /**
     * 从给定 PDF 中按 1-based 页码提取页面生成新 PDF。
     *
     * [pageRanges] 中的越界页码自动过滤，重复页码去重并按升序输出；
     * 没有任何有效页码时抛出 [IllegalArgumentException]。
     */
    suspend fun splitPdfUri(
        uri: Uri,
        pageRanges: List<Int>,
        outputFile: File,
    ): File = withContext(Dispatchers.IO) {
        ensurePdfBoxReady()
        val source = openDocument(uri)
        try {
            val pageCount = source.numberOfPages
            val selectedPages = pageRanges
                .asSequence()
                .filter { it in 1..pageCount }
                .distinct()
                .sorted()
                .toList()
            if (selectedPages.isEmpty()) {
                throw IllegalArgumentException("没有有效的页码（PDF 共 $pageCount 页）")
            }

            val target = PDDocument()
            try {
                for (pageNumber in selectedPages) {
                    currentCoroutineContext().ensureActive()
                    target.importPage(source.getPage(pageNumber - 1))
                }
                saveDocument(target, outputFile)
            } finally {
                closeQuietly(target)
            }
        } finally {
            closeQuietly(source)
        }
        outputFile
    }

    // ---------------------------------------------------------------------------------------------
    // 4. 已有 PDF 加密
    // ---------------------------------------------------------------------------------------------

    /**
     * 为已有 PDF 添加 128 位用户密码保护并输出到 [outputFile]。
     *
     * @param userPassword 不能为空白，否则抛出 [IllegalArgumentException]。
     */
    suspend fun encryptPdfUri(
        uri: Uri,
        userPassword: String,
        outputFile: File,
    ): File = withContext(Dispatchers.IO) {
        if (userPassword.isBlank()) throw IllegalArgumentException("加密密码不能为空")
        ensurePdfBoxReady()

        val document = openDocument(uri)
        try {
            protectDocument(document, userPassword)
            saveDocument(document, outputFile)
        } finally {
            closeQuietly(document)
        }
        outputFile
    }

    // ---------------------------------------------------------------------------------------------
    // 5. 读取总页数
    // ---------------------------------------------------------------------------------------------

    /** 快速读取给定 PDF 的总页数（用于拆分界面展示），在 IO 线程执行。 */
    suspend fun getPdfPageCount(uri: Uri): Int = withContext(Dispatchers.IO) {
        ensurePdfBoxReady()
        val document = openDocument(uri)
        try {
            document.numberOfPages
        } finally {
            closeQuietly(document)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 6. 渲染 PDF 为 JPEG 位图文件
    // ---------------------------------------------------------------------------------------------

    /**
     * 将 PDF 渲染为白底高质量 JPEG 文件列表。
     *
     * 优先使用系统 [android.graphics.pdf.PdfRenderer]，若其无法打开/渲染（例如个别 PDF 特性不受支持），
     * 自动清理已写出的文件并回退到 PDFBox [PdfBoxRenderer]。输出文件名为 `page_001.jpg`、`page_002.jpg` …
     *
     * @param outputDir 输出目录，不存在时自动创建。
     * @param maxPages 最多渲染的页数，从第 1 页开始；`<= 0` 时直接返回空列表。
     * @param dpi 渲染分辨率，非法值回退 150，范围收拢到 24..600。
     * @return 按页序排列的 JPEG 文件列表。
     */
    suspend fun renderPdfToBitmaps(
        uri: Uri,
        outputDir: File,
        maxPages: Int = 50,
        dpi: Float = 150f,
    ): List<File> = withContext(Dispatchers.IO) {
        if (maxPages <= 0) return@withContext emptyList()
        ensurePdfBoxReady()
        prepareOutputDirectory(outputDir)

        val safeDpi = if (dpi.isFinite() && dpi > 0f) {
            dpi.coerceIn(MIN_RENDER_DPI, MAX_RENDER_DPI)
        } else {
            DEFAULT_RENDER_DPI
        }

        // 系统 PdfRenderer 需要可 seek 的 FileDescriptor，统一复制到私有缓存临时文件，
        // 同时也为 PDFBox 回退路径提供稳定输入（对 file:// / content:// / 网盘 Provider 均可用）。
        val tempPdf = copyUriToTempPdf(uri)
        try {
            val produced = ArrayList<File>()
            try {
                try {
                    renderWithAndroidRenderer(tempPdf, outputDir, maxPages, safeDpi, produced)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "系统 PdfRenderer 渲染失败，回退到 PDFBox 渲染", e)
                    deleteFiles(produced)
                    produced.clear()
                    renderWithPdfBox(tempPdf, outputDir, maxPages, safeDpi, produced)
                }
                produced.toList()
            } catch (t: Throwable) {
                // 包含取消与回退二次失败：清理本次已生成的文件后再抛出。
                deleteFiles(produced)
                throw t
            }
        } finally {
            if (tempPdf.exists()) tempPdf.delete()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 导出：位图解码 / 水印 / 页面尺寸 / OCR 文本层
    // ---------------------------------------------------------------------------------------------

    /** 优先读取 processedImagePath；缺失或解码失败时回退 originalImagePath。 */
    private fun decodeScanPageBitmap(scanPage: ScanPage, index: Int): Bitmap {
        val candidates = listOf(scanPage.processedImagePath, scanPage.originalImagePath)
            .filter { it.isNotBlank() }
            .distinct()

        val decodeOptions = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            // 允许原地叠加水印，避免再分配一整张 ARGB_8888 副本。
            inMutable = true
        }

        var lastError: Throwable? = null
        for (path in candidates) {
            try {
                if (!File(path).isFile) continue
                val bitmap = BitmapFactory.decodeFile(path, decodeOptions)
                if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) return bitmap
                lastError = IOException("BitmapFactory.decodeFile 返回 null")
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "读取第 ${index + 1} 页图片失败，尝试下一个候选路径: $path", e)
            }
        }
        throw IOException("无法读取第 ${index + 1} 页图片（处理后与原图均不可用）", lastError)
    }

    /**
     * 为 JPEG 编码/水印准备位图：
     * - 常规不透明且可变的位图直接复用，零额外分配；
     * - 需要叠加水印但位图不可变，或图片带透明通道（直接转 JPEG 会变黑）时，铺白底复制一份。
     */
    private fun prepareBitmapForExport(source: Bitmap, needsWatermark: Boolean): Bitmap {
        val hasTransparency = source.hasAlpha() && source.config != Bitmap.Config.RGB_565
        val canReuseInPlace = source.isMutable && !hasTransparency &&
            (source.config == Bitmap.Config.ARGB_8888 || source.config == Bitmap.Config.RGB_565)
        if (canReuseInPlace) return source
        if (!needsWatermark && !hasTransparency) return source

        val copy = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(copy)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        return copy
    }

    /**
     * 轻量水印绘制 helper（不依赖 PageComposer，避免循环依赖）。
     *
     * - `alpha` 与 `colorArgb` 自带的 alpha 相乘后作为最终透明度；
     * - `textSizeSp` 以 72dpi 的 A4 宽度(595pt)为参考，按当前位图宽度等比缩放，保证不同分辨率下水印占比一致；
     * - `tile=true` 时在旋转后的坐标系内平铺，步长设置了下限，绘制次数有界；
     * - `angleDeg` 直接交给 [Canvas.rotate]（负值向上倾斜）。
     */
    private fun drawWatermark(bitmap: Bitmap, config: WatermarkConfig) {
        val text = config.text
        if (text.isBlank() || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return

        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()

        val density = (width / REFERENCE_PAGE_WIDTH_PT).coerceAtLeast(0.5f)
        val requestedSize = config.textSizeSp.takeIf { it.isFinite() && it > 0f } ?: 18f
        val textSizePx = max(8f, requestedSize * density)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = textSizePx
            color = config.colorArgb
            val colorAlpha = Color.alpha(config.colorArgb) / 255f
            val configuredAlpha = if (config.alpha.isFinite()) config.alpha.coerceIn(0f, 1f) else 0.25f
            // 注意：必须在上面的 color 赋值之后再设置 alpha。
            alpha = (colorAlpha * configuredAlpha * 255f).roundToInt().coerceIn(0, 255)
        }
        if (paint.alpha <= 0) return

        val textWidth = paint.measureText(text)
        if (!textWidth.isFinite() || textWidth <= 0f) return
        val metrics = paint.fontMetrics
        val textHeight = (metrics.descent - metrics.ascent).coerceAtLeast(1f)
        val baselineOffset = -(metrics.ascent + metrics.descent) / 2f
        val angle = if (config.angleDeg.isFinite()) config.angleDeg else 0f

        val canvas = Canvas(bitmap)
        canvas.save()
        try {
            canvas.rotate(angle, width / 2f, height / 2f)
            if (config.tile) {
                val diagonal = hypot(width, height)
                // 步长下限保证超大位图/极短文本时绘制次数仍然有界，同时保持视觉密度。
                val stepX = max(textWidth + textHeight * 2f, width / 5f)
                val stepY = max(textHeight * 4f, height / 8f)
                val startX = width / 2f - diagonal
                val endX = width / 2f + diagonal
                val startY = height / 2f - diagonal
                val endY = height / 2f + diagonal

                var y = startY
                while (y <= endY) {
                    var x = startX
                    while (x <= endX) {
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

    /**
     * 按 [PdfPageSize] 创建页面并用 JPEGFactory 嵌入图片，返回页面与图片在页面上的绘制矩形。
     *
     * - `A4` / `LETTER`：固定页面尺寸，扣除 [marginPt] 留白后等比缩放图片并居中；
     * - `FIT_IMAGE`：页面严格取图片宽高比（1px = 1pt），忽略页边距；超过 14400pt 时等比缩小到 PDF 安全边长。
     */
    private fun createImagePage(
        document: PDDocument,
        bitmap: Bitmap,
        pageSize: PdfPageSize,
        marginPt: Float,
        jpegQuality: Float,
    ): Pair<PDPage, PDRectangle> {
        val imageWidth = bitmap.width.toFloat()
        val imageHeight = bitmap.height.toFloat()
        if (imageWidth <= 0f || imageHeight <= 0f) throw IOException("图片尺寸无效")

        val pageWidth: Float
        val pageHeight: Float
        val drawX: Float
        val drawY: Float
        val drawWidth: Float
        val drawHeight: Float

        if (pageSize == PdfPageSize.FIT_IMAGE) {
            val maxSide = max(imageWidth, imageHeight)
            val shrink = if (maxSide > MAX_FIT_PAGE_SIDE_PT) MAX_FIT_PAGE_SIDE_PT / maxSide else 1f
            pageWidth = imageWidth * shrink
            pageHeight = imageHeight * shrink
            drawX = 0f
            drawY = 0f
            drawWidth = pageWidth
            drawHeight = pageHeight
        } else {
            pageWidth = pageSize.widthPt
            pageHeight = pageSize.heightPt
            // 边距过大时收拢，至少保留 1pt 的内容区域。
            val safeMargin = marginPt.coerceIn(0f, (min(pageWidth, pageHeight) - 1f) / 2f)
            val availableWidth = (pageWidth - safeMargin * 2f).coerceAtLeast(1f)
            val availableHeight = (pageHeight - safeMargin * 2f).coerceAtLeast(1f)
            val scale = min(availableWidth / imageWidth, availableHeight / imageHeight)
            drawWidth = imageWidth * scale
            drawHeight = imageHeight * scale
            drawX = (pageWidth - drawWidth) / 2f
            drawY = (pageHeight - drawHeight) / 2f
        }

        val pdfPage = PDPage(PDRectangle(pageWidth, pageHeight))
        val pdImage = JPEGFactory.createFromImage(document, bitmap, jpegQuality)
        val contentStream = PDPageContentStream(document, pdfPage)
        try {
            contentStream.drawImage(pdImage, drawX, drawY, drawWidth, drawHeight)
        } finally {
            contentStream.close()
        }
        return pdfPage to PDRectangle(drawX, drawY, drawWidth, drawHeight)
    }

    /**
     * 在图片页之上追加不可见 OCR 文本层（渲染模式 3 / NEITHER，可复制、可搜索、不遮挡图片）。
     *
     * PDFBox 内置 Type1 字体无法编码中文等字符，直接写入会抛 IllegalArgumentException 并导致整份导出失败，
     * 因此这里：1) 只保留 ASCII 可打印字符，其余替换为空格；2) 使用 Standard14 Helvetica；
     * 3) 整个操作 try-catch 包裹，任何失败仅记录日志并跳过文本层，绝不影响 PDF 保存。
     */
    private fun appendInvisibleOcrText(
        document: PDDocument,
        page: PDPage,
        rawText: String,
        imageRect: PDRectangle,
    ) {
        try {
            val lines = sanitizeOcrText(rawText)
            if (lines.isEmpty()) return
            val width = imageRect.width
            val height = imageRect.height
            if (width <= 1f || height <= 1f) return

            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            val lineCount = lines.size.toFloat()
            // 最多 8pt；行数很多时按可用高度自动缩小，保证全部文本落在图片区域内。
            val fontSize = min(OCR_FONT_SIZE_PT, height / (lineCount * 1.25f)).coerceAtLeast(0.5f)
            val leading = fontSize * 1.25f

            val contentStream = PDPageContentStream(document, page, AppendMode.APPEND, true, true)
            try {
                contentStream.setRenderingMode(RenderingMode.NEITHER)
                var baselineY = imageRect.upperRightY - fontSize
                for (line in lines) {
                    if (baselineY < imageRect.lowerLeftY) break
                    contentStream.beginText()
                    try {
                        contentStream.setFont(font, fontSize)
                        contentStream.newLineAtOffset(imageRect.lowerLeftX, baselineY)
                        contentStream.showText(line)
                    } finally {
                        // 即使 setFont/showText 抛异常也先闭合 BT…ET，保持内容流语法完整。
                        contentStream.endText()
                    }
                    baselineY -= leading
                }
            } finally {
                closeQuietly(contentStream)
            }
        } catch (e: Exception) {
            // OCR 文本层属于可选增强，字体/编码/内容流任何异常都不得影响图片 PDF 导出。
            Log.w(TAG, "写入不可见 OCR 文本层失败，已跳过", e)
        }
    }

    /**
     * 清洗 OCR 文本：仅保留换行与可打印 ASCII（0x20..0x7E）；
     * 制表符替换为空格，中文等非 ASCII 字符替换为空格以保留原有断词；去除空行并限制规模。
     */
    private fun sanitizeOcrText(rawText: String): List<String> {
        if (rawText.isEmpty()) return emptyList()
        val cleaned = StringBuilder(min(rawText.length, OCR_MAX_CHARS))
        for (ch in rawText) {
            if (cleaned.length >= OCR_MAX_CHARS) break
            when {
                ch == '\n' -> cleaned.append('\n')
                ch == '\r' || ch == '\t' -> cleaned.append(' ')
                ch in ' '..'~' -> cleaned.append(ch)
                else -> cleaned.append(' ')
            }
        }
        return cleaned.toString()
            .split('\n')
            .asSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .take(OCR_MAX_LINES)
            .map { line -> if (line.length > OCR_MAX_LINE_LENGTH) line.substring(0, OCR_MAX_LINE_LENGTH) else line }
            .toList()
    }

    // ---------------------------------------------------------------------------------------------
    // 渲染实现：系统 PdfRenderer 优先，PDFBox 回退
    // ---------------------------------------------------------------------------------------------

    /** 系统原生渲染：速度快、中文嵌字准确；任何失败由调用方回退到 PDFBox。 */
    private suspend fun renderWithAndroidRenderer(
        pdfFile: File,
        outputDir: File,
        maxPages: Int,
        dpi: Float,
        produced: MutableList<File>,
    ) {
        val descriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val renderer = AndroidPdfRenderer(descriptor)
            try {
                val pageCount = minOf(renderer.pageCount, maxPages)
                val scale = dpi / 72f
                for (index in 0 until pageCount) {
                    currentCoroutineContext().ensureActive()
                    val page = renderer.openPage(index)
                    try {
                        val width = ceil(page.width * scale).toInt().coerceAtLeast(1)
                        val height = ceil(page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            // 先铺纯白，再以显示模式渲染，保证输出为白底不透明图像。
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                            val output = File(outputDir, pageFileName(index))
                            produced.add(output)
                            writeJpegAtomically(bitmap, output, RENDER_JPEG_QUALITY)
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    } finally {
                        closeQuietly(page)
                    }
                }
            } finally {
                closeQuietly(renderer)
            }
        } finally {
            closeQuietly(descriptor)
        }
    }

    /** PDFBox 回退渲染：统一铺白底后输出 JPEG，异常时由上层清理本次产物。 */
    private suspend fun renderWithPdfBox(
        pdfFile: File,
        outputDir: File,
        maxPages: Int,
        dpi: Float,
        produced: MutableList<File>,
    ) {
        val document = try {
            PDDocument.load(pdfFile)
        } catch (e: IOException) {
            throw IOException("PDFBox 无法解析该 PDF 文件", e)
        }
        try {
            val renderer = PdfBoxRenderer(document)
            val pageCount = minOf(document.numberOfPages, maxPages)
            for (index in 0 until pageCount) {
                currentCoroutineContext().ensureActive()
                val rendered = renderer.renderImageWithDPI(index, dpi)
                var flattened: Bitmap? = null
                try {
                    val opaque: Bitmap
                    if (rendered.hasAlpha() && rendered.config != Bitmap.Config.RGB_565) {
                        val copy = Bitmap.createBitmap(rendered.width, rendered.height, Bitmap.Config.ARGB_8888)
                        flattened = copy
                        val canvas = Canvas(copy)
                        canvas.drawColor(Color.WHITE)
                        canvas.drawBitmap(rendered, 0f, 0f, null)
                        opaque = copy
                    } else {
                        opaque = rendered
                    }
                    val output = File(outputDir, pageFileName(index))
                    produced.add(output)
                    writeJpegAtomically(opaque, output, RENDER_JPEG_QUALITY)
                } finally {
                    flattened?.let { if (!it.isRecycled) it.recycle() }
                    if (!rendered.isRecycled) rendered.recycle()
                }
            }
        } finally {
            closeQuietly(document)
        }
    }

    private fun pageFileName(index: Int): String =
        String.format(Locale.US, "page_%03d.jpg", index + 1)

    /** 将 [Uri] 内容复制到应用缓存目录的临时 PDF 文件，调用方负责删除。 */
    private fun copyUriToTempPdf(uri: Uri): File {
        val cacheDir = appContext.cacheDir
        if (cacheDir != null && !cacheDir.exists()) cacheDir.mkdirs()
        val temp = File.createTempFile("omniscan_render_", ".pdf", cacheDir)
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("无法打开 PDF 文件: $uri")
            input.use { source ->
                FileOutputStream(temp).use { output -> source.copyTo(output) }
            }
            if (temp.length() <= 0L) throw IOException("PDF 文件为空: $uri")
            return temp
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    private fun prepareOutputDirectory(outputDir: File) {
        if (outputDir.exists()) {
            if (!outputDir.isDirectory) throw IOException("输出路径不是目录: ${outputDir.absolutePath}")
        } else if (!outputDir.mkdirs() && !outputDir.isDirectory) {
            throw IOException("无法创建输出目录: ${outputDir.absolutePath}")
        }
    }

    /** 位图压缩为 JPEG 并原子落盘；失败时不会留下半截文件。 */
    private fun writeJpegAtomically(bitmap: Bitmap, target: File, quality: Int) {
        val parent = target.absoluteFile.parentFile
            ?: throw IOException("无效的输出路径: ${target.absolutePath}")
        val temp = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temp).use { output ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), output)
                output.flush()
                if (!ok) throw IOException("JPEG 编码失败: ${target.name}")
            }
            if (temp.length() <= 0L) throw IOException("JPEG 文件为空: ${target.name}")
            moveReplacing(temp, target)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun deleteFiles(files: Collection<File>) {
        for (file in files) {
            try {
                if (file.exists()) file.delete()
            } catch (e: Exception) {
                Log.w(TAG, "清理渲染输出失败: ${file.absolutePath}", e)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // PDF 文档公共操作：打开 / 加密 / 保存 / PDFBox 初始化
    // ---------------------------------------------------------------------------------------------

    /** 通过 ContentResolver 打开输入流并完整载入为 [PDDocument]；输入流在返回前关闭。 */
    private fun openDocument(uri: Uri, password: String? = null): PDDocument {
        val stream = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("无法打开 PDF 文件: $uri")
        return stream.use { input ->
            try {
                if (password.isNullOrEmpty()) {
                    PDDocument.load(input)
                } else {
                    PDDocument.load(input, password)
                }
            } catch (e: IOException) {
                throw IOException("无法解析 PDF 文件: $uri", e)
            }
        }
    }

    /**
     * 启用 128 位加密保护：用户密码与所有者密码均为 [password]，权限使用 [AccessPermission] 默认值（全部允许）。
     * 调用方需保证 [document] 尚未加密。
     */
    private fun protectDocument(document: PDDocument, password: String) {
        val policy = StandardProtectionPolicy(password, password, AccessPermission())
        policy.setEncryptionKeyLength(128)
        document.protect(policy)
    }

    /** 先保存到同目录临时文件，再原子替换 [outputFile]；父目录不存在时自动创建。 */
    private fun saveDocument(document: PDDocument, outputFile: File) {
        val target = outputFile.absoluteFile
        if (target.isDirectory) throw IOException("输出路径是目录: ${target.absolutePath}")
        val parent = target.parentFile ?: throw IOException("无效的输出路径: ${target.absolutePath}")
        if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw IOException("无法创建输出目录: ${parent.absolutePath}")
        }
        val temp = File(parent, ".${target.name.take(64)}.${System.nanoTime()}.tmp")
        try {
            document.save(temp)
            moveReplacing(temp, target)
        } finally {
            if (temp.exists()) temp.delete()
        }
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

    /** pdfbox-android 在使用内置字体/资源前需要初始化一次（幂等，线程安全）。 */
    private fun ensurePdfBoxReady() {
        if (pdfBoxInitialized) return
        synchronized(pdfBoxInitLock) {
            if (pdfBoxInitialized) return
            try {
                PDFBoxResourceLoader.init(appContext)
            } catch (e: Exception) {
                // 初始化失败不在此处终止：纯图片导出依旧可用，字体相关路径会走各自的降级逻辑。
                Log.w(TAG, "PDFBoxResourceLoader 初始化失败", e)
            }
            pdfBoxInitialized = true
        }
    }

    /** 安静关闭资源，避免 close() 异常掩盖业务异常或中断结果返回。 */
    private fun closeQuietly(closeable: AutoCloseable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (e: Exception) {
            Log.w(TAG, "关闭资源失败", e)
        }
    }

    private companion object {
        private const val TAG = "PdfEngine"

        /** 水印字号参考宽度：A4 宽 595pt。 */
        private const val REFERENCE_PAGE_WIDTH_PT = 595f

        /** PDF 规范建议的页面最大边长（200 英寸）。 */
        private const val MAX_FIT_PAGE_SIDE_PT = 14_400f

        private const val OCR_FONT_SIZE_PT = 8f
        private const val OCR_MAX_LINES = 3000
        private const val OCR_MAX_LINE_LENGTH = 2000
        private const val OCR_MAX_CHARS = 200_000

        private const val DEFAULT_RENDER_DPI = 150f
        private const val MIN_RENDER_DPI = 24f
        private const val MAX_RENDER_DPI = 600f
        private const val RENDER_JPEG_QUALITY = 92

        @Volatile
        private var pdfBoxInitialized = false
        private val pdfBoxInitLock = Any()
    }
}

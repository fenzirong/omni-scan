package com.omniscan.app.engine.office

import com.omniscan.app.data.model.OcrBlock
import com.omniscan.app.data.model.OcrResult
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 零第三方依赖的 Office 导出引擎。
 *
 * - [exportToDocx]：直接生成标准 OOXML 包（UTF-8），可选把扫描图片写入 `word/media/` 并用
 *   DrawingML 嵌入正文；
 * - [extractTableFromOcr]：把 OCR 文本框按垂直中心与列起始位置还原成二维表格；
 * - [exportTableToCsv]：输出带 UTF-8 BOM 的 RFC 4180 CSV，便于 Excel / WPS 正确识别中文。
 *
 * 所有文件写入都先落到同目录临时文件，再原子替换目标文件，避免失败时留下半截导出结果。
 * 挂起方法内部已切换到 [Dispatchers.IO]。
 */
object OfficeExportEngine {

    /** 二维表格数据；每行长度在还原结果中一致，空单元格以空字符串表示。 */
    data class TableData(val rows: List<List<String>>)

    // ---------------------------------------------------------------------
    // Word (.docx) 导出
    // ---------------------------------------------------------------------

    /**
     * 生成标准 `.docx` 文档。
     *
     * @param title 文档标题；空白时回退为“未命名文档”。
     * @param paragraphs 正文段落；段内换行会写成 Word 的软换行符 `<w:br/>`。
     * @param outputFile 目标文件，父目录不存在时会自动创建，已存在时会被覆盖。
     * @param embeddedImagePaths 可选扫描原图路径（JPEG/PNG/GIF/BMP）；不可读或不支持的图片会被跳过。
     * @return 写入完成后的目标文件。
     */
    suspend fun exportToDocx(
        title: String,
        paragraphs: List<String>,
        outputFile: File,
        embeddedImagePaths: List<String> = emptyList(),
    ): File = withContext(Dispatchers.IO) {
        val target = outputFile.absoluteFile
        val normalizedTitle = normalizeTitle(title)
        val bodyParagraphs = paragraphs.map(::normalizeParagraph)
        val preparedImages = embeddedImagePaths.mapIndexedNotNull { index, path ->
            prepareImage(path, index + 1)
        }

        val xmlEntries = listOf(
            "[Content_Types].xml" to buildContentTypesXml(preparedImages),
            "_rels/.rels" to ROOT_RELS_XML,
            "word/document.xml" to buildDocumentXml(
                title = normalizedTitle,
                paragraphs = bodyParagraphs,
                images = preparedImages,
            ),
            "word/_rels/document.xml.rels" to buildDocumentRelsXml(preparedImages),
            "word/styles.xml" to STYLES_XML,
        )
        writeDocxZip(target, xmlEntries, preparedImages)
        target
    }

    // ---------------------------------------------------------------------
    // OCR 坐标聚类表格还原
    // ---------------------------------------------------------------------

    /**
     * 从 [ocrResult] 的文本框坐标还原二维表格。
     *
     * 处理流程：
     * 1. 以全部文本块的平均行高的 `0.6` 倍为阈值，按垂直中心距离进行行聚类；
     * 2. 在全局范围内按文本块 `leftNorm` 聚类列起始位置，并把各文本块映射到对应列；
     * 3. 只有“至少两行包含多个列、且至少两列在多行中重复出现”时才视为明显表格；
     * 4. 否则回退为按 `fullText` 逐行拆分：行内按空白拆成多列，没有空白时保持单列。
     */
    fun extractTableFromOcr(ocrResult: OcrResult): TableData {
        val blocks = ocrResult.blocks.mapNotNull(::positionBlock)
        if (blocks.isEmpty()) return buildFallbackTable(ocrResult)

        val averageRowHeight = blocks
            .map { it.height }
            .average()
            .toFloat()
            .coerceAtLeast(MIN_ROW_HEIGHT)

        val rowGroups = clusterRows(blocks, averageRowHeight)
        val columns = clusterColumns(blocks, columnStartTolerance(averageRowHeight))
        if (!looksLikeTable(rowGroups, columns)) {
            return buildFallbackTable(ocrResult)
        }

        return TableData(buildMatrix(rowGroups, columns))
    }

    // ---------------------------------------------------------------------
    // CSV 导出（UTF-8 BOM + RFC 4180）
    // ---------------------------------------------------------------------

    /**
     * 导出 CSV 文本文件。
     *
     * 文件开头写入 UTF-8 BOM（`EF BB BF`）；单元格内的逗号、双引号、CR/LF 会按 RFC 4180
     * 用双引号包裹，内部双引号写成两个双引号。每行以 CRLF 结束。
     *
     * @param table 待导出的二维数据；空表会输出仅含 BOM 的合法空文件。
     * @param outputFile 目标文件，父目录不存在时会自动创建，已存在时会被覆盖。
     * @return 写入完成后的目标文件。
     */
    suspend fun exportTableToCsv(table: TableData, outputFile: File): File =
        withContext(Dispatchers.IO) {
            val target = outputFile.absoluteFile
            val parent = ensureParentDirectory(target)
            if (target.isDirectory) {
                throw IOException("输出路径是目录: ${target.absolutePath}")
            }

            val temp = File.createTempFile(".omniscan_csv_", ".tmp", parent)
            try {
                FileOutputStream(temp).use { output ->
                    output.write(CSV_BOM)
                    BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8)).use { writer ->
                        for (row in table.rows) {
                            row.forEachIndexed { columnIndex, cell ->
                                if (columnIndex > 0) writer.write(",")
                                writer.write(escapeCsvCell(cell))
                            }
                            writer.write("\r\n")
                        }
                    }
                }
                if (temp.length() <= 0L) throw IOException("CSV 导出文件为空")
                replaceAtomically(temp, target)
            } catch (t: Throwable) {
                runCatching { if (temp.exists()) temp.delete() }
                throw asIOException(t, "CSV 导出失败: ${target.name}")
            }
            target
        }

    // ---------------------------------------------------------------------
    // 表格还原内部实现
    // ---------------------------------------------------------------------

    private data class PositionedBlock(
        val text: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val centerY: Float get() = (top + bottom) / 2f
        val height: Float get() = (bottom - top).coerceAtLeast(MIN_ROW_HEIGHT)
        var columnIndex: Int = -1
    }

    private class RowCluster(first: PositionedBlock) {
        val blocks: MutableList<PositionedBlock> = mutableListOf(first)
        private var centerSum: Float = first.centerY
        val meanCenterY: Float get() = centerSum / blocks.size

        fun add(block: PositionedBlock) {
            blocks.add(block)
            centerSum += block.centerY
        }
    }

    private class ColumnCluster(first: PositionedBlock) {
        val blocks: MutableList<PositionedBlock> = mutableListOf(first)
        private var leftSum: Float = first.left
        val meanLeft: Float get() = leftSum / blocks.size

        fun add(block: PositionedBlock) {
            blocks.add(block)
            leftSum += block.left
        }
    }

    private fun positionBlock(block: OcrBlock): PositionedBlock? {
        val text = block.text.replace('\u00A0', ' ').trim()
        if (text.isEmpty()) return null

        val x1 = block.leftNorm.clampNorm()
        val x2 = block.rightNorm.clampNorm()
        val y1 = block.topNorm.clampNorm()
        val y2 = block.bottomNorm.clampNorm()
        return PositionedBlock(
            text = text,
            left = min(x1, x2),
            top = min(y1, y2),
            right = max(x1, x2),
            bottom = max(y1, y2),
        )
    }

    private fun Float.clampNorm(): Float = if (isFinite()) coerceIn(0f, 1f) else 0f

    private fun clusterRows(
        blocks: List<PositionedBlock>,
        averageRowHeight: Float,
    ): List<List<PositionedBlock>> {
        val rowThreshold = averageRowHeight * ROW_HEIGHT_FACTOR
        val sorted = blocks.sortedWith(
            compareBy<PositionedBlock> { it.centerY }
                .thenBy { it.left }
                .thenBy { it.top },
        )

        val clusters = ArrayList<RowCluster>()
        for (block in sorted) {
            val current = clusters.lastOrNull()
            if (current != null && abs(block.centerY - current.meanCenterY) < rowThreshold) {
                current.add(block)
            } else {
                clusters.add(RowCluster(block))
            }
        }

        return clusters
            .sortedBy { it.meanCenterY }
            .map { cluster ->
                cluster.blocks.sortedWith(
                    compareBy<PositionedBlock> { it.left }
                        .thenBy { it.top }
                        .thenBy { it.right },
                )
            }
    }

    private fun columnStartTolerance(averageRowHeight: Float): Float =
        (averageRowHeight * COLUMN_TOLERANCE_FACTOR)
            .coerceIn(MIN_COLUMN_TOLERANCE, MAX_COLUMN_TOLERANCE)

    private fun clusterColumns(
        blocks: List<PositionedBlock>,
        tolerance: Float,
    ): List<ColumnCluster> {
        val sorted = blocks.sortedWith(
            compareBy<PositionedBlock> { it.left }.thenBy { it.centerY },
        )
        val clusters = ArrayList<ColumnCluster>()
        for (block in sorted) {
            val current = clusters.lastOrNull()
            if (current != null && abs(block.left - current.meanLeft) < tolerance) {
                current.add(block)
            } else {
                clusters.add(ColumnCluster(block))
            }
        }

        val ordered = clusters.sortedBy { it.meanLeft }
        ordered.forEachIndexed { columnIndex, cluster ->
            cluster.blocks.forEach { block -> block.columnIndex = columnIndex }
        }
        return ordered
    }

    private fun looksLikeTable(
        rows: List<List<PositionedBlock>>,
        columns: List<ColumnCluster>,
    ): Boolean {
        if (rows.size < 2 || columns.size < 2) return false

        val multiCellRowCount = rows.count { row ->
            row.map { it.columnIndex }.distinct().size >= 2
        }
        if (multiCellRowCount < 2) return false

        val repeatedColumnCount = columns.indices.count { columnIndex ->
            rows.count { row -> row.any { it.columnIndex == columnIndex } } >= 2
        }
        return repeatedColumnCount >= 2
    }

    private fun buildMatrix(
        rows: List<List<PositionedBlock>>,
        columns: List<ColumnCluster>,
    ): List<List<String>> {
        val matrix = MutableList(rows.size) { MutableList(columns.size) { "" } }
        rows.forEachIndexed { rowIndex, row ->
            val cells = HashMap<Int, StringBuilder>()
            row.forEach { block ->
                val columnIndex = block.columnIndex
                if (columnIndex in columns.indices) {
                    val builder = cells.getOrPut(columnIndex) { StringBuilder() }
                    if (builder.isNotEmpty()) builder.append(' ')
                    builder.append(block.text)
                }
            }
            cells.forEach { (columnIndex, value) ->
                matrix[rowIndex][columnIndex] = value.toString()
            }
        }
        return matrix
    }

    private fun buildFallbackTable(ocrResult: OcrResult): TableData {
        val rawText = ocrResult.fullText.trim().ifEmpty {
            ocrResult.blocks
                .map { it.text.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }
        if (rawText.isBlank()) return TableData(emptyList())

        val rows = rawText.lines().mapNotNull { rawLine ->
            val line = rawLine
                .replace('\u00A0', ' ')
                .replace('\u3000', ' ')
                .trim()
            if (line.isEmpty()) {
                null
            } else {
                line.split(WHITESPACE_REGEX)
                    .filter { it.isNotEmpty() }
                    .ifEmpty { listOf("") }
            }
        }
        return TableData(rows)
    }

    // ---------------------------------------------------------------------
    // 图片识别与 OOXML 构建
    // ---------------------------------------------------------------------

    private data class PreparedImage(
        val source: File,
        val fileName: String,
        val extension: String,
        val contentType: String,
        val widthPx: Int,
        val heightPx: Int,
    )

    private data class ImageInfo(
        val extension: String,
        val contentType: String,
        val widthPx: Int,
        val heightPx: Int,
    )

    private fun prepareImage(path: String, ordinal: Int): PreparedImage? {
        if (path.isBlank()) return null
        val source = File(path)
        if (!source.isFile || source.length() <= 0L) return null
        val info = readImageInfo(source) ?: return null
        return PreparedImage(
            source = source,
            fileName = "image$ordinal.${info.extension}",
            extension = info.extension,
            contentType = info.contentType,
            widthPx = info.widthPx,
            heightPx = info.heightPx,
        )
    }

    private fun readImageInfo(file: File): ImageInfo? = try {
        val header = ByteArray(32)
        val headerLength = FileInputStream(file).use { input -> input.read(header) }
        if (headerLength < 10) {
            null
        } else if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte()) {
            readJpegDimensions(file)?.let { (width, height) ->
                ImageInfo("jpg", "image/jpeg", width, height)
            }
        } else if (headerLength >= 24 && isPngSignature(header)) {
            val width = header.be32(16)
            val height = header.be32(20)
            if (isUsableDimension(width) && isUsableDimension(height)) {
                ImageInfo("png", "image/png", width, height)
            } else {
                null
            }
        } else if (headerLength >= 10 && isGifSignature(header)) {
            val width = header.le16(6)
            val height = header.le16(8)
            if (isUsableDimension(width) && isUsableDimension(height)) {
                ImageInfo("gif", "image/gif", width, height)
            } else {
                null
            }
        } else if (headerLength >= 26 && header[0] == 'B'.code.toByte() &&
            header[1] == 'M'.code.toByte()
        ) {
            val width = header.le32(18)
            val height = abs(header.le32(22))
            if (isUsableDimension(width) && isUsableDimension(height)) {
                ImageInfo("bmp", "image/bmp", width, height)
            } else {
                null
            }
        } else {
            null
        }
    } catch (_: IOException) {
        null
    }

    private fun isPngSignature(header: ByteArray): Boolean =
        header[0] == 0x89.toByte() &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte() &&
            header[4] == 0x0D.toByte() &&
            header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() &&
            header[7] == 0x0A.toByte()

    private fun isGifSignature(header: ByteArray): Boolean =
        header[0] == 'G'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == '8'.code.toByte() &&
            (header[4] == '7'.code.toByte() || header[4] == '9'.code.toByte()) &&
            header[5] == 'a'.code.toByte()

    private fun isUsableDimension(value: Int): Boolean = value in 1..MAX_IMAGE_DIMENSION_PX

    private fun readJpegDimensions(file: File): Pair<Int, Int>? {
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            if (input.readUnsignedByte() != 0xFF || input.readUnsignedByte() != 0xD8) return null

            while (true) {
                var marker = input.read()
                if (marker < 0) return null
                while (marker == 0xFF) {
                    marker = input.read()
                    if (marker < 0) return null
                }

                // Standalone markers without a length field.
                if (marker == 0x00 || marker == 0x01 || marker == 0xD8 || marker in 0xD0..0xD7) {
                    continue
                }
                // Start of scan or end of image: no frame header will follow.
                if (marker == 0xD9 || marker == 0xDA) return null

                val segmentLength = input.readUnsignedShort()
                if (segmentLength < 2) return null
                val isStartOfFrame = marker in 0xC0..0xCF &&
                    marker != 0xC4 && marker != 0xC8 && marker != 0xCC
                if (isStartOfFrame) {
                    if (segmentLength < 7) return null
                    input.readUnsignedByte() // sample precision
                    val height = input.readUnsignedShort()
                    val width = input.readUnsignedShort()
                    return if (isUsableDimension(width) && isUsableDimension(height)) {
                        width to height
                    } else {
                        null
                    }
                }
                skipFully(input, segmentLength - 2)
            }
        }
        return null
    }

    private fun skipFully(input: DataInputStream, byteCount: Int) {
        var remaining = byteCount
        while (remaining > 0) {
            val skipped = input.skipBytes(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else if (input.read() < 0) {
                return
            } else {
                remaining -= 1
            }
        }
    }

    private fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xFF

    private fun ByteArray.le16(index: Int): Int = u8(index) or (u8(index + 1) shl 8)

    private fun ByteArray.be32(index: Int): Int =
        (u8(index) shl 24) or (u8(index + 1) shl 16) or (u8(index + 2) shl 8) or u8(index + 3)

    private fun ByteArray.le32(index: Int): Int =
        u8(index) or (u8(index + 1) shl 8) or (u8(index + 2) shl 16) or (u8(index + 3) shl 24)

    private fun normalizeTitle(raw: String): String =
        raw.replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
            .ifEmpty { DEFAULT_TITLE }

    private fun normalizeParagraph(raw: String): String =
        raw.replace("\r\n", "\n").replace('\r', '\n')

    private fun buildContentTypesXml(images: List<PreparedImage>): String = buildString {
        append(XML_DECL)
        append("<Types xmlns=\"$NS_CONTENT_TYPES\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        images.map { it.extension to it.contentType }
            .distinctBy { it.first }
            .forEach { (extension, contentType) ->
                append("<Default Extension=\"$extension\" ContentType=\"$contentType\"/>")
            }
        append("<Override PartName=\"/word/document.xml\" ContentType=\"$CT_DOCUMENT\"/>")
        append("<Override PartName=\"/word/styles.xml\" ContentType=\"$CT_STYLES\"/>")
        append("</Types>")
    }

    private fun buildDocumentRelsXml(images: List<PreparedImage>): String = buildString {
        append(XML_DECL)
        append("<Relationships xmlns=\"$NS_PACKAGE_RELATIONSHIPS\">")
        append("<Relationship Id=\"rId1\" Type=\"$RT_STYLES\" Target=\"styles.xml\"/>")
        images.forEachIndexed { index, image ->
            append("<Relationship Id=\"rId${index + 2}\" Type=\"$RT_IMAGE\" ")
            append("Target=\"media/${image.fileName}\"/>")
        }
        append("</Relationships>")
    }

    private fun buildDocumentXml(
        title: String,
        paragraphs: List<String>,
        images: List<PreparedImage>,
    ): String = buildString {
        append(XML_DECL)
        append("<w:document xmlns:w=\"$NS_W\" xmlns:r=\"$NS_R\" ")
        append("xmlns:wp=\"$NS_WP\" xmlns:a=\"$NS_A\" xmlns:pic=\"$NS_PIC\">")
        append("<w:body>")

        append("<w:p><w:pPr><w:pStyle w:val=\"Title\"/><w:jc w:val=\"center\"/></w:pPr>")
        appendXmlTextRun(this, title)
        append("</w:p>")

        paragraphs.forEach { paragraph -> appendParagraphXml(this, paragraph) }
        images.forEachIndexed { index, image -> appendImageParagraphXml(this, image, index) }

        append("<w:sectPr>")
        append("<w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
        append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" ")
        append("w:header=\"851\" w:footer=\"992\" w:gutter=\"0\"/>")
        append("</w:sectPr>")
        append("</w:body></w:document>")
    }

    private fun appendXmlTextRun(out: StringBuilder, text: String) {
        out.append("<w:r><w:t xml:space=\"preserve\">")
        out.append(escapeXml(text))
        out.append("</w:t></w:r>")
    }

    private fun appendParagraphXml(out: StringBuilder, text: String) {
        if (text.isEmpty()) {
            out.append("<w:p/>")
            return
        }
        out.append("<w:p><w:r>")
        val lines = text.split('\n')
        lines.forEachIndexed { index, line ->
            if (index > 0) out.append("<w:br/>")
            if (line.isNotEmpty()) {
                out.append("<w:t xml:space=\"preserve\">")
                out.append(escapeXml(line))
                out.append("</w:t>")
            }
        }
        out.append("</w:r></w:p>")
    }

    private fun appendImageParagraphXml(
        out: StringBuilder,
        image: PreparedImage,
        index: Int,
    ) {
        val relationshipId = "rId${index + 2}"
        val drawingId = index + 1
        val (cx, cy) = imageExtentEmu(image.widthPx, image.heightPx)

        out.append("<w:p><w:pPr><w:jc w:val=\"center\"/>")
        out.append("<w:spacing w:before=\"120\" w:after=\"120\"/></w:pPr>")
        out.append("<w:r><w:drawing>")
        out.append("<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
        out.append("<wp:extent cx=\"$cx\" cy=\"$cy\"/>")
        out.append("<wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/>")
        out.append("<wp:docPr id=\"$drawingId\" name=\"Picture $drawingId\" ")
        out.append("descr=\"扫描原图 $drawingId\"/>")
        out.append("<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/>")
        out.append("</wp:cNvGraphicFramePr>")
        out.append("<a:graphic><a:graphicData uri=\"$NS_PIC\"><pic:pic>")
        out.append("<pic:nvPicPr><pic:cNvPr id=\"$drawingId\" name=\"")
        out.append(escapeXml(image.fileName))
        out.append("\"/><pic:cNvPicPr/></pic:nvPicPr>")
        out.append("<pic:blipFill><a:blip r:embed=\"$relationshipId\"/>")
        out.append("<a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
        out.append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/>")
        out.append("<a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>")
        out.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
        out.append("</pic:pic></a:graphicData></a:graphic>")
        out.append("</wp:inline></w:drawing></w:r></w:p>")
    }

    /** 以 96 DPI 为基准换算 EMU，等比缩放并限制在 A4 页面的正文区域内。 */
    private fun imageExtentEmu(widthPx: Int, heightPx: Int): Pair<Long, Long> {
        val width = widthPx.coerceAtLeast(1).toDouble()
        val height = heightPx.coerceAtLeast(1).toDouble()
        val scale = minOf(
            1.0,
            MAX_IMAGE_WIDTH_PX / width,
            MAX_IMAGE_HEIGHT_PX / height,
        )
        val cx = max(1L, (width * scale * EMU_PER_PIXEL).roundToLong())
        val cy = max(1L, (height * scale * EMU_PER_PIXEL).roundToLong())
        return cx to cy
    }

    // ---------------------------------------------------------------------
    // XML / CSV 转义
    // ---------------------------------------------------------------------

    /**
     * 转义 XML 文本/属性值，并丢弃 XML 1.0 不允许的控制字符与未配对代理项，
     * 避免 Word / WPS 因非法字符拒绝打开文档。
     */
    private fun escapeXml(value: String): String {
        val result = StringBuilder(value.length + 16)
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            index += Character.charCount(codePoint)
            if (!isValidXmlCodePoint(codePoint)) continue
            when (codePoint) {
                '&'.code -> result.append("&amp;")
                '<'.code -> result.append("&lt;")
                '>'.code -> result.append("&gt;")
                '"'.code -> result.append("&quot;")
                '\''.code -> result.append("&apos;")
                else -> result.appendCodePoint(codePoint)
            }
        }
        return result.toString()
    }

    private fun isValidXmlCodePoint(codePoint: Int): Boolean =
        codePoint == 0x9 ||
            codePoint == 0xA ||
            codePoint == 0xD ||
            codePoint in 0x20..0xD7FF ||
            codePoint in 0xE000..0xFFFD ||
            codePoint in 0x10000..0x10FFFF

    private fun escapeCsvCell(value: String): String {
        val mustQuote = value.any { ch -> ch == ',' || ch == '"' || ch == '\r' || ch == '\n' }
        if (!mustQuote) return value
        return buildString(value.length + 2) {
            append('"')
            for (ch in value) {
                if (ch == '"') append('"')
                append(ch)
            }
            append('"')
        }
    }

    // ---------------------------------------------------------------------
    // 文件写入辅助
    // ---------------------------------------------------------------------

    private fun writeDocxZip(
        target: File,
        xmlEntries: List<Pair<String, String>>,
        images: List<PreparedImage>,
    ) {
        val parent = ensureParentDirectory(target)
        if (target.isDirectory) {
            throw IOException("输出路径是目录: ${target.absolutePath}")
        }

        val temp = File.createTempFile(".omniscan_docx_", ".tmp", parent)
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temp))).use { zip ->
                for ((entryName, xml) in xmlEntries) {
                    zip.putNextEntry(ZipEntry(entryName))
                    zip.write(xml.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                for (image in images) {
                    zip.putNextEntry(ZipEntry("word/media/${image.fileName}"))
                    FileInputStream(image.source).use { input ->
                        input.copyTo(zip)
                    }
                    zip.closeEntry()
                }
            }
            if (temp.length() <= 0L) throw IOException("Word 导出文件为空")
            replaceAtomically(temp, target)
        } catch (t: Throwable) {
            runCatching { if (temp.exists()) temp.delete() }
            throw asIOException(t, "Word 文档生成失败: ${target.name}")
        }
    }

    private fun ensureParentDirectory(target: File): File {
        val parent = target.parentFile
            ?: throw IOException("输出路径没有父目录: ${target.absolutePath}")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("无法创建导出目录: ${parent.absolutePath}")
        }
        if (!parent.isDirectory) {
            throw IOException("导出目录无效: ${parent.absolutePath}")
        }
        return parent
    }

    private fun replaceAtomically(temp: File, target: File) {
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: Exception) {
            if (e is AtomicMoveNotSupportedException || e is UnsupportedOperationException) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } else {
                throw e
            }
        }
    }

    private fun asIOException(t: Throwable, message: String): IOException =
        if (t is IOException) t else IOException(message, t)

    // ---------------------------------------------------------------------
    // 常量
    // ---------------------------------------------------------------------

    private const val DEFAULT_TITLE = "未命名文档"

    private const val ROW_HEIGHT_FACTOR = 0.6f
    private const val MIN_ROW_HEIGHT = 0.001f
    private const val COLUMN_TOLERANCE_FACTOR = 1.2f
    private const val MIN_COLUMN_TOLERANCE = 0.025f
    private const val MAX_COLUMN_TOLERANCE = 0.055f

    private const val EMU_PER_PIXEL = 9525L
    private const val MAX_IMAGE_WIDTH_PX = 624.0
    private const val MAX_IMAGE_HEIGHT_PX = 700.0
    private const val MAX_IMAGE_DIMENSION_PX = 1_000_000

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val CSV_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    private const val XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

    private const val NS_CONTENT_TYPES =
        "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val NS_PACKAGE_RELATIONSHIPS =
        "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val NS_WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
    private const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val NS_PIC = "http://schemas.openxmlformats.org/drawingml/2006/picture"

    private const val CT_DOCUMENT =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
    private const val CT_STYLES =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"
    private const val RT_STYLES =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles"
    private const val RT_IMAGE =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image"

    private val ROOT_RELS_XML = XML_DECL +
        "<Relationships xmlns=\"$NS_PACKAGE_RELATIONSHIPS\">" +
        "<Relationship Id=\"rId1\" " +
        "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" " +
        "Target=\"word/document.xml\"/>" +
        "</Relationships>"

    private val STYLES_XML = XML_DECL +
        "<w:styles xmlns:w=\"$NS_W\">" +
        "<w:docDefaults>" +
        "<w:rPrDefault><w:rPr>" +
        "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" " +
        "w:eastAsia=\"Microsoft YaHei\" w:cs=\"Calibri\" w:hint=\"eastAsia\"/>" +
        "<w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/>" +
        "<w:lang w:val=\"en-US\" w:eastAsia=\"zh-CN\"/>" +
        "</w:rPr></w:rPrDefault>" +
        "<w:pPrDefault><w:pPr>" +
        "<w:spacing w:after=\"160\" w:line=\"320\" w:lineRule=\"auto\"/>" +
        "</w:pPr></w:pPrDefault>" +
        "</w:docDefaults>" +
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">" +
        "<w:name w:val=\"Normal\"/><w:qFormat/>" +
        "</w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Title\">" +
        "<w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/>" +
        "<w:next w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:spacing w:before=\"0\" w:after=\"320\"/>" +
        "<w:jc w:val=\"center\"/></w:pPr>" +
        "<w:rPr><w:b/><w:bCs/><w:sz w:val=\"36\"/><w:szCs w:val=\"36\"/></w:rPr>" +
        "</w:style>" +
        "</w:styles>"
}

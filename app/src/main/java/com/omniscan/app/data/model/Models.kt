package com.omniscan.app.data.model

/**
 * Shared domain contracts for OmniScan.
 *
 * All coordinates ending in `Norm` are normalized to the half-open range
 * `0f..1f` relative to the relevant image or page, so they stay valid across
 * preview, capture and export resolutions. Angles are in degrees; colors are
 * ARGB ints unless stated otherwise. Timestamps are epoch milliseconds (UTC).
 *
 * These types intentionally contain no Android or persistence annotations:
 * they are the common language between capture, processing, OCR, storage,
 * export and UI features.
 */

/** Image enhancement presets offered on the page editor. */
enum class FilterType(val displayName: String) {
    ORIGINAL("原图"),
    MAGIC_COLOR("智能增强"),
    BLACK_WHITE("黑白文档"),
    GRAYSCALE("灰度"),
    SHADOW_REMOVAL("去阴影"),
    SHARPEN("省墨锐化"),
}

/** Capture workflows available from the camera entry point. */
enum class ScanMode(val displayName: String) {
    SINGLE("单页"),
    BATCH("连续拍摄"),
    ID_CARD("证件双面"),
    QR_CODE("扫码"),
}

/**
 * Output page geometry for PDF export.
 *
 * [widthPt] and [heightPt] are measured in PostScript points (1/72 inch).
 * [FIT_IMAGE] uses zero as a sentinel meaning "size each page to its image".
 */
enum class PdfPageSize(val displayName: String, val widthPt: Float, val heightPt: Float) {
    A4("A4", 595f, 842f),
    LETTER("Letter", 612f, 792f),
    FIT_IMAGE("自适应图片", 0f, 0f),
}

/** Sort orders for document listings. */
enum class SortOrder(val displayName: String) {
    UPDATED_DESC("最近修改"),
    CREATED_DESC("创建时间"),
    NAME_ASC("名称 A-Z"),
    PAGE_COUNT_DESC("页数最多"),
}

/** A point in normalized image coordinates; both axes are in `0f..1f`. */
data class PointNorm(val x: Float, val y: Float)

/**
 * The four document corners in clockwise order, normalized to the image.
 * Used for perspective correction and manual crop handles.
 */
data class CornerPoints(
    val topLeft: PointNorm,
    val topRight: PointNorm,
    val bottomRight: PointNorm,
    val bottomLeft: PointNorm,
) {
    companion object {
        /** The uncropped page: the whole image area. */
        val FULL = CornerPoints(
            PointNorm(0f, 0f),
            PointNorm(1f, 0f),
            PointNorm(1f, 1f),
            PointNorm(0f, 1f),
        )
    }
}

/**
 * Tiled or single-line watermark drawn over exported pages.
 *
 * @property textSizeSp font size in sp at a 72 dpi reference page.
 * @property angleDeg counter-clockwise rotation; negative values slope upward.
 * @property colorArgb opaque ARGB color, e.g. `0xFF666666.toInt()`.
 */
data class WatermarkConfig(
    val enabled: Boolean = false,
    val text: String = "仅供办理业务使用",
    val alpha: Float = 0.25f,
    val textSizeSp: Float = 18f,
    val angleDeg: Float = -30f,
    val tile: Boolean = true,
    val colorArgb: Int = 0xFF666666.toInt(),
)

/**
 * Placement of a saved signature stamp on a page.
 *
 * [centerXNorm] and [centerYNorm] locate the stamp center; [widthNorm] is the
 * stamp width as a fraction of page width, preserving the image aspect ratio.
 */
data class SignaturePlacement(
    val signaturePath: String,
    val centerXNorm: Float = 0.75f,
    val centerYNorm: Float = 0.85f,
    val widthNorm: Float = 0.25f,
    val rotationDeg: Float = 0f,
)

/** Editing tools available in the annotation layer. */
enum class AnnotationTool {
    NONE,
    HIGHLIGHT,
    MOSAIC,
    PEN,
}

/**
 * One freehand annotation stroke in normalized page coordinates.
 *
 * @property points ordered path samples; at least one point for a visible stroke.
 * @property colorArgb ARGB stroke color.
 * @property strokeWidthNorm stroke width as a fraction of page width.
 */
data class AnnotationStroke(
    val tool: AnnotationTool,
    val points: List<PointNorm>,
    val colorArgb: Int,
    val strokeWidthNorm: Float = 0.02f,
)

/**
 * PDF export settings.
 *
 * @property marginPt page margin in points; ignored where the page size fits the image.
 * @property jpegQuality JPEG compression quality in `1..100`.
 * @property password optional user password for PDF encryption; null = unencrypted.
 * @property embedOcrText whether to place an invisible OCR text layer on each page.
 * @property watermark optional watermark; null or disabled = no watermark.
 */
data class ExportOptions(
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val marginPt: Float = 16f,
    val jpegQuality: Int = 85,
    val password: String? = null,
    val embedOcrText: Boolean = true,
    val watermark: WatermarkConfig? = null,
)

/**
 * A colored folder used to organize documents.
 *
 * @property colorHex opaque ARGB color stored as a Long, e.g. `0xFF1A73E8`.
 * @property documentCount derived count of documents assigned to this folder.
 */
data class Folder(
    val id: Long = 0,
    val name: String,
    val colorHex: Long = 0xFF1A73E8,
    val createdAt: Long = System.currentTimeMillis(),
    val documentCount: Int = 0,
)

/**
 * One captured or imported page belonging to a [ScanDocument].
 *
 * @property pageIndex zero-based position within the document.
 * @property originalImagePath untouched source image.
 * @property processedImagePath result of crop, filter and rotation.
 * @property filterType active enhancement preset.
 * @property rotationDeg clockwise rotation in degrees (normally 0/90/180/270).
 * @property brightness additive brightness offset, typically `-1f..1f`.
 * @property contrast contrast multiplier; 1f leaves the image unchanged.
 * @property corners normalized crop quad; defaults to the whole image.
 * @property ocrText recognized text for this page; empty when not yet recognized.
 */
data class ScanPage(
    val id: Long = 0,
    val documentId: Long,
    val pageIndex: Int,
    val originalImagePath: String,
    val processedImagePath: String,
    val filterType: FilterType = FilterType.MAGIC_COLOR,
    val rotationDeg: Int = 0,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val corners: CornerPoints = CornerPoints.FULL,
    val ocrText: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * A scanned document and its ordered pages.
 *
 * @property folderId null when the document is uncategorized.
 * @property coverImagePath thumbnail/cover override; null falls back to page 0.
 * @property pageCount cached number of pages in [pages].
 * @property tags comma-separated user tags; empty when untagged.
 * @property pages pages ordered by [ScanPage.pageIndex]; may be empty for list-only projections.
 */
data class ScanDocument(
    val id: Long = 0,
    val title: String,
    val folderId: Long? = null,
    val coverImagePath: String? = null,
    val pageCount: Int = 0,
    val tags: String = "",
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val pages: List<ScanPage> = emptyList(),
)

/** A reusable signature/stamp image saved in the signature library. */
data class SignatureItem(
    val id: Long = 0,
    val name: String,
    val imagePath: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * Result of on-device OCR for a single page.
 *
 * @property fullText complete recognized text in reading order, lines joined by `\n`.
 * @property blocks recognized text blocks with their bounding boxes.
 */
data class OcrResult(
    val fullText: String,
    val blocks: List<OcrBlock>,
)

/**
 * One OCR text block and its normalized bounding box (`0f..1f` on each axis).
 * Use left/top for the top-left corner and right/bottom for the bottom-right.
 */
data class OcrBlock(
    val text: String,
    val leftNorm: Float,
    val topNorm: Float,
    val rightNorm: Float,
    val bottomNorm: Float,
)

/**
 * A decoded barcode or QR code.
 *
 * @property rawValue decoded payload exactly as encoded.
 * @property formatName symbology constant, e.g. `FORMAT_QR_CODE`.
 * @property displayType human-readable symbology name, e.g. `QR_CODE`.
 */
data class BarcodeResult(
    val rawValue: String,
    val formatName: String,
    val displayType: String,
)


package com.omniscan.app.engine.ocr

import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.omniscan.app.data.model.BarcodeResult
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.tasks.await

/**
 * On-device barcode and QR-code decoding backed by ML Kit.
 *
 * The underlying scanner is created lazily, supports still images as well as
 * CameraX frames, and is released with [close].
 */
class BarcodeEngine {
    private val scannerDelegate: Lazy<BarcodeScanner> = lazy {
        BarcodeScanning.getClient()
    }

    private val scannerLock = Any()
    private val closed = AtomicBoolean(false)

    /**
     * Scans all barcodes in [bitmap]. The caller keeps ownership of [bitmap].
     *
     * @throws IllegalArgumentException if [bitmap] is recycled or empty.
     * @throws IllegalStateException if this engine has already been closed.
     */
    suspend fun scanBitmap(bitmap: Bitmap): List<BarcodeResult> {
        val scanner = scanner()
        require(!bitmap.isRecycled) { "Bitmap has been recycled." }
        require(bitmap.width > 0 && bitmap.height > 0) { "Bitmap is empty." }

        val image = InputImage.fromBitmap(bitmap, 0)
        return scanner.process(image).await().mapNotNull { barcode -> barcode.toResult() }
    }

    /**
     * Processes a single CameraX analysis frame without blocking.
     *
     * [onSuccess] is invoked with decoded results (possibly empty) when ML Kit
     * completes successfully. [onComplete] is invoked after either success or
     * failure, and is also invoked if the engine is closed or cannot start
     * processing the frame.
     */
    fun scanInputImage(
        inputImage: InputImage,
        onSuccess: (List<BarcodeResult>) -> Unit,
        onComplete: () -> Unit,
    ) {
        val scanner = try {
            scanner()
        } catch (_: Exception) {
            onComplete()
            return
        }

        val task = try {
            scanner.process(inputImage)
        } catch (_: Exception) {
            onComplete()
            return
        }

        task.addOnCompleteListener { completed ->
            try {
                if (completed.isSuccessful) {
                    val results = completed.result.orEmpty().mapNotNull { barcode ->
                        barcode.toResult()
                    }
                    onSuccess(results)
                }
            } finally {
                onComplete()
            }
        }
    }

    /**
     * Returns `true` for absolute HTTP(S) URLs and common `www.` URLs.
     * Other schemes such as `javascript:`, `file:` and `intent:` are rejected.
     */
    fun isUrl(rawValue: String): Boolean {
        val value = rawValue.trim()
        if (value.isEmpty()) return false

        val normalized = when {
            value.startsWith("http://", ignoreCase = true) ||
                value.startsWith("https://", ignoreCase = true) -> value

            value.startsWith("www.", ignoreCase = true) -> "https://$value"
            else -> return false
        }

        val uri = Uri.parse(normalized)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    /** Releases the scanner if it was created. Idempotent. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return

        val activeScanner = synchronized(scannerLock) {
            if (scannerDelegate.isInitialized()) scannerDelegate.value else null
        }
        if (activeScanner != null) {
            runCatching { activeScanner.close() }
        }
    }

    private fun scanner(): BarcodeScanner = synchronized(scannerLock) {
        check(!closed.get()) { "BarcodeEngine has been closed." }
        scannerDelegate.value
    }

    private fun Barcode.toResult(): BarcodeResult? {
        val value = rawValue ?: return null
        return BarcodeResult(
            rawValue = value,
            formatName = formatLabel(format),
            displayType = valueTypeLabel(valueType),
        )
    }

    private fun formatLabel(format: Int): String = when (format) {
        Barcode.FORMAT_QR_CODE -> "QR_CODE"
        Barcode.FORMAT_CODE_128 -> "CODE_128"
        Barcode.FORMAT_CODE_39 -> "CODE_39"
        Barcode.FORMAT_CODE_93 -> "CODE_93"
        Barcode.FORMAT_CODABAR -> "CODABAR"
        Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX"
        Barcode.FORMAT_EAN_13 -> "EAN_13"
        Barcode.FORMAT_EAN_8 -> "EAN_8"
        Barcode.FORMAT_ITF -> "ITF"
        Barcode.FORMAT_UPC_A -> "UPC_A"
        Barcode.FORMAT_UPC_E -> "UPC_E"
        Barcode.FORMAT_PDF417 -> "PDF417"
        Barcode.FORMAT_AZTEC -> "AZTEC"
        else -> "UNKNOWN"
    }

    private fun valueTypeLabel(valueType: Int): String = when (valueType) {
        Barcode.TYPE_URL -> "网址链接"
        Barcode.TYPE_WIFI -> "Wi-Fi 配置"
        Barcode.TYPE_TEXT -> "纯文本"
        Barcode.TYPE_CONTACT_INFO -> "联系人"
        Barcode.TYPE_PHONE -> "电话号码"
        Barcode.TYPE_EMAIL -> "邮箱"
        Barcode.TYPE_PRODUCT -> "商品条码"
        Barcode.TYPE_ISBN -> "ISBN 条码"
        Barcode.TYPE_SMS -> "短信"
        Barcode.TYPE_GEO -> "地理位置"
        Barcode.TYPE_CALENDAR_EVENT -> "日历事件"
        else -> "未知内容"
    }
}

package com.omniscan.app.engine.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.omniscan.app.data.model.OcrBlock
import com.omniscan.app.data.model.OcrResult
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * On-device text recognition backed by ML Kit.
 *
 * The Chinese recognizer handles mixed Chinese/Latin text and is the default
 * model. A Latin recognizer is kept as an explicit fallback for Latin-only
 * documents. Recognizers are created lazily and released with [close].
 */
class OcrEngine {
    private val chineseRecognizer: Lazy<TextRecognizer> = lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    private val latinRecognizer: Lazy<TextRecognizer> = lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val recognizerLock = Any()
    private val closed = AtomicBoolean(false)

    /**
     * Recognizes text in [bitmap] and returns blocks ordered from top to
     * bottom, then left to right. The caller keeps ownership of [bitmap].
     *
     * @param useChineseModel `true` to use the mixed Chinese/Latin model;
     * `false` to use the Latin-only fallback.
     * @throws IllegalArgumentException if [bitmap] is recycled or empty.
     * @throws IllegalStateException if this engine has already been closed.
     */
    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        useChineseModel: Boolean = true,
    ): OcrResult {
        val recognizer = recognizer(useChineseModel)
        require(!bitmap.isRecycled) { "Bitmap has been recycled." }
        require(bitmap.width > 0 && bitmap.height > 0) { "Bitmap is empty." }

        val image = InputImage.fromBitmap(bitmap, 0)
        val recognized = recognizer.process(image).await()
        return buildResult(
            text = recognized,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
        )
    }

    /**
     * Decodes the image at [imagePath] with downsampling, recognizes it and
     * always recycles the owned bitmap afterwards.
     *
     * @throws IOException if the file cannot be decoded as an image.
     * @throws IllegalStateException if this engine has already been closed.
     */
    suspend fun recognizeFile(
        imagePath: String,
        useChineseModel: Boolean = true,
    ): OcrResult {
        checkOpen()
        val bitmap = withContext(Dispatchers.IO) {
            decodeSampledBitmap(imagePath)
        } ?: throw IOException("Unable to decode image: $imagePath")

        return try {
            recognizeBitmap(bitmap, useChineseModel)
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    /** Releases any recognizer clients that were already created. Idempotent. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return

        val activeRecognizers = synchronized(recognizerLock) {
            mutableListOf<TextRecognizer>().apply {
                if (chineseRecognizer.isInitialized()) add(chineseRecognizer.value)
                if (latinRecognizer.isInitialized()) add(latinRecognizer.value)
            }
        }
        activeRecognizers.forEach { recognizer ->
            runCatching { recognizer.close() }
        }
    }

    private fun checkOpen() {
        check(!closed.get()) { "OcrEngine has been closed." }
    }

    private fun recognizer(useChineseModel: Boolean): TextRecognizer =
        synchronized(recognizerLock) {
            checkOpen()
            if (useChineseModel) chineseRecognizer.value else latinRecognizer.value
        }

    private fun buildResult(
        text: Text,
        imageWidth: Int,
        imageHeight: Int,
    ): OcrResult {
        val width = imageWidth.toFloat().coerceAtLeast(1f)
        val height = imageHeight.toFloat().coerceAtLeast(1f)

        val blocks = text.textBlocks
            .asSequence()
            .filter { it.text.isNotBlank() }
            .sortedWith(
                compareBy<Text.TextBlock> { it.boundingBox?.top ?: Int.MAX_VALUE }
                    .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE }
                    .thenBy { it.boundingBox?.bottom ?: Int.MAX_VALUE }
                    .thenBy { it.boundingBox?.right ?: Int.MAX_VALUE },
            )
            .map { block ->
                val bounds = block.boundingBox
                val leftNorm = ((bounds?.left ?: 0).toFloat() / width).coerceIn(0f, 1f)
                val topNorm = ((bounds?.top ?: 0).toFloat() / height).coerceIn(0f, 1f)
                val rightNorm = ((bounds?.right ?: 0).toFloat() / width)
                    .coerceIn(leftNorm, 1f)
                val bottomNorm = ((bounds?.bottom ?: 0).toFloat() / height)
                    .coerceIn(topNorm, 1f)

                OcrBlock(
                    text = block.text.trim(),
                    leftNorm = leftNorm,
                    topNorm = topNorm,
                    rightNorm = rightNorm,
                    bottomNorm = bottomNorm,
                )
            }
            .toList()

        return OcrResult(
            fullText = blocks.joinToString("\n") { it.text },
            blocks = blocks,
        )
    }

    private fun decodeSampledBitmap(imagePath: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(imagePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(imagePath, decodeOptions)
    }

    private fun calculateInSampleSize(width: Int, height: Int): Int {
        var sampleSize = 1
        val maxDimension = maxOf(width, height)
        while (maxDimension / sampleSize > MAX_IMAGE_DIMENSION) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private companion object {
        /** Keeps decoded bitmaps within a memory-safe size for on-device OCR. */
        const val MAX_IMAGE_DIMENSION = 2048
    }
}

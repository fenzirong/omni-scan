package com.omniscan.app.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * OmniScan 图片/导出文件的本地存储管理器。
 *
 * 目录布局（全部位于应用私有目录，FileProvider 的 `app_files` / `app_cache` 路径已覆盖）：
 * ```
 * filesDir/originals/   orig_<yyyyMMdd_HHmmss>_<8位随机>.jpg   原始图片（已按 EXIF 烘焙方向）
 * filesDir/processed/   proc_<yyyyMMdd_HHmmss>_<8位随机>.jpg   裁剪/滤镜/旋转后的成品页
 * filesDir/signatures/  sig_<yyyyMMdd_HHmmss>_<8位随机>.png    签名章（PNG，保留透明通道）
 * filesDir/exports/     <名称>_<yyyyMMdd_HHmmss>.<扩展名>      导出文件（PDF/图片等）
 * cacheDir/shared/      分享到应用外时对外部文件的临时副本
 * ```
 *
 * 所有写入均为「同目录临时文件 → 原子重命名」，压缩失败不会留下半截文件。
 * 公开方法为阻塞式（同步）调用，调用方应在 IO 线程/协程中执行；[ScanRepository] 已统一
 * 切到 `Dispatchers.IO`。
 */
class FileStorageManager(context: Context) {

    private val appContext: Context = context.applicationContext

    /** 原始图片目录。 */
    val originalsDir: File by lazy { ensureDirectory(File(appContext.filesDir, DIR_ORIGINALS)) }

    /** 处理后页面图片目录。 */
    val processedDir: File by lazy { ensureDirectory(File(appContext.filesDir, DIR_PROCESSED)) }

    /** 签名章图片目录。 */
    val signaturesDir: File by lazy { ensureDirectory(File(appContext.filesDir, DIR_SIGNATURES)) }

    /** 导出文件目录。 */
    val exportsDir: File by lazy { ensureDirectory(File(appContext.filesDir, DIR_EXPORTS)) }

    // ---------------------------------------------------------------------
    // 保存位图
    // ---------------------------------------------------------------------

    /**
     * 保存原始图片（JPEG，质量 95）。返回落盘后的绝对路径，供 `ScanPage.originalImagePath` 持久化。
     *
     * 带透明通道的位图会先铺白底再编码，避免 JPEG 把透明区域变成黑色。
     * 不会回收调用方的 [bitmap]。
     *
     * @throws IOException 目录创建失败、位图已回收或编码/写盘失败。
     */
    fun saveOriginalBitmap(bitmap: Bitmap): String =
        saveJpeg(bitmap, originalsDir, PREFIX_ORIGINAL, ORIGINAL_JPEG_QUALITY)

    /**
     * 保存处理后的页面图片（JPEG，质量 92）。返回绝对路径，供 `ScanPage.processedImagePath` 使用。
     * 不会回收调用方的 [bitmap]。
     *
     * @throws IOException 目录创建失败、位图已回收或编码/写盘失败。
     */
    fun saveProcessedBitmap(
        bitmap: Bitmap,
        quality: Int = PROCESSED_JPEG_QUALITY,
    ): String =
        saveJpeg(bitmap, processedDir, PREFIX_PROCESSED, quality.coerceIn(1, 100))

    /**
     * 保存签名章位图（PNG，无损，保留透明通道）。返回绝对路径，供 `SignatureItem.imagePath` 使用。
     * 不会回收调用方的 [bitmap]。
     *
     * @throws IOException 目录创建失败、位图已回收或编码/写盘失败。
     */
    fun saveSignatureBitmap(bitmap: Bitmap): String =
        saveBitmap(bitmap, signaturesDir, PREFIX_SIGNATURE, EXT_PNG, Bitmap.CompressFormat.PNG, 100)

    /**
     * 相机 / 导入流程的通用落盘入口：以 JPEG（质量 95）保存到 `originals/`。
     *
     * [prefix] 只保留安全字符并限制长度，最终文件名仍附带时间戳与随机后缀，避免重名。
     * 与 [saveOriginalBitmap] 不同，本方法把编码 / IO 失败折叠为 `null`，便于相机界面
     * 统一提示“保存照片失败”；成功时返回落盘后的绝对路径。不会回收调用方的 [bitmap]。
     */
    fun saveBitmap(bitmap: Bitmap, prefix: String = PREFIX_ORIGINAL): String? {
        val safePrefix = sanitizeFileName(prefix)
            .take(MAX_PREFIX_LENGTH)
            .ifEmpty { PREFIX_ORIGINAL }
        return try {
            saveJpeg(bitmap, originalsDir, safePrefix, ORIGINAL_JPEG_QUALITY)
        } catch (e: Exception) {
            Log.w(TAG, "保存拍摄图片失败（prefix=$safePrefix）", e)
            null
        }
    }

    // ---------------------------------------------------------------------
    // 导入 Uri（Exif 方向修正）
    // ---------------------------------------------------------------------

    /**
     * 把 `content://` / `file://` 等 [Uri] 图片复制为应用私有的原始图片文件，
     * 并按 EXIF Orientation（1..8，含旋转与镜像）烘焙正确方向后保存为 JPEG（质量 95）。
     *
     * 流程：读 EXIF 方向 → 只读边界解码拿到宽高 → 按需降采样解码（最长边上限
     * [MAX_ORIGINAL_DIMENSION]，正常相机照片不触发）→ Matrix 变换 → 落盘到 [originalsDir]。
     * EXIF 缺失或解析失败时按正常方向处理，不会因此失败。
     *
     * @return 保存后的绝对路径。
     * @throws IOException 无法打开输入流、无法解码图片或写盘失败。
     */
    fun copyUriToOriginalFile(uri: Uri): String {
        val resolver = appContext.contentResolver

        // 1) EXIF 方向：单独打开一条流读取，失败则视为正常方向。
        val orientation = try {
            resolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: throw IOException("无法打开输入流: $uri")
        } catch (e: IOException) {
            throw IOException("无法读取图片: $uri", e)
        } catch (e: Exception) {
            Log.w(TAG, "读取 EXIF 方向失败，按正常方向处理: $uri", e)
            ExifInterface.ORIENTATION_NORMAL
        }

        // 2) 只读边界，计算降采样比例。
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: throw IOException("无法打开输入流: $uri")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("无法识别图片格式或尺寸: $uri")
        }

        // 3) 按需降采样解码（仅当 longest > MAX_ORIGINAL_DIMENSION 时 sample > 1）。
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, MAX_ORIGINAL_DIMENSION)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOptions)
        } ?: throw IOException("无法解码图片: $uri")

        // 4) 烘焙 EXIF 方向，然后铺白底编码为 JPEG。
        try {
            val oriented = applyExifOrientation(decoded, orientation)
            try {
                return saveJpeg(oriented, originalsDir, PREFIX_ORIGINAL, ORIGINAL_JPEG_QUALITY)
            } finally {
                // 方向变换可能返回原实例（NORMAL/UNDEFINED）；只有新实例才在此回收。
                if (oriented !== decoded && !oriented.isRecycled) oriented.recycle()
            }
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    // ---------------------------------------------------------------------
    // 加载位图
    // ---------------------------------------------------------------------

    /**
     * 解码本地图片并按需降采样，使结果的最长边不超过 [maxDimension]。
     *
     * - 文件不存在、路径为空或解码失败时返回 `null`（不抛异常，便于 UI 直接回退占位图）；
     * - [maxDimension] `<= 0` 表示不限制尺寸；
     * - 使用 `inSampleSize`（2 的幂）+ 最后一次精确缩放，兼顾内存与尺寸精度。
     *
     * 本方法阻塞执行，请在 IO 线程调用；不处理 EXIF（本应用保存的图片方向已烘焙）。
     */
    fun loadBitmap(path: String?, maxDimension: Int = DEFAULT_MAX_DIMENSION): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val options = BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(path, options) ?: return null
            val longest = max(decoded.width, decoded.height)
            if (maxDimension > 0 && longest > maxDimension) {
                val scale = maxDimension.toFloat() / longest.toFloat()
                val targetWidth = max(1, (decoded.width * scale).roundToInt())
                val targetHeight = max(1, (decoded.height * scale).roundToInt())
                val scaled = Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            } else {
                decoded
            }
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "加载图片内存不足: $path", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "加载图片失败: $path", e)
            null
        }
    }

    // ---------------------------------------------------------------------
    // 导出与分享
    // ---------------------------------------------------------------------

    /**
     * 在 [exportsDir] 中创建一个新的空导出文件（已存在同名时追加 `_1`、`_2`… 保证唯一）。
     *
     * 参数既可以是扩展名（如 `"pdf"` / `"jpg"`），也可以是带扩展名的文件名
     * （如 `"OmniScan_报告.pdf"`）：
     * - `createExportFile("pdf")` → `OmniScan_<yyyyMMdd_HHmmss>.pdf`
     * - `createExportFile("报告.pdf")` → `报告_<yyyyMMdd_HHmmss>.pdf`
     *
     * 文件名中的非法字符（`\ / : * ? " < > |` 与控制字符）会替换为 `_`。
     */
    @JvmOverloads
    fun createExportFile(nameOrExtension: String = EXT_PDF): File {
        val raw = nameOrExtension.trim().trimStart('.')
        val lastDot = raw.lastIndexOf('.')
        return if (lastDot > 0 && lastDot < raw.length - 1) {
            val base = sanitizeFileName(raw.substring(0, lastDot)).ifEmpty { DEFAULT_EXPORT_BASE_NAME }
            val extension = sanitizeExtension(raw.substring(lastDot + 1))
            createUniqueExportFile(base, extension)
        } else {
            createUniqueExportFile(DEFAULT_EXPORT_BASE_NAME, sanitizeExtension(raw.ifEmpty { EXT_PDF }))
        }
    }

    /** 使用显式的「基础名称 + 扩展名」创建唯一导出文件，例如 `createExportFile("扫描件", "pdf")`。 */
    fun createExportFile(baseName: String, extension: String): File {
        val base = sanitizeFileName(baseName).ifEmpty { DEFAULT_EXPORT_BASE_NAME }
        return createUniqueExportFile(base, sanitizeExtension(extension))
    }

    /**
     * 获取可授予其他应用临时读取权限的 `content://` 分享 Uri（FileProvider authority 为
     * `${packageName}.fileprovider`，与 AndroidManifest 一致）。
     *
     * 若 [file] 不在应用私有的 files/cache/external-files 目录内（FileProvider 未覆盖），
     * 会先复制到 `cacheDir/shared/<文件名>` 再返回该副本的 Uri。
     *
     * @throws FileNotFoundException 文件不存在或为空/是目录。
     * @throws IllegalArgumentException 路径无法被 FileProvider 映射（正常情况下不会发生）。
     */
    fun getShareUri(file: File): Uri {
        if (!file.exists() || !file.isFile) {
            throw FileNotFoundException("分享的文件不存在: ${file.absolutePath}")
        }
        val target: File = if (isUnderAppStorage(file)) {
            file
        } else {
            val shareDir = ensureDirectory(File(appContext.cacheDir, DIR_SHARED))
            val copy = File(shareDir, file.name)
            file.inputStream().use { input ->
                copy.outputStream().use { output -> input.copyTo(output) }
            }
            copy
        }
        val authority = "${appContext.packageName}.fileprovider"
        return FileProvider.getUriForFile(appContext, authority, target)
    }

    // ---------------------------------------------------------------------
    // 删除
    // ---------------------------------------------------------------------

    /**
     * 安静地删除应用私有目录内的单个文件：路径为空/文件不存在/删除失败都只记录日志、不抛异常。
     *
     * 为避免误删，仅允许删除位于应用 files/cache/external-files 目录之内的普通文件；
     * 目录与外部路径会被拒绝并记录警告。
     */
    fun deleteFileQuietly(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val file = File(path)
            if (!file.exists()) return
            if (file.isDirectory) {
                Log.w(TAG, "deleteFileQuietly 拒绝删除目录: $path")
                return
            }
            if (!isUnderAppStorage(file)) {
                Log.w(TAG, "deleteFileQuietly 拒绝删除应用目录之外的文件: $path")
                return
            }
            if (!file.delete()) {
                Log.w(TAG, "删除文件失败: $path")
            }
        } catch (e: Exception) {
            Log.w(TAG, "删除文件失败: $path", e)
        }
    }

    // ---------------------------------------------------------------------
    // 内部实现
    // ---------------------------------------------------------------------

    private fun saveJpeg(bitmap: Bitmap, dir: File, prefix: String, quality: Int): String {
        val (flattened, createdCopy) = flattenForJpeg(bitmap)
        try {
            return saveBitmap(flattened, dir, prefix, EXT_JPG, Bitmap.CompressFormat.JPEG, quality)
        } finally {
            if (createdCopy && !flattened.isRecycled) flattened.recycle()
        }
    }

    /** JPEG 不支持透明：带 alpha 的位图先铺白底复制一份；调用方负责回收返回的副本。 */
    private fun flattenForJpeg(bitmap: Bitmap): Pair<Bitmap, Boolean> {
        val hasAlpha = bitmap.hasAlpha() && bitmap.config != Bitmap.Config.RGB_565
        if (!hasAlpha) return bitmap to false
        val copy = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(copy)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        return copy to true
    }

    /**
     * 编码位图到一个全新的唯一文件：先写同目录临时文件，flush 并校验非空后再重命名到目标名。
     * 任何步骤失败都会清理临时文件/半成品并抛出 [IOException]。
     */
    private fun saveBitmap(
        bitmap: Bitmap,
        dir: File,
        prefix: String,
        extension: String,
        format: Bitmap.CompressFormat,
        quality: Int,
    ): String {
        if (bitmap.isRecycled) throw IOException("位图已被回收，无法保存")
        if (bitmap.width <= 0 || bitmap.height <= 0) throw IOException("位图尺寸无效，无法保存")

        val safeDir = ensureDirectory(dir)
        val stamp = FILE_TIMESTAMP_FORMAT.format(LocalDateTime.now())
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val target = File(safeDir, "${prefix}_${stamp}_${suffix}.$extension")
        val temp = File.createTempFile("omniscan_", ".tmp", safeDir)
        try {
            FileOutputStream(temp).use { output ->
                val ok = bitmap.compress(format, quality.coerceIn(1, 100), output)
                output.flush()
                if (!ok) throw IOException("图片编码失败: ${target.name}")
            }
            if (temp.length() <= 0L) throw IOException("图片写入为空: ${target.name}")
            if (target.exists() && !target.delete()) {
                throw IOException("无法覆盖目标文件: ${target.absolutePath}")
            }
            if (!temp.renameTo(target)) {
                throw IOException("无法保存图片: ${target.absolutePath}")
            }
            return target.absolutePath
        } catch (t: Throwable) {
            // 清理临时文件；成功路径下 temp 已被重命名，exists() 为 false。
            runCatching { if (temp.exists()) temp.delete() }
            throw if (t is IOException) t else IOException("保存图片失败: ${target.name}", t)
        }
    }

    /**
     * 按 EXIF Orientation 构造变换矩阵。返回新位图（调用方负责回收），
     * 方向为 NORMAL/UNDEFINED 时原样返回 [bitmap]。
     */
    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        return transformed
    }

    /**
     * 计算 BitmapFactory 的 2 的幂降采样系数：使 `longest / sample <= maxDimension`。
     * [maxDimension] `<= 0` 时返回 1（不降采样）。
     */
    private fun computeSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        if (maxDimension <= 0) return 1
        val longest = max(width, height)
        if (longest <= maxDimension) return 1
        var sample = 1
        while (longest / sample > maxDimension) {
            sample = sample shl 1
        }
        return sample
    }

    private fun createUniqueExportFile(baseName: String, extension: String): File {
        val dir = exportsDir
        val stamp = FILE_TIMESTAMP_FORMAT.format(LocalDateTime.now())
        var candidate = File(dir, "${baseName}_${stamp}.$extension")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_${stamp}_${counter}.$extension")
            counter++
        }
        try {
            if (!candidate.createNewFile()) {
                throw IOException("无法创建导出文件: ${candidate.absolutePath}")
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("无法创建导出文件: ${candidate.absolutePath}", e)
        }
        return candidate
    }

    private fun ensureDirectory(dir: File): File {
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("无法创建目录: ${dir.absolutePath}")
        }
        if (!dir.isDirectory) throw IOException("路径不是目录: ${dir.absolutePath}")
        return dir
    }

    /** 文件是否位于应用私有存储根目录（files/cache/external-files）之内。 */
    private fun isUnderAppStorage(file: File): Boolean {
        val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return false
        val roots = listOfNotNull(
            appContext.filesDir,
            appContext.cacheDir,
            appContext.getExternalFilesDir(null),
        )
        return roots.any { root ->
            val rootPath = runCatching { root.canonicalPath }.getOrElse { root.absolutePath }
            canonical == rootPath || canonical.startsWith(rootPath + File.separator)
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                when {
                    ch.code < 0x20 || ch in ILLEGAL_FILE_NAME_CHARS -> append('_')
                    else -> append(ch)
                }
            }
        }.trim().trim('.').take(MAX_FILE_NAME_LENGTH).trim()
        return cleaned.ifEmpty { DEFAULT_EXPORT_BASE_NAME }
    }

    private fun sanitizeExtension(raw: String): String {
        val cleaned = raw.trim().trimStart('.').lowercase(Locale.US)
            .filter { it in 'a'..'z' || it in '0'..'9' }
            .take(MAX_EXTENSION_LENGTH)
        return cleaned.ifEmpty { EXT_PDF }
    }

    companion object {
        private const val TAG = "FileStorageManager"

        private const val DIR_ORIGINALS = "originals"
        private const val DIR_PROCESSED = "processed"
        private const val DIR_SIGNATURES = "signatures"
        private const val DIR_EXPORTS = "exports"
        private const val DIR_SHARED = "shared"

        private const val PREFIX_ORIGINAL = "orig"
        private const val PREFIX_PROCESSED = "proc"
        private const val PREFIX_SIGNATURE = "sig"

        private const val EXT_JPG = "jpg"
        private const val EXT_PNG = "png"
        private const val EXT_PDF = "pdf"

        private const val ORIGINAL_JPEG_QUALITY = 95
        private const val PROCESSED_JPEG_QUALITY = 92

        /** `loadBitmap` 的默认最长边（像素）。 */
        const val DEFAULT_MAX_DIMENSION = 2048

        /** 导入原图时允许的最长边；超过则按 2 的幂降采样，避免超大图 OOM。 */
        private const val MAX_ORIGINAL_DIMENSION = 8192

        private const val DEFAULT_EXPORT_BASE_NAME = "OmniScan"
        private const val MAX_FILE_NAME_LENGTH = 80
        private const val MAX_EXTENSION_LENGTH = 10
        private const val MAX_PREFIX_LENGTH = 24

        private val ILLEGAL_FILE_NAME_CHARS = charArrayOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')

        private val FILE_TIMESTAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    }
}

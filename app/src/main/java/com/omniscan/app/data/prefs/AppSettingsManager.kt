package com.omniscan.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.PdfPageSize
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.repository.ScanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 应用外观模式。 */
enum class ThemeMode(val displayName: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色模式"),
    DARK("深色模式"),
}

/** 设置中心持久化的全部用户偏好。 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultFilter: FilterType = FilterType.MAGIC_COLOR,
    val defaultPdfPageSize: PdfPageSize = PdfPageSize.A4,
    val defaultJpegQuality: Int = 85,
    val appLockEnabled: Boolean = false,
    val hasPinSet: Boolean = false,
)

/** 本地存储占用统计（单位：字节）。 */
data class StorageStats(
    val scanImageBytes: Long = 0L,
    val exportBytes: Long = 0L,
    val cacheBytes: Long = 0L,
) {
    /** 三类占用之和。 */
    val totalBytes: Long
        get() = scanImageBytes + exportBytes + cacheBytes
}

/**
 * 应用设置、PIN 应用锁与本地备份的统一管理器。
 *
 * 设置通过 [SharedPreferences] 持久化，并用 [StateFlow] 响应式暴露给 Compose。
 * PIN 仅保存固定盐值 + SHA-256 的十六进制摘要，明文 PIN 不落盘、不写日志。
 */
class AppSettingsManager(context: Context) {

    private val appContext: Context = context.applicationContext ?: context
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readSettings())

    /** 当前设置快照；任何 setter 成功后都会立即发射新值。 */
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    // ---------------------------------------------------------------------
    // 设置项
    // ---------------------------------------------------------------------

    @Synchronized
    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _settings.value = _settings.value.copy(themeMode = mode)
    }

    @Synchronized
    fun setDefaultFilter(filter: FilterType) {
        prefs.edit().putString(KEY_DEFAULT_FILTER, filter.name).apply()
        _settings.value = _settings.value.copy(defaultFilter = filter)
    }

    @Synchronized
    fun setDefaultPdfPageSize(pageSize: PdfPageSize) {
        prefs.edit().putString(KEY_DEFAULT_PDF_PAGE_SIZE, pageSize.name).apply()
        _settings.value = _settings.value.copy(defaultPdfPageSize = pageSize)
    }

    @Synchronized
    fun setDefaultJpegQuality(quality: Int) {
        val safeQuality = quality.coerceIn(MIN_JPEG_QUALITY, MAX_JPEG_QUALITY)
        prefs.edit().putInt(KEY_DEFAULT_JPEG_QUALITY, safeQuality).apply()
        _settings.value = _settings.value.copy(defaultJpegQuality = safeQuality)
    }

    /**
     * 设置/更新 4 位数字 PIN。传入的 PIN 只用于本次摘要计算，绝不以明文写入磁盘。
     *
     * @throws IllegalArgumentException PIN 不是 4 位数字。
     */
    @Synchronized
    fun setPin(pin: String) {
        require(isValidPin(pin)) { "PIN 必须是 4 位数字" }
        prefs.edit().putString(KEY_PIN_HASH, hashPin(pin)).apply()
        _settings.value = _settings.value.copy(hasPinSet = true)
    }

    /** 校验 PIN。未设置 PIN、格式错误或摘要不一致时返回 false。 */
    fun verifyPin(pin: String): Boolean {
        if (!isValidPin(pin)) return false
        val storedHash = prefs.getString(KEY_PIN_HASH, null)
            ?.takeIf { it.isNotBlank() }
            ?: return false
        val candidateHash = hashPin(pin)
        return MessageDigest.isEqual(
            storedHash.toByteArray(StandardCharsets.UTF_8),
            candidateHash.toByteArray(StandardCharsets.UTF_8),
        )
    }

    /**
     * 开启/关闭应用锁。未设置 PIN 时开启请求会被忽略，避免出现无法解锁的状态。
     */
    @Synchronized
    fun setAppLockEnabled(enabled: Boolean) {
        val hasPin = hasStoredPin()
        val actualEnabled = enabled && hasPin
        prefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, actualEnabled).apply()
        _settings.value = _settings.value.copy(
            appLockEnabled = actualEnabled,
            hasPinSet = hasPin,
        )
    }

    /** 清除已保存的 PIN，并同步关闭应用锁。 */
    @Synchronized
    fun clearPin() {
        prefs.edit()
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_APP_LOCK_ENABLED, false)
            .apply()
        _settings.value = _settings.value.copy(
            hasPinSet = false,
            appLockEnabled = false,
        )
    }

    // ---------------------------------------------------------------------
    // 本地存储与备份
    // ---------------------------------------------------------------------

    /**
     * 统计本地占用：扫描原图/处理后页面、导出文件与临时缓存。
     *
     * 该方法是阻塞式文件遍历，请在 IO 线程调用。
     */
    fun calculateStorageStats(context: Context): StorageStats {
        val appContext = context.applicationContext ?: context
        val filesDir = appContext.filesDir
        return StorageStats(
            scanImageBytes = directorySize(File(filesDir, DIR_ORIGINALS)) +
                directorySize(File(filesDir, DIR_PROCESSED)),
            exportBytes = directorySize(File(filesDir, DIR_EXPORTS)),
            cacheBytes = directorySize(appContext.cacheDir),
        )
    }

    /**
     * 清理 `cacheDir` 与 `filesDir/exports` 下的全部内容，返回实际释放的字节数。
     *
     * 只删除两个目录的子项，保留目录本身；扫描图片与文档数据库不受影响。
     * 该方法是阻塞式文件操作，请在 IO 线程调用。
     */
    fun clearExportAndCache(context: Context): Long {
        val appContext = context.applicationContext ?: context
        val targets = listOf(
            appContext.cacheDir,
            File(appContext.filesDir, DIR_EXPORTS),
        )
        val before = targets.sumOf(::directorySize)
        targets.forEach { dir ->
            dir.listFiles()?.forEach { child ->
                runCatching { child.deleteRecursively() }
            }
        }
        val after = targets.sumOf(::directorySize)
        return (before - after).coerceAtLeast(0L)
    }

    /**
     * 把全部文档的扫描页面按文档名分目录打包为 ZIP，并在根目录附带 `manifest.json`。
     *
     * 每页优先归档 `processedImagePath`（最终成品），文件缺失时回退 `originalImagePath`；
     * 源文件也缺失时仍保留该页的 manifest 记录并标记 `included=false`，不会让整份备份失败。
     * 先写入同目录临时文件，完成后再替换目标文件，失败不会留下半截备份。
     *
     * @return 写入完成的 [outputFile]（绝对路径）。
     */
    suspend fun exportAllDocumentsZip(
        context: Context,
        repository: ScanRepository,
        outputFile: File,
    ): File = withContext(Dispatchers.IO) {
        val target = outputFile.absoluteFile
        if (target.isDirectory) throw IOException("备份路径是目录: ${target.absolutePath}")
        val parent = target.parentFile
            ?: throw IOException("无效的备份路径: ${outputFile.path}")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("无法创建备份目录: ${parent.absolutePath}")
        }

        val temp = File(parent, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temp))).use { zip ->
                val documents = repository.getDocuments()
                    .mapNotNull { summary -> repository.getDocument(summary.id) }
                val usedDirNames = HashSet<String>(documents.size * 2)
                val manifestDocuments = JSONArray()
                var totalPages = 0
                var archivedImages = 0

                for (document in documents) {
                    val dirName = uniqueArchiveDirName(document, usedDirNames)

                    zip.putNextEntry(ZipEntry("$dirName/"))
                    zip.closeEntry()

                    val pagesArray = JSONArray()
                    document.pages.forEachIndexed { index, page ->
                        totalPages++
                        val pageJson = buildPageJson(page)

                        val processedFile = page.processedImagePath
                            .takeIf { it.isNotBlank() }
                            ?.let(::File)
                            ?.takeIf { it.isFile }
                        val originalFile = page.originalImagePath
                            .takeIf { it.isNotBlank() }
                            ?.let(::File)
                            ?.takeIf { it.isFile }
                        val chosenFile = processedFile ?: originalFile
                        val imageSource = when {
                            processedFile != null -> "processed"
                            originalFile != null -> "original"
                            else -> null
                        }

                        if (chosenFile != null && imageSource != null) {
                            val extension = chosenFile.extension
                                .lowercase(Locale.ROOT)
                                .takeIf(SAFE_EXTENSION::matches)
                                ?: "jpg"
                            val pageNumber = String.format(Locale.US, "%04d", index + 1)
                            val entryName = "$dirName/page_$pageNumber.$extension"
                            zip.putNextEntry(ZipEntry(entryName))
                            try {
                                chosenFile.inputStream().use { input -> input.copyTo(zip) }
                            } finally {
                                zip.closeEntry()
                            }
                            pageJson
                                .put("image", entryName)
                                .put("imageSource", imageSource)
                                .put("included", true)
                            archivedImages++
                        } else {
                            pageJson
                                .put("image", JSONObject.NULL)
                                .put("imageSource", JSONObject.NULL)
                                .put("included", false)
                        }
                        pagesArray.put(pageJson)
                    }

                    manifestDocuments.put(
                        JSONObject()
                            .put("id", document.id)
                            .put("title", document.title)
                            .put("directory", dirName)
                            .put("folderId", document.folderId ?: JSONObject.NULL)
                            .put("tags", document.tags)
                            .put("isPinned", document.isPinned)
                            .put("createdAt", document.createdAt)
                            .put("updatedAt", document.updatedAt)
                            .put("pageCount", document.pages.size)
                            .put("pages", pagesArray),
                    )
                }

                val manifest = JSONObject()
                    .put("formatVersion", MANIFEST_FORMAT_VERSION)
                    .put("app", "OmniScan")
                    .put("appVersion", APP_VERSION)
                    .put("package", context.packageName)
                    .put("exportedAt", System.currentTimeMillis())
                    .put("documentCount", manifestDocuments.length())
                    .put("pageCount", totalPages)
                    .put("archivedImageCount", archivedImages)
                    .put("documents", manifestDocuments)
                zip.putNextEntry(ZipEntry(MANIFEST_FILE_NAME))
                zip.write(manifest.toString(2).toByteArray(StandardCharsets.UTF_8))
                zip.closeEntry()
            }

            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            target
        } catch (t: Throwable) {
            runCatching { if (temp.exists()) temp.delete() }
            throw if (t is IOException) t else IOException("生成 ZIP 备份失败: ${target.name}", t)
        }
    }

    // ---------------------------------------------------------------------
    // 内部实现
    // ---------------------------------------------------------------------

    private fun readSettings(): AppSettings {
        val themeMode = prefs.getString(KEY_THEME_MODE, null)
            ?.let { saved -> ThemeMode.entries.firstOrNull { it.name == saved } }
            ?: ThemeMode.SYSTEM
        val defaultFilter = prefs.getString(KEY_DEFAULT_FILTER, null)
            ?.let { saved -> FilterType.entries.firstOrNull { it.name == saved } }
            ?: FilterType.MAGIC_COLOR
        val defaultPageSize = prefs.getString(KEY_DEFAULT_PDF_PAGE_SIZE, null)
            ?.let { saved -> PdfPageSize.entries.firstOrNull { it.name == saved } }
            ?: PdfPageSize.A4
        val jpegQuality = prefs.getInt(KEY_DEFAULT_JPEG_QUALITY, DEFAULT_JPEG_QUALITY)
            .coerceIn(MIN_JPEG_QUALITY, MAX_JPEG_QUALITY)
        val hasPin = hasStoredPin()
        return AppSettings(
            themeMode = themeMode,
            defaultFilter = defaultFilter,
            defaultPdfPageSize = defaultPageSize,
            defaultJpegQuality = jpegQuality,
            appLockEnabled = hasPin && prefs.getBoolean(KEY_APP_LOCK_ENABLED, false),
            hasPinSet = hasPin,
        )
    }

    private fun hasStoredPin(): Boolean =
        !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()

    private fun uniqueArchiveDirName(
        document: ScanDocument,
        usedLowercaseNames: MutableSet<String>,
    ): String {
        val base = sanitizeArchiveDirName(
            raw = document.title,
            fallback = "未命名扫描_${document.id}",
        )
        var candidate = base
        var suffix = 2
        while (!usedLowercaseNames.add(candidate.lowercase(Locale.ROOT))) {
            candidate = "${base}_$suffix"
            suffix++
        }
        return candidate
    }

    companion object {
        /** PIN 固定长度。 */
        const val PIN_LENGTH: Int = 4

        /** 允许的 JPEG 质量范围。 */
        const val MIN_JPEG_QUALITY: Int = 1
        const val MAX_JPEG_QUALITY: Int = 100

        /** 默认 JPEG 质量。 */
        const val DEFAULT_JPEG_QUALITY: Int = 85

        private const val PREFS_NAME = "omniscan_app_settings"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DEFAULT_FILTER = "default_filter"
        private const val KEY_DEFAULT_PDF_PAGE_SIZE = "default_pdf_page_size"
        private const val KEY_DEFAULT_JPEG_QUALITY = "default_jpeg_quality"
        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_PIN_HASH = "app_lock_pin_hash"

        /** 固定盐值；与 PIN 拼接后做 SHA-256，绝不明文保存 PIN。 */
        private const val PIN_HASH_SALT = "OmniScan::AppLock::PIN::v2::2025-01-01::fixed-salt"
        private const val HEX_DIGITS = "0123456789abcdef"

        // 与 FileStorageManager 的目录布局保持一致。
        private const val DIR_ORIGINALS = "originals"
        private const val DIR_PROCESSED = "processed"
        private const val DIR_EXPORTS = "exports"

        private const val MANIFEST_FILE_NAME = "manifest.json"
        private const val MANIFEST_FORMAT_VERSION = 1
        private const val APP_VERSION = "2.0.0"
        private const val MAX_ARCHIVE_DIR_LENGTH = 80
        private const val ILLEGAL_ARCHIVE_CHARS = "\\/:*?\"<>|"
        private val SAFE_EXTENSION = Regex("[a-z0-9]{1,5}")

        /** 校验是否为 4 位 ASCII 数字 PIN。 */
        fun isValidPin(pin: String): Boolean =
            pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

        private fun hashPin(pin: String): String =
            sha256Hex(PIN_HASH_SALT + pin)

        private fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(StandardCharsets.UTF_8))
            val result = StringBuilder(digest.size * 2)
            for (byte in digest) {
                val unsigned = byte.toInt() and 0xFF
                result.append(HEX_DIGITS[unsigned ushr 4])
                result.append(HEX_DIGITS[unsigned and 0x0F])
            }
            return result.toString()
        }

        private fun directorySize(dir: File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return runCatching {
                dir.walkTopDown()
                    .filter { it.isFile }
                    .sumOf { it.length() }
            }.getOrDefault(0L)
        }

        private fun sanitizeArchiveDirName(raw: String, fallback: String): String {
            val cleaned = buildString(raw.length) {
                for (ch in raw) {
                    if (ch.code < 0x20 || ch in ILLEGAL_ARCHIVE_CHARS) {
                        append('_')
                    } else {
                        append(ch)
                    }
                }
            }
                .trim()
                .trimEnd('.', ' ')
                .take(MAX_ARCHIVE_DIR_LENGTH)
                .trim()
                .trimEnd('.', ' ')
            return cleaned.ifEmpty { fallback }
        }
    }
}

/** 页面元数据只包含 JSON 安全的基础字段，不写入任何本机绝对路径。 */
private fun buildPageJson(page: com.omniscan.app.data.model.ScanPage): JSONObject =
    JSONObject()
        .put("pageId", page.id)
        .put("pageIndex", page.pageIndex)
        .put("filterType", page.filterType.name)
        .put("rotationDeg", page.rotationDeg)
        .put("brightness", page.brightness.toDouble())
        .put("contrast", page.contrast.toDouble())
        .put("ocrText", page.ocrText)
        .put("createdAt", page.createdAt)

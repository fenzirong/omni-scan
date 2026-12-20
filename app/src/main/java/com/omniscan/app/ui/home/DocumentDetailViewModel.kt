package com.omniscan.app.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.omniscan.app.data.model.ExportOptions
import com.omniscan.app.data.model.PdfPageSize
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.model.WatermarkConfig
import com.omniscan.app.data.repository.ScanRepository
import com.omniscan.app.engine.cv.PageComposer
import com.omniscan.app.engine.ocr.OcrEngine
import com.omniscan.app.engine.pdf.PdfEngine
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 整份文档 OCR 提取弹窗的进度与结果。 */
data class OcrDialogState(
    val visible: Boolean = false,
    val running: Boolean = false,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val text: String = "",
    val error: String? = null,
)

/** 一次性分享请求；[id] 用于让界面区分连续两次导出。 */
data class ShareRequest(
    val uris: List<Uri>,
    val mimeType: String,
    val title: String,
    val id: Long = System.nanoTime(),
)

/** 导出弹窗中用户可配置的 PDF 参数。 */
data class PdfExportSettings(
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val jpegQuality: Int = 85,
    val passwordEnabled: Boolean = false,
    val password: String = "",
    val watermarkEnabled: Boolean = false,
    val watermarkText: String = WatermarkConfig().text,
)

/** 文档详情页的完整 UI 状态。 */
data class DocumentDetailUiState(
    val documentId: Long = 0L,
    val document: ScanDocument? = null,
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val busyLabel: String? = null,
    val errorMessage: String? = null,
    val message: String? = null,
    val ocr: OcrDialogState = OcrDialogState(),
    val exportInProgress: String? = null,
    val shareRequest: ShareRequest? = null,
) {
    val pages: List<ScanPage>
        get() = document?.pages
            ?.sortedWith(compareBy<ScanPage> { it.pageIndex }.thenBy { it.id })
            .orEmpty()

    val ocrPageCount: Int
        get() = pages.count { it.ocrText.isNotBlank() }
}

/**
 * 文档详情 ViewModel：页面重排/旋转/删除、标题重命名、整份 OCR、PDF/长图/JPG/TXT 导出。
 *
 * 所有位图与 PDF 的重活都在 IO/Default 调度器执行；[OcrEngine] 与 [PdfEngine] 的实例随
 * ViewModel 生命周期复用，并在 [onCleared] 中释放 OCR 识别器。
 */
class DocumentDetailViewModel(
    private val repository: ScanRepository,
    context: Context,
    val documentId: Long,
    private val pdfEngine: PdfEngine = PdfEngine(context.applicationContext),
    private val ocrEngine: OcrEngine = OcrEngine(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(DocumentDetailUiState(documentId = documentId))
    val uiState: StateFlow<DocumentDetailUiState> = _uiState.asStateFlow()

    private var observeJob: Job? = null
    private var ocrJob: Job? = null

    init {
        observeDocument()
    }

    private fun observeDocument() {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            flow { emitAll(repository.observeDocumentWithPages(documentId)) }
                .catch { throwable ->
                    _uiState.update { state ->
                        if (state.document == null) {
                            state.copy(
                                isLoading = false,
                                errorMessage = "加载文档失败：${throwable.readableMessage()}",
                            )
                        } else {
                            state.copy(
                                isLoading = false,
                                message = "同步文档失败：${throwable.readableMessage()}",
                            )
                        }
                    }
                }
                .collect { document ->
                    _uiState.update { state ->
                        state.copy(
                            document = document,
                            isLoading = false,
                            errorMessage = when {
                                document != null -> null
                                state.errorMessage?.startsWith("加载文档失败") == true -> state.errorMessage
                                else -> "文档不存在或已被删除"
                            },
                        )
                    }
                }
        }
    }

    fun retryLoad() {
        if (_uiState.value.isBusy) return
        observeDocument()
    }

    // ---------------------------------------------------------------------------------------------
    // 标题 / 页面操作
    // ---------------------------------------------------------------------------------------------

    fun renameDocument(newTitle: String) {
        val title = newTitle.trim()
        if (title.isEmpty()) {
            showMessage("文档标题不能为空")
            return
        }
        val document = currentDocument() ?: return
        if (title == document.title) return
        runDocumentOperation("正在保存标题…") {
            repository.renameDocument(document.id, title)
            _uiState.update { it.copy(message = "标题已更新") }
        }
    }

    /** [offset] 为 -1 时上移一位，为 +1 时下移一位。 */
    fun movePage(pageId: Long, offset: Int) {
        val document = currentDocument() ?: return
        if (offset == 0) return
        val ordered = _uiState.value.pages.toMutableList()
        val fromIndex = ordered.indexOfFirst { it.id == pageId }
        if (fromIndex < 0) return
        val toIndex = (fromIndex + offset).coerceIn(0, ordered.lastIndex)
        if (toIndex == fromIndex) return

        val moved = ordered.removeAt(fromIndex)
        ordered.add(toIndex, moved)
        val orderedIds = ordered.map { it.id }
        if (orderedIds.any { it <= 0L }) {
            showMessage("页面尚未保存完成，请稍后再试")
            return
        }

        runDocumentOperation("正在调整页面顺序…") {
            repository.reorderPages(document.id, orderedIds)
        }
    }

    /**
     * 顺时针旋转 90°：同时把旋转结果写入新的处理后图片并更新 [ScanPage.rotationDeg]。
     * 这样 PDF 导出引擎读取 processedImagePath 时就能得到实际旋转后的页面。
     */
    fun rotatePage(pageId: Long) {
        val page = _uiState.value.pages.firstOrNull { it.id == pageId } ?: return
        runDocumentOperation("正在旋转第 ${page.pageIndex + 1} 页…") {
            val sourcePath = preferredExistingPath(page)
            val sourceBitmap = withContext(Dispatchers.IO) {
                repository.storage.loadBitmap(sourcePath, ROTATE_MAX_DIMENSION)
            } ?: throw IOException("无法读取第 ${page.pageIndex + 1} 页图片")

            var rotated: Bitmap? = null
            try {
                val rotatedBitmap = withContext(Dispatchers.Default) {
                    val matrix = Matrix().apply { postRotate(90f) }
                    Bitmap.createBitmap(
                        sourceBitmap,
                        0,
                        0,
                        sourceBitmap.width,
                        sourceBitmap.height,
                        matrix,
                        true,
                    )
                }
                rotated = rotatedBitmap
                val savedPath = withContext(Dispatchers.IO) {
                    repository.storage.saveProcessedBitmap(rotatedBitmap, ROTATE_JPEG_QUALITY)
                }
                if (savedPath.isBlank()) throw IOException("保存旋转后的页面失败")
                val nextRotation = ((page.rotationDeg + 90) % 360 + 360) % 360
                repository.updatePage(
                    page.copy(
                        processedImagePath = savedPath,
                        rotationDeg = nextRotation,
                    ),
                )
            } finally {
                if (rotated != null && rotated !== sourceBitmap && !rotated.isRecycled) {
                    rotated.recycle()
                }
                if (!sourceBitmap.isRecycled) sourceBitmap.recycle()
            }
        }
    }

    fun deletePage(pageId: Long) {
        currentDocument() ?: return
        runDocumentOperation("正在删除页面…") {
            repository.deletePage(pageId)
            _uiState.update { it.copy(message = "页面已删除") }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 整份文档 OCR
    // ---------------------------------------------------------------------------------------------

    fun runOcr() {
        val state = _uiState.value
        val document = state.document ?: return
        val pages = state.pages
        if (pages.isEmpty()) {
            showMessage("文档还没有页面，无法提取文字")
            return
        }
        if (state.isBusy || state.exportInProgress != null || state.ocr.running) {
            showMessage("当前有任务正在进行，请稍候")
            return
        }

        ocrJob?.cancel()
        val total = pages.size
        _uiState.update {
            it.copy(
                ocr = OcrDialogState(
                    visible = true,
                    running = true,
                    currentPage = 0,
                    totalPages = total,
                ),
            )
        }

        ocrJob = viewModelScope.launch {
            try {
                val texts = ArrayList<String>(total)
                for ((index, page) in pages.withIndex()) {
                    ensureActive()
                    _uiState.update { current ->
                        current.copy(
                            ocr = current.ocr.copy(
                                visible = true,
                                running = true,
                                currentPage = index + 1,
                                totalPages = total,
                                error = null,
                            ),
                        )
                    }

                    val sourcePath = preferredExistingPath(page)
                    val result = ocrEngine.recognizeFile(sourcePath)
                    val recognizedText = result.fullText.trim()
                    repository.updatePage(page.copy(ocrText = recognizedText))
                    texts.add(recognizedText)
                }

                val mergedText = mergeOcrText(texts)
                _uiState.update { current ->
                    current.copy(
                        ocr = OcrDialogState(
                            visible = true,
                            running = false,
                            currentPage = total,
                            totalPages = total,
                            text = mergedText,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                _uiState.update { current ->
                    current.copy(
                        ocr = current.ocr.copy(
                            running = false,
                            error = "识别未完成：${throwable.readableMessage()}",
                        ),
                    )
                }
            }
        }
    }

    fun cancelOcr() {
        ocrJob?.cancel()
        ocrJob = null
        _uiState.update { it.copy(ocr = OcrDialogState()) }
    }

    fun dismissOcrDialog() {
        if (_uiState.value.ocr.running) {
            cancelOcr()
        } else {
            _uiState.update { it.copy(ocr = OcrDialogState()) }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 导出与分享
    // ---------------------------------------------------------------------------------------------

    /** 导出 PDF，支持纸张、JPEG 质量、密码与防盗用水印。 */
    fun exportPdf(settings: PdfExportSettings) {
        val document = currentDocument() ?: return
        val pages = _uiState.value.pages
        if (pages.isEmpty()) {
            showMessage("文档还没有页面，无法导出 PDF")
            return
        }
        if (settings.passwordEnabled && settings.password.isBlank()) {
            showMessage("请输入 PDF 打开密码，或关闭密码保护")
            return
        }
        if (settings.watermarkEnabled && settings.watermarkText.isBlank()) {
            showMessage("请输入防盗用水印文字，或关闭水印")
            return
        }
        if (!beginExport("正在生成 PDF…")) return

        val quality = settings.jpegQuality.coerceIn(1, 100)
        val options = ExportOptions(
            pageSize = settings.pageSize,
            jpegQuality = quality,
            password = if (settings.passwordEnabled) settings.password else null,
            embedOcrText = true,
            watermark = if (settings.watermarkEnabled) {
                WatermarkConfig(enabled = true, text = settings.watermarkText.trim())
            } else {
                null
            },
        )

        viewModelScope.launch {
            try {
                val baseName = exportBaseName(document.title)
                val outputFile = withContext(Dispatchers.IO) {
                    repository.storage.createExportFile(baseName, "pdf")
                }
                val exported = pdfEngine.exportPagesToPdf(pages, outputFile, options)
                val uri = withContext(Dispatchers.IO) {
                    repository.storage.getShareUri(exported)
                }
                _uiState.update {
                    it.copy(
                        shareRequest = ShareRequest(
                            uris = listOf(uri),
                            mimeType = "application/pdf",
                            title = "${document.title}.pdf",
                        ),
                        message = "PDF 已生成，正在打开分享…",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                _uiState.update {
                    it.copy(message = "导出 PDF 失败：${throwable.readableMessage()}")
                }
            } finally {
                _uiState.update { it.copy(exportInProgress = null) }
            }
        }
    }

    /** 使用 [PageComposer.stitchLongImage] 拼接全部页面为一张高清长图并分享。 */
    fun exportLongImage() {
        val document = currentDocument() ?: return
        val pages = _uiState.value.pages
        if (pages.isEmpty()) {
            showMessage("文档还没有页面，无法生成拼接长图")
            return
        }
        if (!beginExport("正在拼接长图…")) return

        viewModelScope.launch {
            val bitmaps = ArrayList<Bitmap>(pages.size)
            var stitched: Bitmap? = null
            try {
                for ((index, page) in pages.withIndex()) {
                    ensureActive()
                    _uiState.update {
                        it.copy(exportInProgress = "正在读取第 ${index + 1}/${pages.size} 页…")
                    }
                    val sourcePath = preferredExistingPath(page)
                    val bitmap = withContext(Dispatchers.IO) {
                        repository.storage.loadBitmap(sourcePath, LONG_IMAGE_SOURCE_MAX_DIMENSION)
                    } ?: throw IOException("无法读取第 ${index + 1} 页图片")
                    bitmaps.add(bitmap)
                }

                _uiState.update { it.copy(exportInProgress = "正在拼接长图…") }
                val stitchedBitmap = withContext(Dispatchers.Default) {
                    PageComposer.stitchLongImage(
                        bitmaps = bitmaps.toList(),
                        maxWidth = LONG_IMAGE_WIDTH,
                        spacingPx = LONG_IMAGE_SPACING,
                    )
                }
                stitched = stitchedBitmap
                if (stitchedBitmap.width <= 1 && stitchedBitmap.height <= 1) {
                    throw IOException("长图拼接失败，页面图片可能已失效")
                }

                val savedPath = withContext(Dispatchers.IO) {
                    repository.storage.saveProcessedBitmap(stitchedBitmap, LONG_IMAGE_JPEG_QUALITY)
                }
                if (savedPath.isBlank()) throw IOException("保存长图失败")
                val savedFile = File(savedPath)
                if (!savedFile.isFile) throw IOException("保存长图失败：文件不存在")
                val uri = withContext(Dispatchers.IO) {
                    repository.storage.getShareUri(savedFile)
                }
                _uiState.update {
                    it.copy(
                        shareRequest = ShareRequest(
                            uris = listOf(uri),
                            mimeType = "image/jpeg",
                            title = "${document.title}_长图.jpg",
                        ),
                        message = "长图已生成，正在打开分享…",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                _uiState.update {
                    it.copy(message = "生成长图失败：${throwable.readableMessage()}")
                }
            } finally {
                bitmaps.forEach { bitmap ->
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                stitched?.let { bitmap ->
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                _uiState.update { it.copy(exportInProgress = null) }
            }
        }
    }

    /** 逐页导出高质量 JPEG 到导出目录，并一次性分享全部图片。 */
    fun exportAllJpg() {
        val document = currentDocument() ?: return
        val pages = _uiState.value.pages
        if (pages.isEmpty()) {
            showMessage("文档还没有页面，无法导出 JPG")
            return
        }
        if (!beginExport("正在导出高清 JPG…")) return

        viewModelScope.launch {
            val shareUris = ArrayList<Uri>(pages.size)
            try {
                val baseName = exportBaseName(document.title)
                for ((index, page) in pages.withIndex()) {
                    ensureActive()
                    _uiState.update {
                        it.copy(exportInProgress = "正在导出第 ${index + 1}/${pages.size} 张 JPG…")
                    }
                    val sourcePath = preferredExistingPath(page)
                    val bitmap = withContext(Dispatchers.IO) {
                        repository.storage.loadBitmap(sourcePath, JPG_EXPORT_MAX_DIMENSION)
                    } ?: throw IOException("无法读取第 ${index + 1} 页图片")

                    try {
                        val pageSuffix = String.format(Locale.US, "JPG_%02d", index + 1)
                        val outputFile = withContext(Dispatchers.IO) {
                            repository.storage.createExportFile("${baseName}_$pageSuffix", "jpg")
                        }
                        withContext(Dispatchers.IO) {
                            FileOutputStream(outputFile).use { output ->
                                val compressed = bitmap.compress(
                                    Bitmap.CompressFormat.JPEG,
                                    JPG_EXPORT_QUALITY,
                                    output,
                                )
                                if (!compressed) {
                                    throw IOException("第 ${index + 1} 页 JPEG 编码失败")
                                }
                                output.flush()
                            }
                            if (outputFile.length() <= 0L) {
                                throw IOException("第 ${index + 1} 页 JPG 文件为空")
                            }
                        }
                        val uri = withContext(Dispatchers.IO) {
                            repository.storage.getShareUri(outputFile)
                        }
                        shareUris.add(uri)
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }

                if (shareUris.isEmpty()) throw IOException("没有可分享的 JPG 文件")
                _uiState.update {
                    it.copy(
                        shareRequest = ShareRequest(
                            uris = shareUris.toList(),
                            mimeType = "image/jpeg",
                            title = "${document.title}_高清JPG",
                        ),
                        message = "已导出 ${shareUris.size} 张高清 JPG，正在打开分享…",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                _uiState.update {
                    it.copy(message = "导出 JPG 失败：${throwable.readableMessage()}")
                }
            } finally {
                _uiState.update { it.copy(exportInProgress = null) }
            }
        }
    }

    /** 将弹窗中的合并 OCR 文字导出为 UTF-8 编码的 .txt 并分享。 */
    fun exportOcrText() {
        val text = _uiState.value.ocr.text
        if (text.isBlank()) {
            showMessage("没有可导出的 OCR 文字")
            return
        }
        if (!beginExport("正在保存 TXT…")) return

        val document = currentDocument()
        viewModelScope.launch {
            try {
                val baseName = exportBaseName(
                    title = document?.title ?: "OmniScan文档",
                    suffix = "OCR",
                )
                val outputFile = withContext(Dispatchers.IO) {
                    val file = repository.storage.createExportFile(baseName, "txt")
                    file.writeText(text, Charsets.UTF_8)
                    file
                }
                val uri = withContext(Dispatchers.IO) {
                    repository.storage.getShareUri(outputFile)
                }
                _uiState.update {
                    it.copy(
                        shareRequest = ShareRequest(
                            uris = listOf(uri),
                            mimeType = "text/plain",
                            title = "${document?.title ?: "扫描文档"}_OCR.txt",
                        ),
                        message = "TXT 已生成，正在打开分享…",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                _uiState.update {
                    it.copy(message = "导出 TXT 失败：${throwable.readableMessage()}")
                }
            } finally {
                _uiState.update { it.copy(exportInProgress = null) }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 一次性状态清理
    // ---------------------------------------------------------------------------------------------

    fun showMessage(message: String) {
        _uiState.update { it.copy(message = message) }
    }

    fun consumeMessage(message: String) {
        _uiState.update { state ->
            if (state.message == message) state.copy(message = null) else state
        }
    }

    fun consumeShareRequest(id: Long) {
        _uiState.update { state ->
            if (state.shareRequest?.id == id) state.copy(shareRequest = null) else state
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 内部工具
    // ---------------------------------------------------------------------------------------------

    private fun currentDocument(): ScanDocument? {
        val document = _uiState.value.document
        if (document == null) showMessage("文档尚未加载完成")
        return document
    }

    private fun runDocumentOperation(label: String, block: suspend () -> Unit) {
        val state = _uiState.value
        if (state.isBusy || state.exportInProgress != null || state.ocr.running) {
            showMessage("当前有任务正在进行，请稍候")
            return
        }
        _uiState.update { it.copy(isBusy = true, busyLabel = label) }
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                _uiState.update {
                    it.copy(message = "操作失败：${throwable.readableMessage()}")
                }
            } finally {
                _uiState.update { it.copy(isBusy = false, busyLabel = null) }
            }
        }
    }

    private fun beginExport(label: String): Boolean {
        val state = _uiState.value
        if (state.isBusy || state.exportInProgress != null || state.ocr.running) {
            showMessage("当前有任务正在进行，请稍候")
            return false
        }
        _uiState.update { it.copy(exportInProgress = label) }
        return true
    }

    private fun preferredExistingPath(page: ScanPage): String {
        val processed = page.processedImagePath.trim()
        if (processed.isNotEmpty() && File(processed).isFile) return processed
        val original = page.originalImagePath.trim()
        if (original.isNotEmpty() && File(original).isFile) return original
        return processed.ifEmpty { original }
    }

    private fun mergeOcrText(texts: List<String>): String =
        texts.mapIndexed { index, text ->
            buildString {
                append("—— 第 ${index + 1} 页 ——\n")
                append(text.ifBlank { "（本页未识别到文字）" })
            }
        }.joinToString("\n\n")

    private fun exportBaseName(title: String, suffix: String = ""): String {
        val safeTitle = title.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim('_', '.', ' ')
            .take(48)
            .ifEmpty { "OmniScan文档" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date())
        return if (suffix.isBlank()) {
            "${safeTitle}_$stamp"
        } else {
            "${safeTitle}_${suffix}_$stamp"
        }
    }

    private fun Throwable.readableMessage(): String =
        message?.takeIf { it.isNotBlank() } ?: "请稍后重试"

    override fun onCleared() {
        ocrJob?.cancel()
        ocrEngine.close()
        super.onCleared()
    }

    companion object {
        private const val ROTATE_MAX_DIMENSION = 4096
        private const val ROTATE_JPEG_QUALITY = 95
        private const val LONG_IMAGE_SOURCE_MAX_DIMENSION = 1600
        private const val LONG_IMAGE_WIDTH = 1440
        private const val LONG_IMAGE_SPACING = 16
        private const val LONG_IMAGE_JPEG_QUALITY = 92
        private const val JPG_EXPORT_MAX_DIMENSION = 4096
        private const val JPG_EXPORT_QUALITY = 95

        fun factory(
            repository: ScanRepository,
            context: Context,
            documentId: Long,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(DocumentDetailViewModel::class.java)) {
                    return DocumentDetailViewModel(
                        repository = repository,
                        context = context.applicationContext,
                        documentId = documentId,
                    ) as T
                }
                throw IllegalArgumentException("未知的 ViewModel 类型：${modelClass.name}")
            }
        }
    }
}

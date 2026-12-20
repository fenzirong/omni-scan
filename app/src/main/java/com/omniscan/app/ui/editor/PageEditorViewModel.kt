package com.omniscan.app.ui.editor

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.omniscan.app.data.db.DocumentWithPages
import com.omniscan.app.data.db.toDomain
import com.omniscan.app.data.model.AnnotationStroke
import com.omniscan.app.data.model.AnnotationTool
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.PointNorm
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.model.SignatureItem
import com.omniscan.app.data.model.SignaturePlacement
import com.omniscan.app.data.model.WatermarkConfig
import com.omniscan.app.data.repository.ScanRepository
import com.omniscan.app.engine.cv.ImageEnhancer
import com.omniscan.app.engine.cv.PageComposer
import com.omniscan.app.engine.ocr.OcrEngine
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 编辑器底部可展开的功能面板。
 *
 * - [NONE]：仅展示滤镜缩略图条与底部工具栏。
 * - [ADJUST]：亮度 / 对比度 / 旋转 / 重新切边。
 * - [OCR]：离线文字识别结果与编辑。
 * - [ANNOTATE]：荧光笔 / 马赛克 / 画笔。
 */
enum class EditorPanel { NONE, ADJUST, OCR, ANNOTATE }

/** 页面编辑过程中的一次性事件（由界面收集并消费）。 */
sealed interface PageEditorEvent {
    /** 最终渲染结果已入库，界面应回调 onBack()。 */
    data object Saved : PageEditorEvent

    /** 需要以 Snackbar / Toast 形式提示用户的文案。 */
    data class Message(val text: String) : PageEditorEvent
}

/**
 * 当前叠加在页面上的电子签名。
 *
 * @property burned 是否已经“烧录”。烧录后不再显示拖拽手柄，位置与大小随之锁定；
 * 真正的像素合并发生在保存阶段（以及每次预览合成时），因此在此之前修改滤镜、
 * 亮度等参数不会丢失签名图层。
 */
data class ActiveSignature(
    val item: SignatureItem,
    val bitmap: Bitmap,
    val placement: SignaturePlacement,
    val burned: Boolean = false,
)

/**
 * 页面精修界面的完整 UI 状态。
 *
 * 渲染管线分为两级：`原始图 -> ImageEnhancer.processPage -> base -> PageComposer 图层 -> previewBitmap`。
 * 滤镜、亮度、对比度、旋转、切边永远从原始图重新计算（非破坏性），水印 / 签名 / 标注
 * 则是叠加在 base 之上的图层，二者互不覆盖。
 */
data class PageEditorUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val documentId: Long = 0L,
    /** 解析后的真实页面 id；-1 表示尚未解析出目标页。 */
    val pageId: Long = -1L,
    val documentTitle: String = "",
    val pageNumber: Int = 0,
    val pageCount: Int = 0,
    // ---- 非破坏性处理参数 ----
    val filter: FilterType = FilterType.MAGIC_COLOR,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val rotationDeg: Int = 0,
    val corners: CornerPoints = CornerPoints.FULL,
    // ---- OCR ----
    val ocrText: String = "",
    val savedOcrText: String = "",
    val isRecognizing: Boolean = false,
    val ocrError: String? = null,
    // ---- 渲染结果 ----
    val thumbnails: Map<FilterType, Bitmap> = emptyMap(),
    val previewBitmap: Bitmap? = null,
    val isRendering: Boolean = false,
    // ---- 面板 ----
    val activePanel: EditorPanel = EditorPanel.NONE,
    // ---- 水印 ----
    val watermarkDraft: WatermarkConfig = WatermarkConfig(enabled = true),
    /** 已应用到当前页的水印图层；null 表示没有水印。 */
    val appliedWatermark: WatermarkConfig? = null,
    val showWatermarkDialog: Boolean = false,
    // ---- 签名 ----
    val signatures: List<SignatureItem> = emptyList(),
    val signaturePreviews: Map<Long, Bitmap> = emptyMap(),
    val showSignatureDialog: Boolean = false,
    val activeSignature: ActiveSignature? = null,
    // ---- 标注 ----
    val annotationTool: AnnotationTool = AnnotationTool.NONE,
    val highlightColorArgb: Int = PageEditorViewModel.DEFAULT_HIGHLIGHT_COLOR,
    val penColorArgb: Int = PageEditorViewModel.DEFAULT_PEN_COLOR,
    /** 尚未烧录的笔画（可撤销）。 */
    val pendingStrokes: List<AnnotationStroke> = emptyList(),
    /** 已烧录的笔画（不可撤销，保存时写入图片）。 */
    val burnedStrokes: List<AnnotationStroke> = emptyList(),
    // ---- 保存 ----
    val isSaving: Boolean = false,
) {
    /** 当前页上所有可见笔画（已烧录 + 待烧录）。 */
    val allStrokes: List<AnnotationStroke>
        get() = burnedStrokes + pendingStrokes
}

/**
 * 页面精修 ViewModel。
 *
 * 依赖契约：
 * - `ScanRepository.observeDocumentWithPages(documentId)`、`updatePage(page)`、
 *   `observeSignatures()`、`saveSignature(name, bitmap)`、`deleteSignature(signatureId)`；
 * - `ScanRepository.storage.loadBitmap(path)`、`saveProcessedBitmap(bitmap)`；
 * - `ImageEnhancer.processPage(...)`、`PageComposer.applyWatermark/applySignature/applyAnnotations`、
 *   `OcrEngine.recognizeBitmap(...)`。
 *
 * 所有对仓库 / 存储的调用都发生在协程中，因此无论这些接口是 suspend 还是普通函数都能直接工作。
 */
class PageEditorViewModel(
    private val repository: ScanRepository,
    private val ocrEngine: OcrEngine = OcrEngine(),
) : ViewModel() {

    private val _ui = MutableStateFlow(PageEditorUiState())
    val ui: StateFlow<PageEditorUiState> = _ui.asStateFlow()

    private val _events = Channel<PageEditorEvent>(Channel.BUFFERED)
    val events: Flow<PageEditorEvent> = _events.receiveAsFlow()

    // ---- 加载状态 ----
    private var requestedKey: Pair<Long, Long>? = null
    private var loadedKey: Pair<Long, Long>? = null
    private var loadJob: Job? = null

    // ---- 位图所有权 ----
    /** 原始分辨率原图：用于最终全质量重算与保存。 */
    private var originalFull: Bitmap? = null
    /** 交互预览用原图（最长边不超过 PREVIEW_MAX_SIDE）。 */
    private var originalPreview: Bitmap? = null
    /** 最近一次由 ImageEnhancer 计算出的增强底图（预览分辨率）。 */
    @Volatile
    private var baseBitmap: Bitmap? = null
    /** 数据库中最新的页面快照，用于构造更新后的 ScanPage。 */
    private var sourcePage: ScanPage? = null

    // ---- 渲染任务 ----
    private var renderJob: Job? = null
    private var baseDirty = false
    private var layerDirty = false
    private var thumbsJob: Job? = null
    private var ocrJob: Job? = null
    private var saveJob: Job? = null

    init {
        // 订阅签名库；同时为列表项预加载透明 PNG 缩略图。
        viewModelScope.launch {
            repository.observeSignatures()
                .catch { _events.trySend(PageEditorEvent.Message("读取签名库失败")) }
                .collect { items ->
                    _ui.update { state ->
                        val ids = items.map { it.id }.toSet()
                        state.copy(
                            signatures = items,
                            signaturePreviews = state.signaturePreviews.filterKeys { it in ids },
                        )
                    }
                    loadMissingSignaturePreviews(items)
                }
        }
    }

    // =====================================================================
    // 加载
    // =====================================================================

    /**
     * 加载文档并定位目标页。[pageId] 小于等于 0 时取文档的第一页。
     * 重复调用（相同参数）不会重复加载，也不会覆盖正在编辑的内容。
     */
    fun load(documentId: Long, pageId: Long) {
        val key = documentId to pageId
        if (loadedKey == key) return
        loadedKey = key
        requestedKey = key
        loadJob?.cancel()
        // 终止上一页可能仍在进行的渲染，避免旧结果写回新页面状态。
        renderJob?.cancel()
        renderJob = null
        baseDirty = false
        layerDirty = false
        loadJob = viewModelScope.launch {
            _ui.update {
                PageEditorUiState(
                    isLoading = true,
                    documentId = documentId,
                    pageId = -1L,
                    signatures = it.signatures,
                    signaturePreviews = it.signaturePreviews,
                )
            }
            try {
                val document = repository.observeDocumentWithPages(documentId)
                    .first()
                    .asEditorDocument()
                    ?: throw IllegalStateException("文档不存在或已被删除")
                val pages = document.pages.sortedBy { it.pageIndex }
                val target = resolveTargetPage(pages, pageId)
                val original = withContext(Dispatchers.IO) {
                    repository.storage.loadBitmap(target.originalImagePath)
                } ?: throw IllegalStateException("无法读取原始图片，请返回重试")
                val previewOriginal = scaleToMaxSide(original, PREVIEW_MAX_SIDE)

                originalFull = original
                originalPreview = previewOriginal
                sourcePage = target
                baseBitmap = null

                _ui.update { state ->
                    state.copy(
                        isLoading = false,
                        loadError = null,
                        documentId = documentId,
                        pageId = target.id,
                        documentTitle = document.title,
                        pageNumber = pages.indexOfFirst { it.id == target.id } + 1,
                        pageCount = pages.size,
                        filter = target.filterType,
                        brightness = target.brightness.let { if (it.isFinite()) it.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS) else 0f },
                        contrast = target.contrast.let { if (it.isFinite()) it.coerceIn(MIN_CONTRAST, MAX_CONTRAST) else 1f },
                        rotationDeg = normalizeRotation(target.rotationDeg),
                        corners = target.corners,
                        ocrText = target.ocrText,
                        savedOcrText = target.ocrText,
                        thumbnails = emptyMap(),
                        previewBitmap = null,
                        activePanel = EditorPanel.NONE,
                        watermarkDraft = WatermarkConfig(enabled = true),
                        appliedWatermark = null,
                        showWatermarkDialog = false,
                        activeSignature = null,
                        annotationTool = AnnotationTool.NONE,
                        pendingStrokes = emptyList(),
                        burnedStrokes = emptyList(),
                        isRecognizing = false,
                        ocrError = null,
                        isSaving = false,
                    )
                }
                thumbsJob?.cancel()
                thumbsJob = launch { buildThumbnails(previewOriginal, target.corners) }
                kickRender(baseChanged = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _ui.update {
                    it.copy(
                        isLoading = false,
                        loadError = t.message?.takeIf { msg -> msg.isNotBlank() } ?: "页面加载失败，请重试",
                    )
                }
            }
        }
    }

    /** 加载失败后重试。 */
    fun retry() {
        val key = requestedKey ?: return
        loadedKey = null
        load(key.first, key.second)
    }

    /**
     * 仓库可能返回领域模型 [ScanDocument]，也可能直接返回 Room 投影 [DocumentWithPages]；
     * 这里同时兼容两种形态，统一归一化为 [ScanDocument]。
     */
    private fun Any?.asEditorDocument(): ScanDocument? = when (this) {
        is ScanDocument -> this
        is DocumentWithPages -> this.toDomain()
        else -> null
    }

    private fun resolveTargetPage(pages: List<ScanPage>, pageId: Long): ScanPage {
        if (pages.isEmpty()) throw IllegalStateException("文档中没有可编辑的页面")
        return if (pageId > 0L) {
            pages.firstOrNull { it.id == pageId } ?: throw IllegalStateException("页面不存在或已被删除")
        } else {
            pages.first()
        }
    }

    // =====================================================================
    // 渲染管线
    // =====================================================================

    /**
     * 触发一次渲染。同一时刻只有一个渲染协程在运行：
     * 先按最新参数重算底图（如需），再按最新图层合成预览；计算期间到来的任何变更
     * 都会被合并到下一轮循环，因此不会出现旧结果覆盖新结果的问题。
     */
    private fun kickRender(baseChanged: Boolean = false) {
        if (baseChanged) {
            baseDirty = true
            layerDirty = true
        } else {
            layerDirty = true
        }
        if (renderJob?.isActive == true) return
        renderJob = viewModelScope.launch {
            _ui.update { it.copy(isRendering = true) }
            try {
                while (baseDirty || layerDirty) {
                    if (baseDirty) {
                        baseDirty = false
                        val snapshot = _ui.value
                        val source = originalPreview
                        if (source == null || source.isRecycled) {
                            layerDirty = false
                            break
                        }
                        val nextBase = withContext(Dispatchers.Default) {
                            runCatching {
                                ImageEnhancer.processPage(
                                    original = source,
                                    corners = snapshot.corners,
                                    filter = snapshot.filter,
                                    brightness = snapshot.brightness,
                                    contrast = snapshot.contrast,
                                    rotationDeg = snapshot.rotationDeg,
                                )
                            }.getOrNull()
                        }
                        if (nextBase != null) {
                            baseBitmap = nextBase
                            layerDirty = true
                        } else {
                            _events.trySend(PageEditorEvent.Message("图像处理失败，请重试"))
                        }
                    }
                    if (layerDirty) {
                        layerDirty = false
                        val snapshot = _ui.value
                        val base = baseBitmap ?: continue
                        val strokes = snapshot.allStrokes
                        val next = withContext(Dispatchers.Default) {
                            runCatching {
                                composeLayers(base, snapshot.appliedWatermark, snapshot.activeSignature, strokes)
                            }.getOrNull()
                        }
                        if (next != null) {
                            _ui.update { it.copy(previewBitmap = next) }
                        }
                    }
                }
            } finally {
                _ui.update { it.copy(isRendering = false) }
            }
        }
    }

    /**
     * 在增强底图之上依次叠加：水印 -> 标注 -> 签名。
     * 只有本函数创建的中间位图会被回收；[base] 以及返回的位图归调用方所有。
     */
    private fun composeLayers(
        base: Bitmap,
        watermark: WatermarkConfig?,
        signature: ActiveSignature?,
        strokes: List<AnnotationStroke>,
    ): Bitmap {
        var current: Bitmap = base
        fun step(transform: (Bitmap) -> Bitmap) {
            val out = transform(current)
            if (out !== current && current !== base) safeRecycle(current)
            current = out
        }
        if (watermark != null && watermark.enabled && watermark.text.isNotBlank()) {
            step { PageComposer.applyWatermark(it, watermark) }
        }
        if (strokes.isNotEmpty()) {
            step { PageComposer.applyAnnotations(it, strokes) }
        }
        if (signature != null) {
            step { PageComposer.applySignature(it, signature.bitmap, signature.placement) }
        }
        return current
    }

    private suspend fun buildThumbnails(original: Bitmap, corners: CornerPoints) {
        val thumbs = withContext(Dispatchers.Default) {
            val small = scaleToMaxSide(original, THUMB_MAX_SIDE)
            try {
                FilterType.entries.mapNotNull { filter ->
                    runCatching { filter to ImageEnhancer.processPage(small, corners, filter) }.getOrNull()
                }.toMap()
            } finally {
                if (small !== original) safeRecycle(small)
            }
        }
        // 缩略图往往比首张预览更早完成，因此这里只要求页面已完成加载，不要求 previewBitmap 已就绪。
        _ui.update { state ->
            if (state.isLoading) state
            else state.copy(thumbnails = state.thumbnails + thumbs)
        }
    }

    // =====================================================================
    // 滤镜 / 调色 / 旋转 / 切边
    // =====================================================================

    fun selectFilter(filter: FilterType) {
        if (_ui.value.filter == filter || !isReady()) return
        _ui.update { it.copy(filter = filter) }
        kickRender(baseChanged = true)
    }

    /** 亮度滑块：-0.5f..0.5f。 */
    fun setBrightness(value: Float) {
        if (!value.isFinite() || !isReady()) return
        val clamped = value.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        if (clamped == _ui.value.brightness) return
        _ui.update { it.copy(brightness = clamped) }
        kickRender(baseChanged = true)
    }

    /** 对比度滑块：0.5f..2.0f。 */
    fun setContrast(value: Float) {
        if (!value.isFinite() || !isReady()) return
        val clamped = value.coerceIn(MIN_CONTRAST, MAX_CONTRAST)
        if (clamped == _ui.value.contrast) return
        _ui.update { it.copy(contrast = clamped) }
        kickRender(baseChanged = true)
    }

    /** 重置亮度与对比度（不影响滤镜与旋转）。 */
    fun resetTone() {
        if (!isReady()) return
        val s = _ui.value
        if (s.brightness == 0f && s.contrast == 1f) return
        _ui.update { it.copy(brightness = 0f, contrast = 1f) }
        kickRender(baseChanged = true)
    }

    /** 顺时针旋转 90°。 */
    fun rotateRight() = rotatePage(clockwise = true)

    /** 逆时针旋转 90°。 */
    fun rotateLeft() = rotatePage(clockwise = false)

    private fun rotatePage(clockwise: Boolean) {
        if (!isReady()) return
        _ui.update { state ->
            val rotatedSignature = state.activeSignature?.let { active ->
                val p = active.placement
                val (nx, ny) = if (clockwise) {
                    (1f - p.centerYNorm) to p.centerXNorm
                } else {
                    p.centerYNorm to (1f - p.centerXNorm)
                }
                active.copy(
                    placement = p.copy(
                        centerXNorm = nx.coerceIn(0f, 1f),
                        centerYNorm = ny.coerceIn(0f, 1f),
                    ),
                )
            }
            state.copy(
                rotationDeg = (state.rotationDeg + if (clockwise) 90 else 270) % 360,
                // 笔画坐标随页面一起旋转，避免旋转后标注错位。
                pendingStrokes = state.pendingStrokes.map { stroke -> stroke.rotated(clockwise) },
                burnedStrokes = state.burnedStrokes.map { stroke -> stroke.rotated(clockwise) },
                activeSignature = rotatedSignature,
            )
        }
        kickRender(baseChanged = true)
    }

    /** 构造用于“重新切边”的当前页面快照（包含尚未保存的参数与 OCR 文本）。 */
    fun currentPageForRecrop(): ScanPage? {
        val source = sourcePage ?: return null
        val s = _ui.value
        if (s.isLoading || s.pageId <= 0L) return null
        return source.copy(
            filterType = s.filter,
            brightness = s.brightness,
            contrast = s.contrast,
            rotationDeg = s.rotationDeg,
            corners = s.corners,
            ocrText = s.ocrText,
        )
    }

    // =====================================================================
    // 面板切换
    // =====================================================================

    fun togglePanel(panel: EditorPanel) {
        _ui.update { state ->
            val next = if (state.activePanel == panel) EditorPanel.NONE else panel
            state.copy(
                activePanel = next,
                annotationTool = when {
                    next != EditorPanel.ANNOTATE -> AnnotationTool.NONE
                    state.annotationTool == AnnotationTool.NONE -> AnnotationTool.PEN
                    else -> state.annotationTool
                },
            )
        }
    }

    fun closePanel() {
        _ui.update { it.copy(activePanel = EditorPanel.NONE, annotationTool = AnnotationTool.NONE) }
    }

    // =====================================================================
    // OCR
    // =====================================================================

    /** 对当前预览图（含切边、滤镜、标注、签名、水印）执行离线中英文识别。 */
    fun recognizeText() {
        val state = _ui.value
        if (state.isRecognizing || state.isLoading) return
        val target = state.previewBitmap
        if (target == null || target.isRecycled) {
            _events.trySend(PageEditorEvent.Message("页面尚未加载完成，请稍候"))
            return
        }
        ocrJob?.cancel()
        ocrJob = viewModelScope.launch {
            _ui.update { it.copy(isRecognizing = true, ocrError = null, activePanel = EditorPanel.OCR) }
            try {
                val result = ocrEngine.recognizeBitmap(target)
                _ui.update {
                    it.copy(
                        isRecognizing = false,
                        ocrText = result.fullText,
                        ocrError = if (result.fullText.isBlank()) {
                            "未识别到文字，可尝试切换滤镜或提高对比度后重试"
                        } else {
                            null
                        },
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _ui.update {
                    it.copy(isRecognizing = false, ocrError = "识别失败：${t.message ?: "请稍后重试"}")
                }
            }
        }
    }

    fun updateOcrText(text: String) {
        _ui.update { it.copy(ocrText = text) }
    }

    /** 将当前文本框内容写入页面 ocrText（由仓库同步到全文搜索索引）。 */
    fun saveOcrText() {
        val source = sourcePage ?: return
        val text = _ui.value.ocrText.trim()
        viewModelScope.launch {
            try {
                val updated = source.copy(ocrText = text)
                withContext(Dispatchers.IO) { repository.updatePage(updated) }
                sourcePage = updated
                _ui.update { it.copy(ocrText = text, savedOcrText = text, ocrError = null) }
                _events.send(PageEditorEvent.Message("文字已保存到页面，可用于全文搜索"))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _events.send(PageEditorEvent.Message("保存文字失败：${t.message ?: "未知错误"}"))
            }
        }
    }

    // =====================================================================
    // 电子签名
    // =====================================================================

    fun openSignatureDialog() {
        if (!isReady()) return
        _ui.update { it.copy(showSignatureDialog = true, activePanel = EditorPanel.NONE, annotationTool = AnnotationTool.NONE) }
    }

    fun dismissSignatureDialog() {
        _ui.update { it.copy(showSignatureDialog = false) }
    }

    /**
     * 保存手写签名到签名库，并立即作为可拖拽图层叠加到当前页。
     * [bitmap] 为透明背景、已裁剪空白边缘的签名 PNG 位图。
     */
    fun createSignature(name: String, bitmap: Bitmap) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            _events.trySend(PageEditorEvent.Message("签名内容为空，请重新手写"))
            return
        }
        val safeName = name.trim().ifBlank { "我的签名" }
        viewModelScope.launch {
            try {
                // 契约声明返回新签名 id（Long）；若仓库实现直接返回已落库的 SignatureItem 也一并兼容。
                val saved: Any = repository.saveSignature(safeName, bitmap)
                val item: SignatureItem = when (saved) {
                    is SignatureItem -> saved
                    is Long -> runCatching {
                        // 重新订阅一次签名库，取回刚写入的条目（含 imagePath）。
                        repository.observeSignatures().first().firstOrNull { it.id == saved }
                    }.getOrNull() ?: SignatureItem(
                        id = saved,
                        name = safeName,
                        imagePath = "",
                        createdAt = System.currentTimeMillis(),
                    )

                    else -> throw IllegalStateException("签名库返回了未知结果")
                }
                _ui.update { it.copy(signaturePreviews = it.signaturePreviews + (item.id to bitmap)) }
                activateSignature(item, bitmap)
                _events.send(PageEditorEvent.Message("签名已保存到签名库并添加到页面"))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _events.send(PageEditorEvent.Message("签名保存失败：${t.message ?: "未知错误"}"))
            }
        }
    }

    /** 从历史签名库选择一枚签名叠加到当前页。 */
    fun selectSignature(item: SignatureItem) {
        viewModelScope.launch {
            val cached = _ui.value.signaturePreviews[item.id]
            val bitmap = cached ?: withContext(Dispatchers.IO) {
                runCatching { repository.storage.loadBitmap(item.imagePath) }.getOrNull()
            }
            if (bitmap == null || bitmap.isRecycled) {
                _events.send(PageEditorEvent.Message("签名图片加载失败，请重新手写一个"))
                return@launch
            }
            if (cached == null) {
                _ui.update { it.copy(signaturePreviews = it.signaturePreviews + (item.id to bitmap)) }
            }
            activateSignature(item, bitmap)
        }
    }

    private fun activateSignature(item: SignatureItem, bitmap: Bitmap) {
        val existing = _ui.value.activeSignature
        if (existing != null && existing.item.id == item.id && !existing.burned) {
            _ui.update { it.copy(showSignatureDialog = false) }
            return
        }
        val placement = SignaturePlacement(
            signaturePath = item.imagePath,
            centerXNorm = existing?.placement?.centerXNorm ?: DEFAULT_SIGNATURE_X,
            centerYNorm = existing?.placement?.centerYNorm ?: DEFAULT_SIGNATURE_Y,
            widthNorm = existing?.placement?.widthNorm ?: DEFAULT_SIGNATURE_WIDTH,
            rotationDeg = 0f,
        )
        _ui.update {
            it.copy(
                showSignatureDialog = false,
                activeSignature = ActiveSignature(item = item, bitmap = bitmap, placement = placement, burned = false),
            )
        }
        kickRender()
    }

    /** 删除历史签名；如果它正叠加在当前页上，会一并移除。 */
    fun deleteSignature(item: SignatureItem) {
        viewModelScope.launch {
            try {
                repository.deleteSignature(item.id)
                val wasActive = _ui.value.activeSignature?.item?.id == item.id
                _ui.update { state ->
                    state.copy(
                        signatures = state.signatures.filterNot { it.id == item.id },
                        signaturePreviews = state.signaturePreviews - item.id,
                        activeSignature = if (wasActive) null else state.activeSignature,
                    )
                }
                if (wasActive) kickRender()
                _events.send(PageEditorEvent.Message("已删除签名「${item.name}」"))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _events.send(PageEditorEvent.Message("删除签名失败：${t.message ?: "未知错误"}"))
            }
        }
    }

    /**
     * 拖拽 / 缩放签名。参数均为归一化增量：[dxNorm]、[dyNorm] 为相对页面宽高位移，
     * [zoom] 为本次缩放倍率。
     */
    fun transformSignature(dxNorm: Float, dyNorm: Float, zoom: Float) {
        val active = _ui.value.activeSignature ?: return
        if (active.burned) return
        val p = active.placement
        val width = (p.widthNorm * (if (zoom.isFinite() && zoom > 0f) zoom else 1f))
            .coerceIn(MIN_SIGNATURE_WIDTH, MAX_SIGNATURE_WIDTH)
        val cx = (p.centerXNorm + (if (dxNorm.isFinite()) dxNorm else 0f)).coerceIn(0f, 1f)
        val cy = (p.centerYNorm + (if (dyNorm.isFinite()) dyNorm else 0f)).coerceIn(0f, 1f)
        if (width == p.widthNorm && cx == p.centerXNorm && cy == p.centerYNorm) return
        _ui.update { state ->
            val current = state.activeSignature ?: return@update state
            if (current !== active) return@update state
            state.copy(activeSignature = current.copy(placement = p.copy(centerXNorm = cx, centerYNorm = cy, widthNorm = width)))
        }
        kickRender()
    }

    /** 烧录签名：隐藏拖拽手柄并锁定位置 / 大小，保存时写入像素。 */
    fun burnSignature() {
        val active = _ui.value.activeSignature ?: return
        if (active.burned) return
        _ui.update {
            val current = it.activeSignature ?: return@update it
            it.copy(activeSignature = current.copy(burned = true))
        }
        _events.trySend(PageEditorEvent.Message("签名已烧录到页面，位置与大小已锁定"))
    }

    /** 从当前页移除签名（已烧录的签名在保存前仍可移除）。 */
    fun removeSignature() {
        if (_ui.value.activeSignature == null) return
        _ui.update { it.copy(activeSignature = null) }
        kickRender()
        _events.trySend(PageEditorEvent.Message("已从页面移除签名"))
    }

    // =====================================================================
    // 防盗用水印
    // =====================================================================

    fun openWatermarkDialog() {
        if (!isReady()) return
        _ui.update { state ->
            val seed = (state.appliedWatermark ?: state.watermarkDraft).copy(enabled = true)
            state.copy(
                showWatermarkDialog = true,
                activePanel = EditorPanel.NONE,
                annotationTool = AnnotationTool.NONE,
                watermarkDraft = seed,
            )
        }
    }

    fun dismissWatermarkDialog() {
        _ui.update { it.copy(showWatermarkDialog = false) }
    }

    /** 应用水印到当前页（作为图层参与预览与最终保存）。 */
    fun applyWatermark(config: WatermarkConfig) {
        val text = config.text.trim()
        if (text.isEmpty()) {
            _events.trySend(PageEditorEvent.Message("请输入水印文字"))
            return
        }
        val applied = config.copy(
            enabled = true,
            text = text,
            alpha = if (config.alpha.isFinite()) config.alpha.coerceIn(0.02f, 1f) else 0.25f,
            textSizeSp = if (config.textSizeSp.isFinite()) config.textSizeSp.coerceIn(8f, 128f) else 18f,
            angleDeg = if (config.angleDeg.isFinite()) config.angleDeg.coerceIn(-90f, 90f) else -30f,
        )
        _ui.update { it.copy(appliedWatermark = applied, watermarkDraft = applied, showWatermarkDialog = false) }
        kickRender()
        _events.trySend(PageEditorEvent.Message("水印已应用到当前页"))
    }

    /** 移除当前页的水印。 */
    fun removeWatermark() {
        _ui.update { it.copy(appliedWatermark = null, showWatermarkDialog = false) }
        kickRender()
        _events.trySend(PageEditorEvent.Message("已移除水印"))
    }

    // =====================================================================
    // 隐私涂鸦 / 打码 / 荧光笔
    // =====================================================================

    fun selectAnnotationTool(tool: AnnotationTool) {
        _ui.update { state ->
            state.copy(
                annotationTool = tool,
                activePanel = if (tool == AnnotationTool.NONE) state.activePanel else EditorPanel.ANNOTATE,
            )
        }
    }

    fun selectHighlightColor(argb: Int) {
        _ui.update { it.copy(highlightColorArgb = argb) }
    }

    fun selectPenColor(argb: Int) {
        _ui.update { it.copy(penColorArgb = argb) }
    }

    /** 当前工具对应的笔画颜色。 */
    fun annotationColor(tool: AnnotationTool): Int = when (tool) {
        AnnotationTool.HIGHLIGHT -> _ui.value.highlightColorArgb
        AnnotationTool.PEN -> _ui.value.penColorArgb
        else -> 0xFF000000.toInt()
    }

    /** 当前工具对应的笔画宽度（相对页面宽度的比例）。 */
    fun annotationStrokeWidth(tool: AnnotationTool): Float = when (tool) {
        AnnotationTool.HIGHLIGHT -> HIGHLIGHT_WIDTH_NORM
        AnnotationTool.MOSAIC -> MOSAIC_WIDTH_NORM
        AnnotationTool.PEN -> PEN_WIDTH_NORM
        AnnotationTool.NONE -> 0f
    }

    /** 手指抬起后提交一整笔（坐标已归一化到 0..1）。 */
    fun addStroke(stroke: AnnotationStroke) {
        if (stroke.tool == AnnotationTool.NONE || stroke.points.isEmpty()) return
        if (!isReady()) return
        _ui.update { it.copy(pendingStrokes = it.pendingStrokes + stroke) }
        kickRender()
    }

    /** 撤销尚未烧录的最后一笔。 */
    fun undoLastStroke() {
        val pending = _ui.value.pendingStrokes
        if (pending.isEmpty()) return
        _ui.update { it.copy(pendingStrokes = pending.dropLast(1)) }
        kickRender()
    }

    /** 把待处理笔画烧录进页面图层，之后不可再撤销。 */
    fun burnAnnotations() {
        val pending = _ui.value.pendingStrokes
        if (pending.isEmpty()) {
            _events.trySend(PageEditorEvent.Message("没有待烧录的标注"))
            return
        }
        _ui.update {
            it.copy(
                burnedStrokes = it.burnedStrokes + pending,
                pendingStrokes = emptyList(),
            )
        }
        _events.trySend(PageEditorEvent.Message("标注已烧录到页面"))
    }

    // =====================================================================
    // 保存
    // =====================================================================

    /**
     * 以原始分辨率的原图为输入重新执行完整管线（增强 -> 水印 -> 标注 -> 签名），
     * 保存为新的 processedImagePath，更新数据库后发出 [PageEditorEvent.Saved]。
     */
    fun save() {
        val state = _ui.value
        if (state.isSaving || state.isLoading) return
        if (state.pageId <= 0L || state.previewBitmap == null) return
        val source = sourcePage ?: return
        val original = originalFull
        if (original == null || original.isRecycled) {
            _events.trySend(PageEditorEvent.Message("原始图片不可用，无法保存"))
            return
        }
        saveJob = viewModelScope.launch {
            _ui.update { it.copy(isSaving = true) }
            try {
                val snapshot = _ui.value
                val strokes = snapshot.allStrokes
                val signature = snapshot.activeSignature
                val watermark = snapshot.appliedWatermark
                val finalBitmap = withContext(Dispatchers.Default) {
                    val base = ImageEnhancer.processPage(
                        original = original,
                        corners = snapshot.corners,
                        filter = snapshot.filter,
                        brightness = snapshot.brightness,
                        contrast = snapshot.contrast,
                        rotationDeg = snapshot.rotationDeg,
                    )
                    composeLayers(base, watermark, signature, strokes)
                }
                // FileStorageManager.saveProcessedBitmap(bitmap) 生成独立的 proc_*.jpg 并返回绝对路径。
                val newPath: String = withContext(Dispatchers.IO) {
                    repository.storage.saveProcessedBitmap(finalBitmap)
                }
                if (newPath.isBlank()) throw IllegalStateException("图片写入失败")
                val updated = source.copy(
                    processedImagePath = newPath,
                    filterType = snapshot.filter,
                    brightness = snapshot.brightness,
                    contrast = snapshot.contrast,
                    rotationDeg = snapshot.rotationDeg,
                    corners = snapshot.corners,
                    ocrText = snapshot.ocrText.trim(),
                )
                withContext(Dispatchers.IO) { repository.updatePage(updated) }
                sourcePage = updated
                _ui.update {
                    it.copy(
                        isSaving = false,
                        ocrText = updated.ocrText,
                        savedOcrText = updated.ocrText,
                        showSignatureDialog = false,
                        showWatermarkDialog = false,
                    )
                }
                _events.send(PageEditorEvent.Saved)
            } catch (ce: CancellationException) {
                _ui.update { it.copy(isSaving = false) }
                throw ce
            } catch (t: Throwable) {
                _ui.update { it.copy(isSaving = false) }
                _events.send(PageEditorEvent.Message("保存失败：${t.message ?: "未知错误"}"))
            }
        }
    }

    // =====================================================================
    // 内部工具
    // =====================================================================

    private fun isReady(): Boolean = _ui.value.let { !it.isLoading && it.loadError == null && it.pageId > 0L }

    private suspend fun loadMissingSignaturePreviews(items: List<SignatureItem>) {
        for (item in items) {
            if (_ui.value.signaturePreviews.containsKey(item.id)) continue
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { repository.storage.loadBitmap(item.imagePath) }.getOrNull()
            } ?: continue
            _ui.update { state ->
                // 条目可能在加载期间已被删除。
                if (state.signatures.none { it.id == item.id }) state
                else state.copy(signaturePreviews = state.signaturePreviews + (item.id to bitmap))
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { ocrEngine.close() }
        // 仅回收本 ViewModel 独占的原图；预览 / 图层位图可能仍被 Compose 帧引用，交给 GC 处理。
        val full = originalFull
        val preview = originalPreview
        if (preview != null && preview !== full) safeRecycle(preview)
        if (full != null) safeRecycle(full)
        originalFull = null
        originalPreview = null
        baseBitmap = null
    }

    companion object {
        const val DEFAULT_HIGHLIGHT_COLOR: Int = 0xFFFFEB3B.toInt()
        const val DEFAULT_PEN_COLOR: Int = 0xFFE53935.toInt()

        /** 荧光笔可选颜色：黄 / 绿 / 蓝。 */
        val HIGHLIGHT_COLORS: List<Int> = listOf(
            0xFFFFEB3B.toInt(),
            0xFF69F0AE.toInt(),
            0xFF40C4FF.toInt(),
        )

        /** 画笔可选颜色：红 / 蓝 / 黑。 */
        val PEN_COLORS: List<Int> = listOf(
            0xFFE53935.toInt(),
            0xFF1E88E5.toInt(),
            0xFF212121.toInt(),
        )

        const val MIN_BRIGHTNESS = -0.5f
        const val MAX_BRIGHTNESS = 0.5f
        const val MIN_CONTRAST = 0.5f
        const val MAX_CONTRAST = 2.0f

        const val HIGHLIGHT_WIDTH_NORM = 0.030f
        const val MOSAIC_WIDTH_NORM = 0.085f
        const val PEN_WIDTH_NORM = 0.008f

        const val DEFAULT_SIGNATURE_X = 0.72f
        const val DEFAULT_SIGNATURE_Y = 0.82f
        const val DEFAULT_SIGNATURE_WIDTH = 0.28f
        const val MIN_SIGNATURE_WIDTH = 0.06f
        const val MAX_SIGNATURE_WIDTH = 1.0f

        /** 交互预览的最长边：兼顾流畅度与 OCR 识别率。 */
        private const val PREVIEW_MAX_SIDE = 1600

        /** 滤镜缩略图的最长边。 */
        private const val THUMB_MAX_SIDE = 192

        /**
         * 创建 ViewModel 工厂。默认在内部创建一个 [OcrEngine]，并在 ViewModel 销毁时关闭。
         */
        fun factory(
            repository: ScanRepository,
            ocrEngine: OcrEngine = OcrEngine(),
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(PageEditorViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return PageEditorViewModel(repository, ocrEngine) as T
            }
        }

        internal fun normalizeRotation(rotationDeg: Int): Int = ((rotationDeg % 360) + 360) % 360

        /**
         * 按最长边等比缩小位图；输入已足够小或缩放失败时原样返回。
         * 不回收输入位图：调用方仍可能持有它（例如 [originalFull]），返回的新位图由调用方负责回收。
         */
        internal fun scaleToMaxSide(bitmap: Bitmap, maxSide: Int): Bitmap {
            val longest = max(bitmap.width, bitmap.height)
            if (longest <= maxSide || longest <= 0) return bitmap
            val scale = maxSide.toFloat() / longest
            val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            return try {
                Bitmap.createScaledBitmap(bitmap, w, h, true).let { scaled -> if (scaled === bitmap) bitmap else scaled }
            } catch (_: Throwable) {
                bitmap
            }
        }

        internal fun safeRecycle(bitmap: Bitmap?) {
            if (bitmap == null) return
            try {
                if (!bitmap.isRecycled) bitmap.recycle()
            } catch (_: Throwable) {
                // 忽略回收异常：位图最终由 GC 兜底。
            }
        }
    }
}

/** 把一笔标注的归一化坐标按 90° 旋转到新页面坐标系。 */
private fun AnnotationStroke.rotated(clockwise: Boolean): AnnotationStroke = copy(
    points = points.map { p ->
        if (clockwise) {
            PointNorm((1f - p.y).coerceIn(0f, 1f), p.x.coerceIn(0f, 1f))
        } else {
            PointNorm(p.y.coerceIn(0f, 1f), (1f - p.x).coerceIn(0f, 1f))
        }
    },
)

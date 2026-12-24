package com.omniscan.app.ui.tools

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.LayersClear
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.repository.ScanRepository
import com.omniscan.app.engine.cv.AdvancedScannerEngine
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN_SPINE_X = 0.2f
private const val MAX_SPINE_X = 0.8f
private const val MAX_SOURCE_DIMENSION = 2400
private const val PROCESSED_JPEG_QUALITY = 93
private const val SPLIT_PREVIEW_ASPECT = 0.72f

private val SpineCyan = Color(0xFF06B6D4)
private val SpineTagColor = Color(0xFF0E7490)
private val PreviewBackdrop = Color(0xFF101514)

private enum class BusyAction(val label: String) {
    LOADING("正在读取原图…"),
    DETECTING("正在定位书本中缝…"),
    SPLITTING("正在拆分书页…"),
    SAVING("正在保存到文档库…"),
}

/**
 * 一次拆分结果的快照。保存时必须与当前原图、中缝位置和去影开关完全一致，
 * 避免用户拖动中缝或切换开关后误保存旧结果。
 */
private data class SplitResult(
    val source: Bitmap,
    val spineXNorm: Float,
    val removeSpineShadow: Boolean,
    val left: Bitmap,
    val right: Bitmap,
) {
    fun matches(source: Bitmap?, spineXNorm: Float, removeSpineShadow: Boolean): Boolean =
        this.source === source &&
            this.spineXNorm == spineXNorm &&
            this.removeSpineShadow == removeSpineShadow
}

/**
 * 书籍双页拆分界面。
 *
 * 从相册读取摊开的书页照片后，自动调用 [AdvancedScannerEngine.detectBookSpineNorm] 定位中缝；
 * 用户可在预览上左右拖动青蓝色虚线，在 `0.2f..0.8f` 内微调归一化位置，并选择是否去除中缝暗影。
 * 点击「一键拆分为两页」后由 [AdvancedScannerEngine.splitBookPages] 生成左右页并并排预览；
 * 确认无误后保存为包含左、右两页的 [ScanDocument]，再通过回调打开新文档。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookSplitScreen(
    repository: ScanRepository,
    onBack: () -> Unit,
    onOpenDocument: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var source by remember { mutableStateOf<Bitmap?>(null) }
    var autoSpineXNorm by remember { mutableFloatStateOf(0.5f) }
    var spineXNorm by remember { mutableFloatStateOf(0.5f) }
    var removeSpineShadow by remember { mutableStateOf(true) }
    var splitResult by remember { mutableStateOf<SplitResult?>(null) }
    var savedDocumentId by remember { mutableStateOf<Long?>(null) }
    var busyAction by remember { mutableStateOf<BusyAction?>(null) }

    val busy = busyAction != null
    val currentResult = splitResult
    val resultIsCurrent = currentResult != null &&
        currentResult.matches(source, spineXNorm, removeSpineShadow)

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null && busyAction == null) {
            busyAction = BusyAction.LOADING
            scope.launch {
                var failureMessage: String? = null
                try {
                    val bitmap = withContext(Dispatchers.IO) {
                        val savedPath = repository.storage.copyUriToOriginalFile(uri)
                        try {
                            val decoded = repository.storage.loadBitmap(savedPath, MAX_SOURCE_DIMENSION)
                                ?: throw IOException("无法解码所选图片")
                            if (decoded.width < 2 || decoded.height < 1) {
                                if (!decoded.isRecycled) decoded.recycle()
                                throw IOException("图片尺寸过小，无法拆分")
                            }
                            decoded
                        } finally {
                            repository.storage.deleteFileQuietly(savedPath)
                        }
                    }

                    source = bitmap
                    autoSpineXNorm = 0.5f
                    spineXNorm = 0.5f
                    removeSpineShadow = true
                    splitResult = null
                    savedDocumentId = null
                    busyAction = BusyAction.DETECTING

                    val detected = try {
                        withContext(Dispatchers.Default) {
                            AdvancedScannerEngine.detectBookSpineNorm(bitmap)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        0.5f
                    }
                    val safeDetected = detected
                        .takeIf { it.isFinite() }
                        ?.coerceIn(MIN_SPINE_X, MAX_SPINE_X)
                        ?: 0.5f
                    if (source === bitmap) {
                        autoSpineXNorm = safeDetected
                        spineXNorm = safeDetected
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    failureMessage = "读取失败：${t.friendlyMessage("请换一张清晰的书页照片")}"
                } finally {
                    busyAction = null
                }
                failureMessage?.let { snackbarHostState.showSnackbar(it) }
            }
        }
    }

    val openPicker: () -> Unit = {
        if (busyAction == null) picker.launch("image/*")
    }

    val resetSpine: () -> Unit = {
        if (busyAction == null && source != null) {
            spineXNorm = autoSpineXNorm.coerceIn(MIN_SPINE_X, MAX_SPINE_X)
        }
    }

    val splitPages: () -> Unit = split@{
        val bitmap = source ?: return@split
        if (busyAction != null) return@split

        val requestedSpine = spineXNorm.coerceIn(MIN_SPINE_X, MAX_SPINE_X)
        spineXNorm = requestedSpine
        val requestedShadow = removeSpineShadow
        busyAction = BusyAction.SPLITTING

        scope.launch {
            var failureMessage: String? = null
            try {
                val pages = withContext(Dispatchers.Default) {
                    AdvancedScannerEngine.splitBookPages(
                        source = bitmap,
                        spineXNorm = requestedSpine,
                        removeSpineShadow = requestedShadow,
                    )
                }
                if (source === bitmap &&
                    spineXNorm == requestedSpine &&
                    removeSpineShadow == requestedShadow
                ) {
                    splitResult = SplitResult(
                        source = bitmap,
                        spineXNorm = requestedSpine,
                        removeSpineShadow = requestedShadow,
                        left = pages.first,
                        right = pages.second,
                    )
                    savedDocumentId = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failureMessage = "拆分失败：${t.friendlyMessage("请重试或微调中缝位置")}"
            } finally {
                busyAction = null
            }
            failureMessage?.let { snackbarHostState.showSnackbar(it) }
        }
    }

    val saveToLibrary: () -> Unit = save@{
        val bitmap = source ?: return@save
        val result = splitResult
            ?.takeIf { it.matches(bitmap, spineXNorm, removeSpineShadow) }
            ?: return@save
        if (busyAction != null) return@save

        busyAction = BusyAction.SAVING
        scope.launch {
            val savedPaths = ArrayList<String>(4)
            var document: ScanDocument? = null
            var failureMessage: String? = null
            try {
                document = withContext(Dispatchers.IO) {
                    val width = bitmap.width
                    val height = bitmap.height
                    val splitX = (width * result.spineXNorm)
                        .roundToInt()
                        .coerceIn(1, width - 1)

                    // 原始页保留未去影的书页切片；处理后页使用拆分结果。
                    val leftOriginal = saveOriginalRegion(repository, bitmap, 0, splitX, height)
                    savedPaths.add(leftOriginal)
                    val rightOriginal = saveOriginalRegion(
                        repository = repository,
                        source = bitmap,
                        startX = splitX,
                        width = width - splitX,
                        height = height,
                    )
                    savedPaths.add(rightOriginal)

                    val leftProcessed = repository.storage.saveProcessedBitmap(
                        result.left,
                        PROCESSED_JPEG_QUALITY,
                    )
                    savedPaths.add(leftProcessed)
                    val rightProcessed = repository.storage.saveProcessedBitmap(
                        result.right,
                        PROCESSED_JPEG_QUALITY,
                    )
                    savedPaths.add(rightProcessed)

                    val pages = listOf(
                        ScanPage(
                            documentId = 0L,
                            pageIndex = 0,
                            originalImagePath = leftOriginal,
                            processedImagePath = leftProcessed,
                            filterType = FilterType.ORIGINAL,
                        ),
                        ScanPage(
                            documentId = 0L,
                            pageIndex = 1,
                            originalImagePath = rightOriginal,
                            processedImagePath = rightProcessed,
                            filterType = FilterType.ORIGINAL,
                        ),
                    )
                    repository.createDocument(
                        title = "书籍拆分_${fileTimestamp()}",
                        tags = "书籍,双页拆分",
                        pages = pages,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                savedPaths.forEach { repository.storage.deleteFileQuietly(it) }
                failureMessage = "保存失败：${t.friendlyMessage("请稍后重试")}"
            } finally {
                busyAction = null
            }

            val saved = document
            if (saved != null) {
                savedDocumentId = saved.id
                onOpenDocument(saved.id)
            } else {
                failureMessage?.let { snackbarHostState.showSnackbar(it) }
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "书籍双页拆分",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "自动定位中缝，拆出左右两页",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = openPicker,
                        enabled = !busy,
                    ) {
                        Icon(
                            Icons.Rounded.PhotoLibrary,
                            contentDescription = if (source == null) "从相册选择图片" else "更换书页图片",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (source != null) {
                val savedId = savedDocumentId
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 3.dp,
                    shadowElevation = 10.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (savedId != null) {
                                    onOpenDocument(savedId)
                                } else {
                                    saveToLibrary()
                                }
                            },
                            enabled = !busy && (savedId != null || resultIsCurrent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            if (busyAction == BusyAction.SAVING) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    text = busyAction?.label ?: "正在保存到文档库…",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            } else {
                                Icon(
                                    imageVector = if (savedId != null) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        Icons.Rounded.Save
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (savedId != null) "打开已保存文档" else "保存到文档库",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val currentSource = source
            if (currentSource == null) {
                BookSplitEmptyState(
                    busyAction = busyAction,
                    onPick = openPicker,
                )
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    ),
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        SpinePreview(
                            source = currentSource,
                            spineXNorm = spineXNorm,
                            enabled = !busy,
                            onSpineChange = {
                                if (busyAction == null) {
                                    spineXNorm = it.coerceIn(MIN_SPINE_X, MAX_SPINE_X)
                                }
                            },
                            busyLabel = busyAction?.label,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = "左右拖动青蓝色中缝线微调位置（20%–80%），可用下方按钮重置自动检测",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }

                BookSpineControls(
                    removeSpineShadow = removeSpineShadow,
                    busyAction = busyAction,
                    onRemoveSpineShadowChange = { checked ->
                        if (busyAction == null) removeSpineShadow = checked
                    },
                    onResetSpine = resetSpine,
                    onSplit = splitPages,
                )

                if (currentResult != null) {
                    SplitPreviewSection(
                        result = currentResult,
                        stale = !resultIsCurrent,
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "拖动中缝不会修改原图；确认左右页预览后，再保存到文档库。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 页面私有组件
// ---------------------------------------------------------------------------------------------

@Composable
private fun BookSplitEmptyState(
    busyAction: BusyAction?,
    onPick: () -> Unit,
) {
    val busy = busyAction != null
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CallSplit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(38.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "摊开书页，一次拆成两页",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "从相册选择书本摊开的照片，自动定位中缝；可拖动微调、去除暗影，再保存为左右两页文档。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onPick,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        text = busyAction?.label ?: "正在处理…",
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Icon(
                        Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(9.dp))
                    Text("从相册选择书页", fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "照片仅在本机处理，无需上传云端",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 原图与可拖动中缝线。预览容器严格保持图片宽高比，因此归一化坐标可直接映射到画布。
 * 仅当手指落在中缝线附近并水平拖动时消费事件，不影响页面纵向滚动。
 */
@Composable
private fun SpinePreview(
    source: Bitmap,
    spineXNorm: Float,
    enabled: Boolean,
    onSpineChange: (Float) -> Unit,
    busyLabel: String?,
) {
    val sourceImage = remember(source) { source.asImageBitmap() }
    val aspect = (source.width.toFloat() / source.height.coerceAtLeast(1).toFloat())
        .coerceIn(0.1f, 10f)
    val safeSpine = spineXNorm.coerceIn(MIN_SPINE_X, MAX_SPINE_X)
    val currentSpine by rememberUpdatedState(safeSpine)
    val currentOnSpineChange by rememberUpdatedState(onSpineChange)
    val currentEnabled by rememberUpdatedState(enabled)
    val shape = RoundedCornerShape(16.dp)

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val previewHeight = minOf(430.dp, maxWidth / aspect)
        val previewWidth = previewHeight * aspect
        Box(
            modifier = Modifier
                .size(previewWidth, previewHeight)
                .clip(shape)
                .background(PreviewBackdrop),
        ) {
            Image(
                bitmap = sourceImage,
                contentDescription = "摊开的书页原图",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = "中缝分割线，可左右拖动微调"
                        stateDescription = "中缝位置 ${(safeSpine * 100f).roundToInt()}%"
                    }
                    .then(
                        if (enabled) {
                            Modifier.pointerInput(Unit) {
                                var dragging = false
                                val hitHalfWidth = 40.dp.toPx()
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        val width = size.width.toFloat()
                                        dragging = currentEnabled &&
                                            width > 0f &&
                                            abs(offset.x - width * currentSpine) <= hitHalfWidth
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        if (dragging) {
                                            val width = size.width.toFloat()
                                            if (width > 0f) {
                                                change.consume()
                                                val updated = (currentSpine + dragAmount / width)
                                                    .coerceIn(MIN_SPINE_X, MAX_SPINE_X)
                                                currentOnSpineChange(updated)
                                            }
                                        }
                                    },
                                    onDragEnd = { dragging = false },
                                    onDragCancel = { dragging = false },
                                )
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                drawSpineDivider(safeSpine)
            }

            PreviewTag(
                text = "书页原图",
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            )
            PreviewTag(
                text = "中缝 ${(safeSpine * 100f).roundToInt()}%",
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
                highlight = true,
            )

            val overlayLabel = busyLabel
            if (overlayLabel != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(34.dp),
                            color = Color.White,
                            strokeWidth = 3.dp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = overlayLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewTag(
    text: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = if (highlight) {
            SpineTagColor.copy(alpha = 0.92f)
        } else {
            Color.Black.copy(alpha = 0.64f)
        },
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
    }
}

private fun DrawScope.drawSpineDivider(fraction: Float) {
    val x = size.width * fraction.coerceIn(0f, 1f)
    val dashes = PathEffect.dashPathEffect(
        floatArrayOf(10.dp.toPx(), 7.dp.toPx()),
        0f,
    )

    drawLine(
        color = Color.Black.copy(alpha = 0.35f),
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = 6.dp.toPx(),
        cap = StrokeCap.Round,
        pathEffect = dashes,
    )
    drawLine(
        color = SpineCyan,
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
        pathEffect = dashes,
    )

    val centerY = size.height / 2f
    val center = Offset(x, centerY)
    val radius = 22.dp.toPx()
    drawCircle(
        color = Color.Black.copy(alpha = 0.22f),
        radius = radius + 2.dp.toPx(),
        center = Offset(x + 1.dp.toPx(), centerY + 2.dp.toPx()),
    )
    drawCircle(
        color = Color.White,
        radius = radius,
        center = center,
    )
    drawCircle(
        color = SpineCyan,
        radius = radius,
        center = center,
        style = Stroke(width = 2.4.dp.toPx()),
    )

    val arrowStroke = 2.4.dp.toPx()
    val dy = radius * 0.34f
    val innerX = radius * 0.14f
    val outerX = radius * 0.44f
    drawLine(
        color = SpineCyan,
        start = Offset(x - innerX, centerY - dy),
        end = Offset(x - outerX, centerY),
        strokeWidth = arrowStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = SpineCyan,
        start = Offset(x - outerX, centerY),
        end = Offset(x - innerX, centerY + dy),
        strokeWidth = arrowStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = SpineCyan,
        start = Offset(x + innerX, centerY - dy),
        end = Offset(x + outerX, centerY),
        strokeWidth = arrowStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = SpineCyan,
        start = Offset(x + outerX, centerY),
        end = Offset(x + innerX, centerY + dy),
        strokeWidth = arrowStroke,
        cap = StrokeCap.Round,
    )
}

@Composable
private fun BookSpineControls(
    removeSpineShadow: Boolean,
    busyAction: BusyAction?,
    onRemoveSpineShadowChange: (Boolean) -> Unit,
    onResetSpine: () -> Unit,
    onSplit: () -> Unit,
) {
    val busy = busyAction != null
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.LayersClear,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "中缝处理",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "自动定位后可拖动微调，再做拆分",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "去除中缝暗影",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "压平书脊附近阴影与纸面光照梯度",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = removeSpineShadow,
                    onCheckedChange = onRemoveSpineShadowChange,
                    enabled = !busy,
                )
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onResetSpine,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text("重置自动检测", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onSplit,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                if (busyAction == BusyAction.SPLITTING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        text = busyAction?.label ?: "正在拆分书页…",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                } else {
                    Icon(
                        Icons.Rounded.CallSplit,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(9.dp))
                    Text("一键拆分为两页", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SplitPreviewSection(
    result: SplitResult,
    stale: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.CallSplit,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "拆分预览",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (stale) {
                            "设置已变化，下方为上一次拆分结果"
                        } else {
                            "左页在前、右页在后，将以两页文档保存"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "2 页",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            if (stale) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.60f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "中缝或去影设置已更新，请重新点击「一键拆分为两页」后再保存。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SplitPageCard(
                    bitmap = result.left,
                    label = "左页",
                    pageLabel = "第 1 页",
                    dimmed = stale,
                    modifier = Modifier.weight(1f),
                )
                SplitPageCard(
                    bitmap = result.right,
                    label = "右页",
                    pageLabel = "第 2 页",
                    dimmed = stale,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SplitPageCard(
    bitmap: Bitmap,
    label: String,
    pageLabel: String,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
) {
    val pageImage = remember(bitmap) { bitmap.asImageBitmap() }
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier.alpha(if (dimmed) 0.62f else 1f),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(SPLIT_PREVIEW_ASPECT)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = pageImage,
                    contentDescription = "${label}拆分预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp),
                )
            }
            Spacer(Modifier.height(9.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                ) {
                    Text(
                        text = pageLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 文件与错误辅助
// ---------------------------------------------------------------------------------------------

/**
 * 把原图中指定横向区域保存为单页原图。裁剪副本只用于编码，写入后立即回收，
 * 不持有或修改预览中的位图。
 */
private fun saveOriginalRegion(
    repository: ScanRepository,
    source: Bitmap,
    startX: Int,
    width: Int,
    height: Int,
): String {
    val region = Bitmap.createBitmap(source, startX, 0, width, height)
    return try {
        repository.storage.saveOriginalBitmap(region)
    } finally {
        if (region !== source && !region.isRecycled) region.recycle()
    }
}

private fun fileTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun Throwable.friendlyMessage(fallback: String): String =
    message?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

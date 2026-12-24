package com.omniscan.app.ui.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.LayersClear
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.repository.ScanRepository
import com.omniscan.app.engine.cv.AdvancedScannerEngine
import com.omniscan.app.engine.cv.AdvancedScannerEngine.EraseMode
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 试卷去手写界面。
 *
 * 从相册取图后自动执行 [AdvancedScannerEngine.eraseHandwriting]，结果页提供可拖动的
 * 原图/去手写结果分割线、模式切换与强度调节；结果可以保存为新的 [ScanPage] 所属文档，
 * 也可以编码为 JPEG 后通过应用 FileProvider 分享。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamEraserScreen(
    repository: ScanRepository,
    onBack: () -> Unit,
    onOpenDocument: (Long) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var source by remember { mutableStateOf<Bitmap?>(null) }
    var sourcePath by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Bitmap?>(null) }
    var mode by remember { mutableStateOf(EraseMode.COLOR_INK) }
    var strength by remember { mutableFloatStateOf(0.6f) }
    var compareFraction by remember { mutableFloatStateOf(0.5f) }
    var busyLabel by remember { mutableStateOf<String?>(null) }

    val busy = busyLabel != null

    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val runErase: (EraseMode, Float) -> Unit = { targetMode, targetStrength ->
        val bitmap = source
        if (bitmap != null && busyLabel == null) {
            busyLabel = "正在擦除手写…"
            scope.launch {
                try {
                    val output = withContext(Dispatchers.Default) {
                        AdvancedScannerEngine.eraseHandwriting(bitmap, targetMode, targetStrength)
                    }
                    result = output
                    compareFraction = 0.5f
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    snackbarHostState.showSnackbar(
                        "擦除失败：${t.message?.takeIf { it.isNotBlank() } ?: "请换一张图片重试"}",
                    )
                } finally {
                    busyLabel = null
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null && busyLabel == null) {
            busyLabel = "正在读取并擦除手写…"
            scope.launch {
                try {
                    val loaded = withContext(Dispatchers.IO) {
                        val savedPath = repository.storage.copyUriToOriginalFile(uri)
                        val bitmap = repository.storage.loadBitmap(savedPath, 2400)
                            ?: throw IOException("无法解码所选图片")
                        bitmap to savedPath
                    }
                    source = loaded.first
                    sourcePath = loaded.second
                    result = null
                    compareFraction = 0.5f
                    busyLabel = "正在擦除手写…"
                    val output = withContext(Dispatchers.Default) {
                        AdvancedScannerEngine.eraseHandwriting(loaded.first, mode, strength)
                    }
                    result = output
                    compareFraction = 0.5f
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    snackbarHostState.showSnackbar(
                        "读取或处理失败：${t.message?.takeIf { it.isNotBlank() } ?: "请换一张清晰的试卷图片"}",
                    )
                } finally {
                    busyLabel = null
                }
            }
        }
    }

    val saveToLibrary: () -> Unit = save@{
        val erased = result ?: return@save
        val originalPath = sourcePath ?: return@save
        if (busyLabel != null) return@save
        busyLabel = "正在保存到文档库…"
        scope.launch {
            var savedProcessedPath: String? = null
            try {
                val document = withContext(Dispatchers.IO) {
                    val processedPath = repository.storage.saveProcessedBitmap(erased, 93)
                    savedProcessedPath = processedPath
                    val page = ScanPage(
                        documentId = 0L,
                        pageIndex = 0,
                        originalImagePath = originalPath,
                        processedImagePath = processedPath,
                        filterType = FilterType.ORIGINAL,
                    )
                    repository.createDocument(
                        title = "试卷去手写_${fileTimestamp()}",
                        tags = "试卷,去手写",
                        pages = listOf(page),
                    )
                }
                busyLabel = null
                onOpenDocument(document.id)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                savedProcessedPath?.let { repository.storage.deleteFileQuietly(it) }
                busyLabel = null
                showMessage("保存失败：${t.message?.takeIf { it.isNotBlank() } ?: "请稍后重试"}")
            } finally {
                busyLabel = null
            }
        }
    }

    val shareResult: () -> Unit = share@{
        val erased = result ?: return@share
        if (busyLabel != null) return@share
        busyLabel = "正在生成分享图片…"
        scope.launch {
            try {
                val exportedFile = withContext(Dispatchers.IO) {
                    val file = repository.storage.createExportFile("去手写_试卷", "jpg")
                    FileOutputStream(file).use { output ->
                        val ok = erased.compress(Bitmap.CompressFormat.JPEG, 93, output)
                        if (!ok) throw IOException("图片编码失败")
                        output.flush()
                    }
                    if (file.length() <= 0L) throw IOException("导出图片为空")
                    file
                }
                val shareUri = withContext(Dispatchers.IO) {
                    repository.storage.getShareUri(exportedFile)
                }
                busyLabel = null
                shareImageUri(context, shareUri, "分享去手写试卷")
                showMessage("去手写试卷已生成")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                busyLabel = null
                showMessage("分享失败：${t.message?.takeIf { it.isNotBlank() } ?: "请稍后重试"}")
            } finally {
                busyLabel = null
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
                            text = "试卷去手写",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "擦除笔迹，还原空白试卷",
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
                        onClick = { if (!busy) picker.launch("image/*") },
                        enabled = !busy,
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = "从相册选择图片")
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
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 3.dp,
                    shadowElevation = 10.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = shareResult,
                            enabled = result != null && !busy,
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("分享图片", maxLines = 1)
                        }
                        Button(
                            onClick = saveToLibrary,
                            enabled = result != null && !busy,
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("保存到文档库", maxLines = 1)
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
                EraserEmptyState(
                    busyLabel = busyLabel,
                    onPick = { if (!busy) picker.launch("image/*") },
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
                        Box(modifier = Modifier.fillMaxWidth()) {
                            ComparisonPreview(
                                source = currentSource,
                                result = result,
                                fraction = compareFraction,
                                enabled = !busy && result != null,
                                onFractionChange = { compareFraction = it },
                            )
                            if (busyLabel != null) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clip(RoundedCornerShape(16.dp))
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
                                            text = busyLabel ?: "正在处理…",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Compare,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = if (result != null) {
                                    "拖动分割线左右对比：左侧为原图，右侧为去手写结果"
                                } else {
                                    "正在等待擦除结果"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 擦除模式选择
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
                        Text(
                            text = "擦除模式",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "选择需要去除的手写类型，切换后自动重新处理",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            EraseModeCard(
                                mode = EraseMode.COLOR_INK,
                                selected = mode == EraseMode.COLOR_INK,
                                enabled = !busy,
                                onClick = {
                                    if (!busy && mode != EraseMode.COLOR_INK) {
                                        mode = EraseMode.COLOR_INK
                                        runErase(EraseMode.COLOR_INK, strength)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            EraseModeCard(
                                mode = EraseMode.ALL_HANDWRITING,
                                selected = mode == EraseMode.ALL_HANDWRITING,
                                enabled = !busy,
                                onClick = {
                                    if (!busy && mode != EraseMode.ALL_HANDWRITING) {
                                        mode = EraseMode.ALL_HANDWRITING
                                        runErase(EraseMode.ALL_HANDWRITING, strength)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // 擦除强度
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    ),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "擦除强度",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "越高覆盖越充分，纸面漂白也更明显",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = "${(strength * 100f).roundToInt()}%",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Slider(
                            value = strength,
                            onValueChange = { strength = it.coerceIn(0.2f, 1f) },
                            onValueChangeFinished = {
                                if (!busy && source != null) runErase(mode, strength)
                            },
                            enabled = !busy,
                            valueRange = 0.2f..1f,
                            steps = 7,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "轻柔",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = "强力",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
                            Icons.Rounded.AutoFixHigh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "强力模式会参考纸面底色保护高对比度黑色印刷体；若纸面纹理较脏，可先使用彩笔模式。",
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
private fun EraserEmptyState(
    busyLabel: String?,
    onPick: () -> Unit,
) {
    val busy = busyLabel != null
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
                    imageVector = Icons.Rounded.AutoFixHigh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(38.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "还原一张空白试卷",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "从相册选择试卷照片，擦除蓝红彩笔或铅笔手写，保留印刷题目与版面。",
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
                    Text(busyLabel ?: "正在处理…", fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("从相册选择试卷", fontWeight = FontWeight.SemiBold)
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
 * 原图 / 去手写结果前后对比。右侧结果通过裁剪从分割线绘制到右边缘，
 * 拖动任意位置可跳跃移动分割线，水平拖动则可连续微调。
 */
@Composable
private fun ComparisonPreview(
    source: Bitmap,
    result: Bitmap?,
    fraction: Float,
    enabled: Boolean,
    onFractionChange: (Float) -> Unit,
) {
    val sourceImage = remember(source) { source.asImageBitmap() }
    val resultImage = remember(result) { result?.asImageBitmap() }
    val aspect = (source.width.toFloat() / source.height.toFloat()).coerceAtLeast(0.05f)
    val safeFraction = fraction.coerceIn(0f, 1f)
    val currentFraction by rememberUpdatedState(safeFraction)
    val currentOnChange by rememberUpdatedState(onFractionChange)
    val shape = RoundedCornerShape(16.dp)

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val previewWidth = minOf(maxWidth, 430.dp * aspect)
        val previewHeight = previewWidth / aspect
        Box(
            modifier = Modifier
                .size(previewWidth, previewHeight)
                .clip(shape)
                .background(Color(0xFF101514)),
        ) {
            Image(
                bitmap = sourceImage,
                contentDescription = "原始试卷",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            if (resultImage != null) {
                Image(
                    bitmap = resultImage,
                    contentDescription = "去手写后的空白试卷",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            clipRect(left = size.width * safeFraction) {
                                this@drawWithContent.drawContent()
                            }
                        },
                )
            }

            if (resultImage != null) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (enabled) {
                                Modifier.pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { offset ->
                                            if (size.width > 0) {
                                                currentOnChange((offset.x / size.width).coerceIn(0f, 1f))
                                            }
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            if (size.width > 0) {
                                                currentOnChange(
                                                    (currentFraction + dragAmount.x / size.width).coerceIn(0f, 1f),
                                                )
                                            }
                                        },
                                    )
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    drawComparisonDivider(safeFraction)
                }
            }

            PreviewTag(
                text = "原图",
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            )
            if (resultImage != null) {
                PreviewTag(
                    text = "去手写",
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    highlight = true,
                )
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
            MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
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

private fun DrawScope.drawComparisonDivider(fraction: Float) {
    val x = size.width * fraction.coerceIn(0f, 1f)
    val centerY = size.height / 2f
    drawLine(
        color = Color.Black.copy(alpha = 0.45f),
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = 5.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = Color.White,
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = 2.5.dp.toPx(),
        cap = StrokeCap.Round,
    )

    val radius = 22.dp.toPx()
    val center = Offset(x, centerY)
    drawCircle(
        color = Color.Black.copy(alpha = 0.22f),
        radius = radius + 3.dp.toPx(),
        center = Offset(x + 1.5.dp.toPx(), centerY + 2.5.dp.toPx()),
    )
    drawCircle(color = Color.White, radius = radius, center = center)
    drawCircle(
        color = Color(0xFF006B5E),
        radius = radius,
        center = center,
        style = Stroke(width = 2.dp.toPx()),
    )

    val accent = Color(0xFF006B5E)
    val stroke = 2.4.dp.toPx()
    val armX = radius * 0.20f
    val armY = radius * 0.32f
    // 左箭头
    drawLine(accent, Offset(x - armX, centerY - armY), Offset(x - armX - radius * 0.26f, centerY), stroke, StrokeCap.Round)
    drawLine(accent, Offset(x - armX - radius * 0.26f, centerY), Offset(x - armX, centerY + armY), stroke, StrokeCap.Round)
    // 右箭头
    drawLine(accent, Offset(x + armX, centerY - armY), Offset(x + armX + radius * 0.26f, centerY), stroke, StrokeCap.Round)
    drawLine(accent, Offset(x + armX + radius * 0.26f, centerY), Offset(x + armX, centerY + armY), stroke, StrokeCap.Round)
}

@Composable
private fun EraseModeCard(
    mode: EraseMode,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val container = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val accent = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val description = when (mode) {
        EraseMode.COLOR_INK -> "识别蓝、红等彩色笔迹，保留黑色印刷内容。"
        EraseMode.ALL_HANDWRITING -> "连铅笔浅灰笔迹一并去除，强力还原空白试卷。"
    }

    Surface(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.62f)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = shape,
        color = container,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (mode == EraseMode.COLOR_INK) {
                            Icons.Rounded.AutoFixHigh
                        } else {
                            Icons.Rounded.LayersClear
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "已选择",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(9.dp))
            Text(
                text = mode.displayName,
                modifier = Modifier.heightIn(min = 40.dp),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = content.copy(alpha = 0.78f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 文件与分享辅助
// ---------------------------------------------------------------------------------------------

private fun fileTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun shareImageUri(context: Context, uri: Uri, chooserTitle: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "image", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(sendIntent, chooserTitle))
    } catch (e: ActivityNotFoundException) {
        throw IllegalStateException("未找到可用于分享图片的应用", e)
    }
}

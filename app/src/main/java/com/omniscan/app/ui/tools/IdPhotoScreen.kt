package com.omniscan.app.ui.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PhotoCamera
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.repository.ScanRepository
import com.omniscan.app.data.storage.FileStorageManager
import com.omniscan.app.engine.cv.IdPhotoEngine
import com.omniscan.app.engine.cv.IdPhotoEngine.IdPhotoBgColor
import com.omniscan.app.engine.cv.IdPhotoEngine.IdPhotoSpec
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ID_PHOTO_SOURCE_MAX_DIMENSION = 2048
private const val ID_PHOTO_SINGLE_JPEG_QUALITY = 98
private const val ID_PHOTO_SHEET_JPEG_QUALITY = 96
private const val ID_PHOTO_CAPTURE_CACHE_DIR = "id_photo_capture"
private const val ID_PHOTO_SHEET_ASPECT_RATIO = 1800f / 1200f
private const val ID_PHOTO_INITIAL_BEAUTY = 0.25f

private enum class PreviewMode(val label: String) {
    SINGLE("单张电子照"),
    SHEET("6寸冲印排版"),
}

/**
 * 智能证件照制作页。
 *
 * 从相册取图或调用系统相机现拍后，自动在设备端执行 ML Kit 人像分割；随后可实时切换底色、
 * 证件照规格、缩放/上下位置与自然美颜。底部支持分享高清单张 JPG、分享 6 寸排版 JPG，
 * 以及把单张与排版作为两页 [ScanPage] 存入新的文档并回调 [onOpenDocument]。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdPhotoScreen(
    repository: ScanRepository,
    onBack: () -> Unit,
    onOpenDocument: (Long) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var source by remember { mutableStateOf<Bitmap?>(null) }
    var sourcePath by remember { mutableStateOf<String?>(null) }
    var personMask by remember { mutableStateOf<IdPhotoEngine.PersonMask?>(null) }
    var selectedSpec by remember { mutableStateOf(IdPhotoSpec.ONE_INCH) }
    var selectedBg by remember { mutableStateOf(IdPhotoBgColor.WHITE) }
    var previewMode by remember { mutableStateOf(PreviewMode.SINGLE) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var beauty by remember { mutableFloatStateOf(ID_PHOTO_INITIAL_BEAUTY) }
    var adjustExpanded by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var pendingCaptureFile by remember { mutableStateOf<File?>(null) }
    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }

    val busy = busyLabel != null

    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    // ---------------------------------------------------------------------------------------------
    // 读图 → 离线人像分割。新结果成功前保留上一张照片，避免失败时把编辑区清空。
    // ---------------------------------------------------------------------------------------------
    val loadSource: (Uri, File?) -> Unit = load@ { uri, captureFile ->
        if (busyLabel != null) {
            captureFile?.delete()
            return@load
        }
        busyLabel = "正在读取照片…"
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    try {
                        val savedPath = repository.storage.copyUriToOriginalFile(uri)
                        val bitmap = repository.storage.loadBitmap(savedPath, ID_PHOTO_SOURCE_MAX_DIMENSION)
                            ?: throw IOException("无法解码所选图片")
                        bitmap to savedPath
                    } finally {
                        if (captureFile != null && captureFile.exists()) captureFile.delete()
                    }
                }
                busyLabel = "正在离线抠图…"
                val segmented = withContext(Dispatchers.Default) {
                    IdPhotoEngine.segmentPerson(loaded.first)
                }
                source = loaded.first
                sourcePath = loaded.second
                personMask = segmented
                previewMode = PreviewMode.SINGLE
                scale = 1f
                offsetY = 0f
                beauty = ID_PHOTO_INITIAL_BEAUTY
                adjustExpanded = false
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                snackbarHostState.showSnackbar(
                    "照片处理失败：${t.message?.takeIf { it.isNotBlank() } ?: "请换一张清晰、正面的证件照"}",
                )
            } finally {
                captureFile?.delete()
                busyLabel = null
            }
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) loadSource(uri, null)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val file = pendingCaptureFile
        val uri = pendingCaptureUri
        pendingCaptureFile = null
        pendingCaptureUri = null
        if (success && file != null && uri != null && file.exists() && file.length() > 0L) {
            loadSource(uri, file)
        } else {
            file?.delete()
            if (!success) showMessage("已取消拍摄") else showMessage("拍摄失败，请重试")
        }
    }

    val launchGallery: () -> Unit = {
        if (busyLabel == null) galleryPicker.launch("image/*")
    }

    val launchCamera: () -> Unit = launchCamera@{
        if (busyLabel != null) return@launchCamera
        var createdFile: File? = null
        try {
            val captureDir = File(context.cacheDir, ID_PHOTO_CAPTURE_CACHE_DIR)
            if (!captureDir.exists() && !captureDir.mkdirs()) {
                throw IOException("无法创建拍摄缓存目录")
            }
            val file = File.createTempFile("id_photo_", ".jpg", captureDir)
            createdFile = file
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            pendingCaptureFile = file
            pendingCaptureUri = uri
            cameraLauncher.launch(uri)
        } catch (t: Exception) {
            createdFile?.delete()
            pendingCaptureFile = null
            pendingCaptureUri = null
            showMessage("无法启动相机：${t.message?.takeIf { it.isNotBlank() } ?: "请检查设备相机是否可用"}")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 实时预览：单张换底裁剪与 6 寸排版都由当前参数重新合成。
    // ---------------------------------------------------------------------------------------------
    val singlePhoto: Bitmap? = remember(source, personMask, selectedSpec, selectedBg, scale, offsetY, beauty) {
        val currentSource = source
        val currentMask = personMask
        if (currentSource != null && currentMask != null && !currentSource.isRecycled) {
            IdPhotoEngine.composeIdPhoto(
                source = currentSource,
                mask = currentMask,
                spec = selectedSpec,
                bgColor = selectedBg,
                scale = scale,
                offsetXNorm = 0f,
                offsetYNorm = offsetY,
                beautifyLevel = beauty,
            )
        } else {
            null
        }
    }
    val sheetPhoto: Bitmap? = remember(singlePhoto, selectedSpec) {
        singlePhoto?.let { IdPhotoEngine.composePrintSheet6Inch(it, selectedSpec) }
    }

    // ---------------------------------------------------------------------------------------------
    // 分享：中高质量 JPG 落到 exportsDir，经 FileProvider 授予读取权限后调起系统分享。
    // ---------------------------------------------------------------------------------------------
    val shareSingle: () -> Unit = shareSingle@{
        val bitmap = singlePhoto ?: return@shareSingle
        if (busyLabel != null) return@shareSingle
        val specName = selectedSpec.displayName
        busyLabel = "正在生成单张电子照…"
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    writeIdPhotoJpeg(
                        storage = repository.storage,
                        bitmap = bitmap,
                        baseName = "证件照_${specName}_单张",
                        quality = ID_PHOTO_SINGLE_JPEG_QUALITY,
                    )
                }
                val shareUri = withContext(Dispatchers.IO) { repository.storage.getShareUri(file) }
                busyLabel = null
                shareIdPhotoUri(context, shareUri, "分享单张电子照")
                snackbarHostState.showSnackbar("单张电子照已生成（高清 JPG）")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                busyLabel = null
                snackbarHostState.showSnackbar(
                    "分享失败：${t.message?.takeIf { it.isNotBlank() } ?: "请稍后重试"}",
                )
            } finally {
                busyLabel = null
            }
        }
    }

    val shareSheet: () -> Unit = shareSheet@{
        val bitmap = sheetPhoto ?: return@shareSheet
        if (busyLabel != null) return@shareSheet
        val specName = selectedSpec.displayName
        busyLabel = "正在生成 6 寸排版照…"
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    writeIdPhotoJpeg(
                        storage = repository.storage,
                        bitmap = bitmap,
                        baseName = "证件照_${specName}_6寸排版",
                        quality = ID_PHOTO_SHEET_JPEG_QUALITY,
                    )
                }
                val shareUri = withContext(Dispatchers.IO) { repository.storage.getShareUri(file) }
                busyLabel = null
                shareIdPhotoUri(context, shareUri, "分享 6 寸排版照")
                snackbarHostState.showSnackbar("6 寸排版照已生成（1800×1200 px）")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                busyLabel = null
                snackbarHostState.showSnackbar(
                    "分享失败：${t.message?.takeIf { it.isNotBlank() } ?: "请稍后重试"}",
                )
            } finally {
                busyLabel = null
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 存入文档库：一个 ScanDocument 内保存「单张电子照」与「6 寸排版」两页。
    // ---------------------------------------------------------------------------------------------
    val saveToLibrary: () -> Unit = save@{
        val single = singlePhoto ?: return@save
        val sheet = sheetPhoto ?: return@save
        if (busyLabel != null) return@save
        val specName = selectedSpec.displayName
        val bgName = selectedBg.displayName
        val existingOriginalPath = sourcePath
        busyLabel = "正在存入文档库…"
        scope.launch {
            val createdPaths = ArrayList<String>()
            var documentCreated = false
            try {
                val document = withContext(Dispatchers.IO) {
                    val singlePath = repository.storage.saveProcessedBitmap(single, ID_PHOTO_SINGLE_JPEG_QUALITY)
                    createdPaths.add(singlePath)
                    val sheetPath = repository.storage.saveProcessedBitmap(sheet, ID_PHOTO_SHEET_JPEG_QUALITY)
                    createdPaths.add(sheetPath)
                    val firstOriginalPath = existingOriginalPath?.takeIf { it.isNotBlank() } ?: singlePath
                    val pages = listOf(
                        ScanPage(
                            documentId = 0L,
                            pageIndex = 0,
                            originalImagePath = firstOriginalPath,
                            processedImagePath = singlePath,
                            filterType = FilterType.ORIGINAL,
                        ),
                        ScanPage(
                            documentId = 0L,
                            pageIndex = 1,
                            originalImagePath = sheetPath,
                            processedImagePath = sheetPath,
                            filterType = FilterType.ORIGINAL,
                        ),
                    )
                    val created = repository.createDocument(
                        title = "证件照_${specName}_${bgName}_${idPhotoTimestamp()}",
                        tags = "证件照,$specName,$bgName,电子照,冲印排版",
                        pages = pages,
                    )
                    documentCreated = true
                    created
                }
                busyLabel = null
                onOpenDocument(document.id)
            } catch (e: CancellationException) {
                if (!documentCreated) createdPaths.forEach(repository.storage::deleteFileQuietly)
                throw e
            } catch (t: Throwable) {
                if (!documentCreated) createdPaths.forEach(repository.storage::deleteFileQuietly)
                busyLabel = null
                snackbarHostState.showSnackbar(
                    "保存失败：${t.message?.takeIf { it.isNotBlank() } ?: "请稍后重试"}",
                )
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
                            text = "智能证件照",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "离线抠图 · 标准换底 · 6 寸冲印排版",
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
                    IconButton(onClick = launchCamera, enabled = !busy) {
                        Icon(Icons.Rounded.PhotoCamera, contentDescription = "相机现拍证件照")
                    }
                    IconButton(onClick = launchGallery, enabled = !busy) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = "从相册选择人像照片")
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
                IdPhotoBottomBar(
                    singleReady = singlePhoto != null,
                    sheetReady = sheetPhoto != null,
                    busy = busy,
                    onShareSingle = shareSingle,
                    onShareSheet = shareSheet,
                    onSaveToLibrary = saveToLibrary,
                )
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
            if (source == null) {
                IdPhotoGuide(
                    busyLabel = busyLabel,
                    onPickGallery = launchGallery,
                    onCaptureCamera = launchCamera,
                )
            } else {
                IdPhotoPreviewCard(
                    mode = previewMode,
                    onModeChange = { mode -> previewMode = mode },
                    spec = selectedSpec,
                    singlePhoto = singlePhoto,
                    sheetPhoto = sheetPhoto,
                    busyLabel = busyLabel,
                )

                IdPhotoBackgroundSelector(
                    selected = selectedBg,
                    enabled = !busy,
                    onSelect = { color -> selectedBg = color },
                )

                IdPhotoSpecSelector(
                    selected = selectedSpec,
                    enabled = !busy,
                    onSelect = { spec -> selectedSpec = spec },
                )

                IdPhotoAdjustPanel(
                    expanded = adjustExpanded,
                    onToggle = { adjustExpanded = !adjustExpanded },
                    scale = scale,
                    offsetY = offsetY,
                    beauty = beauty,
                    enabled = !busy,
                    onScaleChange = { scale = it.coerceIn(0.8f, 1.6f) },
                    onOffsetYChange = { offsetY = it.coerceIn(-1f, 1f) },
                    onBeautyChange = { beauty = it.coerceIn(0f, 1f) },
                )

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
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "冲印提示：选择 6 寸相纸并按 100% 比例打印，关闭自动裁切；淡灰线就是成品裁剪边界。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 选图引导
// ---------------------------------------------------------------------------------------------

@Composable
private fun IdPhotoGuide(
    busyLabel: String?,
    onPickGallery: () -> Unit,
    onCaptureCamera: () -> Unit,
) {
    val busy = busyLabel != null
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.24f),
                                ),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(40.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "一键制作标准证件照",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "离线人像抠图 · 智能换底 · 标准尺寸裁剪\n支持单张电子照与 6 寸相纸排版",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                )
                Spacer(Modifier.height(22.dp))
                Button(
                    onClick = onPickGallery,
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
                            text = busyLabel ?: "正在处理…",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(9.dp))
                        Text("相册选人像照片", fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onCaptureCamera,
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("相机现拍证件照", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "全程本机离线处理，照片不会上传云端",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        IdPhotoShootingTips()
    }
}

@Composable
private fun IdPhotoShootingTips() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Text(
                text = "拍摄小贴士",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "一张合格的原片，能让抠图与换底更自然",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(13.dp))
            ShootingTipRow(
                index = "01",
                title = "光线均匀",
                description = "面向柔和窗光或均匀的室内光源，避免顶光、逆光造成阴阳脸和面部阴影。",
            )
            Spacer(Modifier.height(11.dp))
            ShootingTipRow(
                index = "02",
                title = "正面平视",
                description = "双肩放松、头部摆正，手机与眼睛同高，双眼自然平视镜头并保持表情放松。",
            )
            Spacer(Modifier.height(11.dp))
            ShootingTipRow(
                index = "03",
                title = "露出双耳",
                description = "头发不要遮住眉毛与双耳，避免浓妆、反光眼镜、帽子及夸张的耳饰。",
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "建议以纯色墙面为背景，穿与所选底色反差明显的衣服；相机现拍时请让朋友协助对准肩线。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun ShootingTipRow(
    index: String,
    title: String,
    description: String,
) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 预览卡片
// ---------------------------------------------------------------------------------------------

@Composable
private fun IdPhotoPreviewCard(
    mode: PreviewMode,
    onModeChange: (PreviewMode) -> Unit,
    spec: IdPhotoSpec,
    singlePhoto: Bitmap?,
    sheetPhoto: Bitmap?,
    busyLabel: String?,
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
        Column(modifier = Modifier.padding(12.dp)) {
            PreviewModeSwitch(
                mode = mode,
                enabled = !busy,
                onModeChange = onModeChange,
            )
            Spacer(Modifier.height(12.dp))

            val shownPhoto = if (mode == PreviewMode.SINGLE) singlePhoto else sheetPhoto
            val previewImage = remember(shownPhoto) { shownPhoto?.asImageBitmap() }
            val previewRatio = if (mode == PreviewMode.SINGLE) {
                spec.widthPx.toFloat() / spec.heightPx.toFloat()
            } else {
                ID_PHOTO_SHEET_ASPECT_RATIO
            }
            val previewShape = RoundedCornerShape(16.dp)

            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val previewWidth = minOf(maxWidth, 420.dp * previewRatio)
                val previewHeight = previewWidth / previewRatio
                Box(
                    modifier = Modifier
                        .size(previewWidth, previewHeight)
                        .clip(previewShape)
                        .background(Color(0xFFE9EFED))
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                            shape = previewShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (previewImage != null) {
                        Image(
                            bitmap = previewImage,
                            contentDescription = if (mode == PreviewMode.SINGLE) "单张证件照预览" else "6 寸冲印排版预览",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(34.dp),
                            strokeWidth = 3.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    if (busyLabel != null) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Color.Black.copy(alpha = 0.46f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(34.dp),
                                    strokeWidth = 3.dp,
                                    color = Color.White,
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = busyLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoFixHigh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(17.dp),
                )
                Spacer(Modifier.width(7.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (mode == PreviewMode.SINGLE) "电子照预览" else "6 寸冲印排版预览",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (mode == PreviewMode.SINGLE) {
                            "${spec.displayName} · ${spec.sizeDesc} · ${spec.widthPx}×${spec.heightPx} px · 300 DPI"
                        } else {
                            "6 寸相纸 1800×1200 px · 300 DPI · 共 ${IdPhotoEngine.printSheetPhotoCount(spec)} 张 · 原尺寸排版"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewModeSwitch(
    mode: PreviewMode,
    enabled: Boolean,
    onModeChange: (PreviewMode) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PreviewMode.entries.forEach { item ->
                val selected = item == mode
                val tabShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(tabShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            tabShape,
                        )
                        .clickable(
                            enabled = enabled && !selected,
                            role = Role.Tab,
                            onClick = { onModeChange(item) },
                        )
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 底色与规格选择
// ---------------------------------------------------------------------------------------------

@Composable
private fun IdPhotoBackgroundSelector(
    selected: IdPhotoBgColor,
    enabled: Boolean,
    onSelect: (IdPhotoBgColor) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
            Text(
                text = "背景底色",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "切换后实时换底，发丝边缘自动柔和过渡",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(11.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IdPhotoBgColor.entries.forEach { item ->
                    val isSelected = item == selected
                    val secondary = item.secondaryArgb
                    val labelColor = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Column(
                        modifier = Modifier
                            .width(62.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                enabled = enabled && !isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelect(item) },
                            )
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .border(
                                    width = 2.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = CircleShape,
                                )
                                .padding(4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (secondary != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(Color(item.primaryArgb), Color(secondary)),
                                            ),
                                        )
                                        .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(Color(item.primaryArgb))
                                        .border(
                                            width = 1.dp,
                                            color = if (
                                                item == IdPhotoBgColor.WHITE ||
                                                item == IdPhotoBgColor.LIGHT_GRAY
                                            ) {
                                                MaterialTheme.colorScheme.outlineVariant
                                            } else {
                                                Color.White.copy(alpha = 0.45f)
                                            },
                                            shape = CircleShape,
                                        ),
                                )
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = labelColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IdPhotoSpecSelector(
    selected: IdPhotoSpec,
    enabled: Boolean,
    onSelect: (IdPhotoSpec) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "尺寸规格",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${selected.sizeDesc} · ${selected.widthPx}×${selected.heightPx} px",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = "选择使用场景，实时按 300 DPI 标准像素裁剪",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(11.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IdPhotoSpec.entries.forEach { item ->
                    val isSelected = item == selected
                    val chipShape = RoundedCornerShape(50)
                    Box(
                        modifier = Modifier
                            .clip(chipShape)
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLowest
                                },
                                chipShape,
                            )
                            .border(
                                width = 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)
                                },
                                shape = chipShape,
                            )
                            .clickable(
                                enabled = enabled && !isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelect(item) },
                            )
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 微调面板
// ---------------------------------------------------------------------------------------------

@Composable
private fun IdPhotoAdjustPanel(
    expanded: Boolean,
    onToggle: () -> Unit,
    scale: Float,
    offsetY: Float,
    beauty: Float,
    enabled: Boolean,
    onScaleChange: (Float) -> Unit,
    onOffsetYChange: (Float) -> Unit,
    onBeautyChange: (Float) -> Unit,
) {
    val scaleText = String.format(Locale.US, "%.2fx", scale)
    val offsetText = formatOffsetLabel(offsetY)
    val beautyText = "${(beauty * 100f).roundToInt()}%"

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "人像微调",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "缩放 $scaleText · $offsetText · 美颜 $beautyText",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起微调" else "展开微调",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IdPhotoAdjustmentSlider(
                        title = "人像缩放",
                        valueText = scaleText,
                        value = scale,
                        valueRange = 0.8f..1.6f,
                        steps = 7,
                        startLabel = "0.8x 更全",
                        endLabel = "1.6x 更近",
                        enabled = enabled,
                        onValueChange = onScaleChange,
                    )
                    IdPhotoAdjustmentSlider(
                        title = "上下位置",
                        valueText = offsetText,
                        value = offsetY,
                        valueRange = -1f..1f,
                        steps = 0,
                        startLabel = "上移",
                        endLabel = "下移",
                        enabled = enabled,
                        onValueChange = onOffsetYChange,
                    )
                    IdPhotoAdjustmentSlider(
                        title = "自然美颜提亮",
                        valueText = beautyText,
                        value = beauty,
                        valueRange = 0f..1f,
                        steps = 0,
                        startLabel = "0% 保留原肤质",
                        endLabel = "100% 更透亮",
                        enabled = enabled,
                        onValueChange = onBeautyChange,
                    )
                }
            }
        }
    }
}

@Composable
private fun IdPhotoAdjustmentSlider(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    startLabel: String,
    endLabel: String,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = valueText,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
        ) {
            Text(
                text = startLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = endLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 底部操作栏
// ---------------------------------------------------------------------------------------------

@Composable
private fun IdPhotoBottomBar(
    singleReady: Boolean,
    sheetReady: Boolean,
    busy: Boolean,
    onShareSingle: () -> Unit,
    onShareSheet: () -> Unit,
    onSaveToLibrary: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 3.dp,
        shadowElevation = 10.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onShareSingle,
                    enabled = singleReady && !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "分享单张电子照",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                OutlinedButton(
                    onClick = onShareSheet,
                    enabled = sheetReady && !busy,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "分享 6 寸排版照",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Button(
                onClick = onSaveToLibrary,
                enabled = singleReady && sheetReady && !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text("存入文档库", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 文件、分享与格式化辅助
// ---------------------------------------------------------------------------------------------

private fun formatOffsetLabel(offsetY: Float): String {
    val percent = (offsetY * 100f).roundToInt()
    return when {
        percent == 0 -> "位置居中"
        percent > 0 -> "下移 $percent%"
        else -> "上移 ${-percent}%"
    }
}

private fun idPhotoTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun writeIdPhotoJpeg(
    storage: FileStorageManager,
    bitmap: Bitmap,
    baseName: String,
    quality: Int,
): File {
    val target = storage.createExportFile(baseName, "jpg")
    try {
        FileOutputStream(target).use { output ->
            val encoded = bitmap.compress(
                Bitmap.CompressFormat.JPEG,
                quality.coerceIn(1, 100),
                output,
            )
            if (!encoded) throw IOException("图片编码失败")
            output.flush()
        }
        if (target.length() <= 0L) throw IOException("导出图片为空")
        return target
    } catch (t: Throwable) {
        storage.deleteFileQuietly(target.absolutePath)
        throw t
    }
}

private fun shareIdPhotoUri(context: Context, uri: Uri, chooserTitle: String) {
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

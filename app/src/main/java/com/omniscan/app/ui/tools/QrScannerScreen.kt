package com.omniscan.app.ui.tools

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.Surface as AndroidSurface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.omniscan.app.data.model.BarcodeResult
import com.omniscan.app.engine.ocr.BarcodeEngine
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ScannerGreen = Color(0xFF3BF0A5)

/**
 * 独立扫码页：CameraX 实时扫码 + 相册图片识别。
 *
 * 识别成功后暂停分析器并弹出底部结果卡片；点击「继续扫描」或点击遮罩即可恢复。
 * 本页使用黑色沉浸式背景以突出取景框与绿色激光动画，结果卡片仍跟随应用 Material 3 主题。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScannerScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current

    val engine = remember { BarcodeEngine() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }

    var scanResult by remember { mutableStateOf<BarcodeResult?>(null) }
    var copied by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var galleryLoading by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    val analyzer = remember(engine, analysisExecutor, mainExecutor) {
        QrScannerAnalyzer(engine = engine, mainExecutor = mainExecutor)
    }
    analyzer.onDetected = { detected ->
        analyzer.enabled.set(false)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        copied = false
        scanResult = detected
    }

    DisposableEffect(engine, analysisExecutor, analyzer) {
        onDispose {
            analyzer.enabled.set(false)
            runCatching { engine.close() }
            analysisExecutor.shutdown()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 从系统设置返回时同步一次权限状态。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val cameraProviderFuture = remember(context) {
        ProcessCameraProvider.getInstance(context)
    }

    DisposableEffect(lifecycleOwner, hasCameraPermission) {
        if (!hasCameraPermission) {
            onDispose { }
        } else {
            var disposed = false
            var boundProvider: ProcessCameraProvider? = null
            var boundAnalysis: ImageAnalysis? = null

            val bindListener = Runnable {
                if (disposed) return@Runnable
                try {
                    val provider = cameraProviderFuture.get()
                    if (disposed) return@Runnable
                    boundProvider = provider

                    val preview = Preview.Builder()
                        .build()
                        .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setTargetRotation(
                        previewView.display?.rotation ?: AndroidSurface.ROTATION_0,
                    )
                    analysis.setAnalyzer(analysisExecutor, analyzer)
                    boundAnalysis = analysis

                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                    activeCamera = camera
                    hasFlash = camera.cameraInfo.hasFlashUnit()
                    torchEnabled = false
                    cameraError = null
                } catch (e: Exception) {
                    activeCamera = null
                    hasFlash = false
                    torchEnabled = false
                    cameraError = "相机启动失败，请检查相机权限或改用相册图片识别"
                    runCatching { boundProvider?.unbindAll() }
                }
            }
            cameraProviderFuture.addListener(bindListener, ContextCompat.getMainExecutor(context))

            onDispose {
                disposed = true
                runCatching { boundAnalysis?.clearAnalyzer() }
                runCatching { boundProvider?.unbindAll() }
                activeCamera = null
            }
        }
    }

    // 手电筒跟随开关状态；重新绑定相机后会按当前状态自动恢复。
    LaunchedEffect(torchEnabled, activeCamera) {
        val camera = activeCamera ?: return@LaunchedEffect
        if (camera.cameraInfo.hasFlashUnit()) {
            runCatching { camera.cameraControl.enableTorch(torchEnabled) }
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                galleryLoading = true
                var bitmap: Bitmap? = null
                var recognized: BarcodeResult? = null
                var failureMessage: String? = null
                try {
                    bitmap = withContext(Dispatchers.IO) {
                        decodeGalleryBitmap(context, uri, maxSide = 2048)
                    }
                    val decoded = bitmap
                    if (decoded == null) {
                        failureMessage = "无法读取所选图片，请换一张重试"
                    } else {
                        val results = engine.scanBitmap(decoded)
                        recognized = results.firstOrNull()
                        if (recognized == null) {
                            failureMessage = "未识别到二维码或条码，请换一张更清晰的图片"
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    failureMessage = "图片识别失败，请换一张清晰的图片重试"
                } finally {
                    bitmap?.let { image -> if (!image.isRecycled) image.recycle() }
                    galleryLoading = false
                }

                val hit = recognized
                if (hit != null) {
                    analyzer.enabled.set(false)
                    copied = false
                    scanResult = hit
                } else {
                    failureMessage?.let { snackbarHostState.showSnackbar(it) }
                }
            }
        }
    }

    val continueScanning: () -> Unit = {
        scanResult = null
        copied = false
        analyzer.enabled.set(true)
    }

    BackHandler(enabled = scanResult != null) {
        continueScanning()
    }

    val scanning = hasCameraPermission && cameraError == null && scanResult == null
    val cameraReady = hasCameraPermission && cameraError == null
    val torchAvailable = cameraReady && hasFlash

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Black,
        contentColor = Color.White,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "扫码",
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { galleryPicker.launch("image/*") },
                        enabled = !galleryLoading,
                    ) {
                        if (galleryLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = "从相册选择图片",
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black,
                    scrolledContainerColor = Color.Black,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(Color.Black),
        ) {
            if (cameraReady) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            ScannerOverlay(
                scanning = scanning,
                hasCameraPermission = hasCameraPermission,
                cameraError = cameraError,
                torchEnabled = torchEnabled && torchAvailable,
                torchAvailable = torchAvailable,
                hasFlash = hasFlash,
                cameraReady = cameraReady,
                galleryLoading = galleryLoading,
                onRequestPermission = {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                },
                onToggleTorch = {
                    if (torchAvailable) torchEnabled = !torchEnabled
                },
                onPickGallery = {
                    if (!galleryLoading) galleryPicker.launch("image/*")
                },
                modifier = Modifier.fillMaxSize(),
            )

            val result = scanResult
            if (result != null) {
                val scrimInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = scrimInteraction,
                            indication = null,
                            onClick = continueScanning,
                        ),
                )
                QrResultCard(
                    result = result,
                    browserUrl = urlForBrowser(result.rawValue),
                    copied = copied,
                    onCopy = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as ClipboardManager
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText("OmniScan", result.rawValue),
                        )
                        copied = true
                    },
                    onOpenUrl = { url ->
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                        }
                        try {
                            context.startActivity(intent)
                        } catch (e: ActivityNotFoundException) {
                            scope.launch {
                                snackbarHostState.showSnackbar("未找到可用的浏览器")
                            }
                        }
                    },
                    onContinue = continueScanning,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 实时分析器（CameraX 帧 -> ML Kit）
// ---------------------------------------------------------------------------------------------

@androidx.camera.core.ExperimentalGetImage
private class QrScannerAnalyzer(
    private val engine: BarcodeEngine,
    private val mainExecutor: Executor,
) : ImageAnalysis.Analyzer {

    val enabled = AtomicBoolean(true)
    private val processing = AtomicBoolean(false)

    @Volatile
    var onDetected: (BarcodeResult) -> Unit = {}

    override fun analyze(imageProxy: ImageProxy) {
        if (!enabled.get() || !processing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            processing.set(false)
            imageProxy.close()
            return
        }

        try {
            val inputImage = InputImage.fromMediaImage(
                mediaImage,
                imageProxy.imageInfo.rotationDegrees,
            )
            engine.scanInputImage(
                inputImage = inputImage,
                onSuccess = { results ->
                    val first = results.firstOrNull()
                    if (first != null && enabled.get()) {
                        mainExecutor.execute {
                            if (enabled.get()) onDetected(first)
                        }
                    }
                },
                onComplete = {
                    processing.set(false)
                    runCatching { imageProxy.close() }
                },
            )
        } catch (t: Throwable) {
            processing.set(false)
            runCatching { imageProxy.close() }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 取景框、激光动画、权限状态与底部操作
// ---------------------------------------------------------------------------------------------

@Composable
private fun ScannerOverlay(
    scanning: Boolean,
    hasCameraPermission: Boolean,
    cameraError: String?,
    torchEnabled: Boolean,
    torchAvailable: Boolean,
    hasFlash: Boolean,
    cameraReady: Boolean,
    galleryLoading: Boolean,
    onRequestPermission: () -> Unit,
    onToggleTorch: () -> Unit,
    onPickGallery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "laser")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "laserProgress",
    )

    BoxWithConstraints(modifier = modifier) {
        val frameSize = minOf(maxWidth - 80.dp, maxHeight * 0.42f).coerceAtLeast(120.dp)
        val frameTop = (maxHeight * 0.39f - frameSize * 0.5f).coerceAtLeast(12.dp)

        Canvas(modifier = Modifier.fillMaxSize()) {
            val framePx = frameSize.toPx()
            val top = frameTop.toPx()
            val left = ((size.width - framePx) / 2f).coerceAtLeast(0f)
            val right = left + framePx
            val bottom = top + framePx
            val scrim = Color.Black.copy(alpha = 0.56f)

            // 四分遮罩留出透明取景区域。
            drawRect(
                color = scrim,
                topLeft = Offset.Zero,
                size = Size(size.width, top.coerceAtLeast(0f)),
            )
            drawRect(
                color = scrim,
                topLeft = Offset(0f, bottom),
                size = Size(size.width, (size.height - bottom).coerceAtLeast(0f)),
            )
            drawRect(
                color = scrim,
                topLeft = Offset(0f, top),
                size = Size(left, framePx),
            )
            drawRect(
                color = scrim,
                topLeft = Offset(right, top),
                size = Size((size.width - right).coerceAtLeast(0f), framePx),
            )

            // 细描边 + 四角绿色取景括号。
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(left, top),
                size = Size(framePx, framePx),
                cornerRadius = CornerRadius(18.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
            val bracket = framePx * 0.12f
            val strokeWidth = 4.dp.toPx()
            drawCornerBracket(left, top, 1f, 1f, bracket, ScannerGreen, strokeWidth)
            drawCornerBracket(right, top, -1f, 1f, bracket, ScannerGreen, strokeWidth)
            drawCornerBracket(left, bottom, 1f, -1f, bracket, ScannerGreen, strokeWidth)
            drawCornerBracket(right, bottom, -1f, -1f, bracket, ScannerGreen, strokeWidth)

            // 绿色激光线：外层柔光 + 中层光晕 + 高亮线芯，上下往返。
            if (scanning) {
                val inset = 12.dp.toPx()
                val travel = (framePx - inset * 2f).coerceAtLeast(0f)
                val y = top + inset + travel * progress
                val start = Offset(left + 12.dp.toPx(), y)
                val end = Offset(right - 12.dp.toPx(), y)
                drawLine(
                    color = ScannerGreen.copy(alpha = 0.14f),
                    start = start,
                    end = end,
                    strokeWidth = 14.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = ScannerGreen.copy(alpha = 0.30f),
                    start = start,
                    end = end,
                    strokeWidth = 6.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            ScannerGreen.copy(alpha = 0.75f),
                            Color.White,
                            ScannerGreen.copy(alpha = 0.75f),
                            Color.Transparent,
                        ),
                        startX = start.x,
                        endX = end.x,
                    ),
                    start = start,
                    end = end,
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = frameTop + frameSize + 16.dp, start = 24.dp, end = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "将二维码 / 条码放入框内",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "识别成功后会自动暂停扫描",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.62f),
                textAlign = TextAlign.Center,
            )
        }

        if (!cameraReady) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        top = frameTop + frameSize * 0.14f,
                        start = 24.dp,
                        end = 24.dp,
                    )
                    .widthIn(max = 320.dp),
                shape = RoundedCornerShape(22.dp),
                color = Color.Black.copy(alpha = 0.76f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = if (!hasCameraPermission) {
                            Icons.Rounded.PhotoCamera
                        } else {
                            Icons.Rounded.FlashOff
                        },
                        contentDescription = null,
                        tint = ScannerGreen,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (!hasCameraPermission) "需要相机权限" else "相机暂不可用",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (!hasCameraPermission) {
                            "授权后即可实时扫码，也可以直接从相册选择图片识别。"
                        } else {
                            cameraError ?: "请从相册选择图片识别"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.72f),
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp,
                    )
                    if (!hasCameraPermission) {
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onRequestPermission,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ScannerGreen,
                                contentColor = Color(0xFF052E22),
                            ),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                        ) {
                            Text("授予相机权限", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScannerPill(
                    icon = if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                    label = when {
                        torchEnabled -> "手电筒已开"
                        cameraReady && !hasFlash -> "无闪光灯"
                        else -> "手电筒"
                    },
                    active = torchEnabled,
                    enabled = torchAvailable,
                    onClick = onToggleTorch,
                )
                ScannerPill(
                    icon = Icons.Rounded.PhotoLibrary,
                    label = if (galleryLoading) "正在识别…" else "从相册选图",
                    active = false,
                    enabled = !galleryLoading,
                    loading = galleryLoading,
                    onClick = onPickGallery,
                )
            }
            Text(
                text = "支持二维码、条形码与常见码制",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.50f),
            )
        }
    }
}

@Composable
private fun ScannerPill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    loading: Boolean = false,
) {
    Surface(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = CircleShape,
        color = Color.White.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = ScannerGreen,
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (active) ScannerGreen else Color.White,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (active) ScannerGreen else Color.White,
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 识别结果底部卡片
// ---------------------------------------------------------------------------------------------

@Composable
private fun QrResultCard(
    result: BarcodeResult,
    browserUrl: String?,
    copied: Boolean,
    onCopy: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(
        topStart = 28.dp,
        topEnd = 28.dp,
        bottomStart = 22.dp,
        bottomEnd = 22.dp,
    )
    val visual = qrCategoryVisual(result.displayType, isSystemInDarkTheme())
    val cardInteraction = remember { MutableInteractionSource() }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(
                interactionSource = cardInteraction,
                indication = null,
                onClick = {},
            ),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        tonalElevation = 3.dp,
        shadowElevation = 18.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(visual.tint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = visual.icon,
                        contentDescription = null,
                        tint = visual.tint,
                        modifier = Modifier.size(25.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "扫描成功",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "已识别并暂停实时扫描",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "已识别",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InfoPill(
                    label = "分类",
                    value = result.displayType,
                    modifier = Modifier.weight(1f),
                )
                InfoPill(
                    label = "码制",
                    value = formatDisplayName(result.formatName),
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = "内容全文",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 132.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SelectionContainer {
                            Text(
                                text = result.rawValue,
                                style = MaterialTheme.typography.bodyMedium,
                                lineHeight = 21.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (copied) "已复制" else "复制内容",
                        maxLines = 1,
                    )
                }
                if (browserUrl != null) {
                    Button(
                        onClick = { onOpenUrl(browserUrl) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInBrowser,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("浏览器打开", maxLines = 1)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedButton(
                onClick = onContinue,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("继续扫描", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun InfoPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 本文件私有图形、数据与工具函数
// ---------------------------------------------------------------------------------------------

private fun DrawScope.drawCornerBracket(
    x: Float,
    y: Float,
    dirX: Float,
    dirY: Float,
    length: Float,
    color: Color,
    strokeWidth: Float,
) {
    drawLine(
        color = color,
        start = Offset(x, y),
        end = Offset(x + dirX * length, y),
        strokeWidth = strokeWidth,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(x, y),
        end = Offset(x, y + dirY * length),
        strokeWidth = strokeWidth,
        cap = StrokeCap.Round,
    )
}

private data class QrCategoryVisual(
    val icon: ImageVector,
    val tint: Color,
)

private fun qrCategoryVisual(displayType: String, dark: Boolean): QrCategoryVisual {
    val teal = if (dark) Color(0xFF6FE0CE) else Color(0xFF00796B)
    val blue = if (dark) Color(0xFF9BC1FF) else Color(0xFF2563EB)
    val amber = if (dark) Color(0xFFFFC777) else Color(0xFFB45309)
    val violet = if (dark) Color(0xFFD0BCFF) else Color(0xFF7C3AED)
    val rose = if (dark) Color(0xFFFFB3C1) else Color(0xFFBE123C)
    val green = if (dark) Color(0xFF8BE3A8) else Color(0xFF15803D)

    return when {
        displayType.contains("网址") -> QrCategoryVisual(Icons.Rounded.Language, blue)
        displayType.contains("Wi-Fi") -> QrCategoryVisual(Icons.Rounded.Wifi, teal)
        displayType.contains("联系人") -> QrCategoryVisual(Icons.Rounded.Person, violet)
        displayType.contains("电话") -> QrCategoryVisual(Icons.Rounded.Phone, green)
        displayType.contains("邮箱") -> QrCategoryVisual(Icons.Rounded.Email, amber)
        displayType.contains("位置") -> QrCategoryVisual(Icons.Rounded.LocationOn, rose)
        displayType.contains("短信") -> QrCategoryVisual(Icons.Rounded.Sms, blue)
        displayType.contains("商品") || displayType.contains("ISBN") ->
            QrCategoryVisual(Icons.Rounded.QrCodeScanner, amber)
        else -> QrCategoryVisual(Icons.Rounded.TextSnippet, violet)
    }
}

private fun formatDisplayName(formatName: String): String = when (formatName.uppercase(Locale.US)) {
    "QR_CODE" -> "QR Code（二维码）"
    "CODE_128" -> "Code 128"
    "CODE_39" -> "Code 39"
    "CODE_93" -> "Code 93"
    "CODABAR" -> "Codabar"
    "DATA_MATRIX" -> "Data Matrix"
    "EAN_13" -> "EAN-13"
    "EAN_8" -> "EAN-8"
    "ITF" -> "ITF"
    "UPC_A" -> "UPC-A"
    "UPC_E" -> "UPC-E"
    "PDF417" -> "PDF417"
    "AZTEC" -> "Aztec"
    else -> formatName
}

/** 只允许 http/https（以及自动补全为 https 的 www.）进入浏览器打开流程。 */
private fun urlForBrowser(rawValue: String): String? {
    val value = rawValue.trim()
    if (value.isEmpty()) return null
    val normalized = when {
        value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true) -> value
        value.startsWith("www.", ignoreCase = true) -> "https://$value"
        else -> return null
    }
    val uri = runCatching { Uri.parse(normalized) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    return if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
        normalized
    } else {
        null
    }
}

private fun decodeGalleryBitmap(
    context: Context,
    uri: Uri,
    maxSide: Int,
): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
    while (longestSide / (sampleSize * 2) >= maxSide) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, options)
    }
}

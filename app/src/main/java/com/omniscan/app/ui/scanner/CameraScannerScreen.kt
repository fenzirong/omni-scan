package com.omniscan.app.ui.scanner

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview as CameraPreview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.NoPhotography
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.google.mlkit.vision.common.InputImage
import com.omniscan.app.data.model.BarcodeResult
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.PointNorm
import com.omniscan.app.data.model.ScanMode
import com.omniscan.app.data.storage.FileStorageManager
import com.omniscan.app.engine.cv.DocumentDetector
import com.omniscan.app.engine.cv.ImageEnhancer
import com.omniscan.app.engine.cv.PageComposer
import com.omniscan.app.engine.ocr.BarcodeEngine
import com.omniscan.app.ui.theme.OmniScanTheme
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// Tuning constants
// ---------------------------------------------------------------------------

/** Document corner detection cadence while the preview is streaming (~5 fps). */
private const val DETECT_INTERVAL_MS = 200L

/** Barcode analysis cadence; a little slower to leave room for the ML Kit decode. */
private const val QR_INTERVAL_MS = 260L

/** Longest side kept for a freshly captured document photo. */
private const val CAPTURE_MAX_SIDE = 2560

/** Longest side kept when importing a picture from the gallery. */
private const val IMPORT_MAX_SIDE = 2560

/** Longest side kept for an ID-card capture before the card is cropped out. */
private const val ID_CAPTURE_MAX_SIDE = 3200

/** ISO/IEC 7810 ID-1 card ratio (85.6 mm x 54 mm, landscape). */
private const val ID_CARD_ASPECT = 85.6f / 54f

/** Width of the dashed ID-card guide as a fraction of the preview width. */
private const val ID_GUIDE_WIDTH_FRACTION = 0.86f

/** Vertical center of the ID-card guide as a fraction of the preview height. */
private const val ID_GUIDE_CENTER_Y_FRACTION = 0.44f

/** Assumed portrait frame aspect (3:4) until the first analysis frame arrives. */
private const val DEFAULT_FRAME_ASPECT = 0.75f

// ---------------------------------------------------------------------------
// Palette
// ---------------------------------------------------------------------------

/** Fixed dark palette for the full-bleed camera surface and overlays. */
private object ScannerPalette {
    val Accent = Color(0xFF2EE6C5)
    val AccentDeep = Color(0xFF00382F)
    val OnDark = Color(0xFFF3F8F6)
    val OnDarkMuted = Color(0xB3F3F8F6)
    val ControlSurface = Color(0x8C0B1211)
    val CardSurface = Color(0xF2131C1B)
    val CardOutline = Color(0x33FFFFFF)
    val Success = Color(0xFF52D99A)
}

/** Camera flash choices exposed by the top bar; cycles 关 -> 自动 -> 开. */
private enum class FlashMode(val label: String) {
    OFF("闪光灯：关"),
    AUTO("闪光灯：自动"),
    ON("闪光灯：开");

    fun next(): FlashMode = when (this) {
        OFF -> AUTO
        AUTO -> ON
        ON -> OFF
    }

    fun toCameraX(): Int = when (this) {
        OFF -> ImageCapture.FLASH_MODE_OFF
        AUTO -> ImageCapture.FLASH_MODE_AUTO
        ON -> ImageCapture.FLASH_MODE_ON
    }

    val icon: ImageVector
        get() = when (this) {
            OFF -> Icons.Rounded.FlashOff
            AUTO -> Icons.Rounded.FlashAuto
            ON -> Icons.Rounded.FlashOn
        }
}

private val ScanMode.icon: ImageVector
    get() = when (this) {
        ScanMode.SINGLE -> Icons.Rounded.DocumentScanner
        ScanMode.BATCH -> Icons.Rounded.BurstMode
        ScanMode.ID_CARD -> Icons.Rounded.Badge
        ScanMode.QR_CODE -> Icons.Rounded.QrCodeScanner
    }

// ---------------------------------------------------------------------------
// Camera scanner screen
// ---------------------------------------------------------------------------

/**
 * Full-screen CameraX scanner for the four OmniScan capture workflows.
 *
 * - [ScanMode.SINGLE] / [ScanMode.BATCH]: live document-edge detection
 *   ([DocumentDetector.detectDocumentCorners] + [DocumentDetector.smoothCorners])
 *   drawn as a translucent teal quad with corner brackets. Every shutter press
 *   saves an upright JPEG through [storage] and reports the smoothed corners.
 * - [ScanMode.ID_CARD]: a dashed ID-1 guide frame; after both sides are taken
 *   they are composed into an A4 sheet with [PageComposer.composeIdCardA4].
 * - [ScanMode.QR_CODE]: throttled ML Kit decoding via
 *   [BarcodeEngine.scanInputImage] with an in-screen result card.
 *
 * The composable owns the camera binding, executors and analyzer lifecycle and
 * releases them when it leaves composition or the CAMERA permission is revoked.
 */
@Composable
fun CameraScannerScreen(
    initialMode: ScanMode = ScanMode.SINGLE,
    targetDocumentId: Long? = null,
    barcodeEngine: BarcodeEngine,
    storage: FileStorageManager,
    onSingleCaptured: (originalPath: String, detectedCorners: CornerPoints, targetDocumentId: Long?) -> Unit,
    onBatchCompleted: (capturedItems: List<Pair<String, CornerPoints>>, targetDocumentId: Long?) -> Unit,
    onIdCardCompleted: (composedBitmapPath: String, targetDocumentId: Long?) -> Unit,
    onBarcodeDetected: (BarcodeResult) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // ---- UI state ---------------------------------------------------------
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var showGrid by rememberSaveable { mutableStateOf(true) }
    var autoDetect by rememberSaveable { mutableStateOf(true) }
    var flashMode by remember { mutableStateOf(FlashMode.OFF) }

    // ---- Permission state -------------------------------------------------
    var hasPermission by remember { mutableStateOf(hasCameraPermission(context)) }
    var permissionDenied by remember { mutableStateOf(false) }
    var canAskAgain by remember { mutableStateOf(true) }

    // ---- Camera / capture state ------------------------------------------
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var previewReady by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var bindAttempt by remember { mutableStateOf(0) }

    // ---- Scanner state ----------------------------------------------------
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }
    var previewAspect by remember { mutableStateOf<Float?>(null) }
    var detectedCorners by remember { mutableStateOf<CornerPoints?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var batchItems by remember { mutableStateOf<List<Pair<String, CornerPoints>>>(emptyList()) }
    var idFront by remember { mutableStateOf<Bitmap?>(null) }
    var idCardStep by remember { mutableStateOf(0) } // 0 = front, 1 = back, 2 = composing
    var isComposingId by remember { mutableStateOf(false) }
    var barcodeCard by remember { mutableStateOf<BarcodeResult?>(null) }

    // Latest callback instances, so long-lived lambdas never invoke a stale one.
    val onSingleCapturedNow by rememberUpdatedState(onSingleCaptured)
    val onBatchCompletedNow by rememberUpdatedState(onBatchCompleted)
    val onIdCardCompletedNow by rememberUpdatedState(onIdCardCompleted)
    val onBarcodeDetectedNow by rememberUpdatedState(onBarcodeDetected)
    val onCloseNow by rememberUpdatedState(onClose)
    val barcodeEngineNow by rememberUpdatedState(barcodeEngine)
    val storageNow by rememberUpdatedState(storage)

    // ---- Executors --------------------------------------------------------
    val analysisExecutor = remember {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "omniscan-analysis").apply { isDaemon = true }
        }
    }
    val captureExecutor = remember {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "omniscan-capture").apply { isDaemon = true }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            analysisExecutor.shutdown()
            captureExecutor.shutdown()
        }
    }

    // ---- Frame analyzer (lives as long as the screen) ---------------------
    val analyzer = remember(barcodeEngine, mainExecutor) {
        ScanFrameAnalyzer(
            barcodeEngine = barcodeEngine,
            mainExecutor = mainExecutor,
            modeProvider = { mode },
            autoDetectProvider = { autoDetect },
            resultVisibleProvider = { barcodeCard != null },
            onDetection = { corners, aspect ->
                detectedCorners = corners
                if (aspect.isFinite() && aspect > 0f) previewAspect = aspect
            },
            onBarcode = { result ->
                barcodeCard = result
                onBarcodeDetectedNow(result)
            },
        )
    }

    // ---- Small helpers ----------------------------------------------------
    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    fun deliverSingle(path: String, corners: CornerPoints) {
        onSingleCapturedNow(path, corners, targetDocumentId)
    }

    fun appendToBatch(path: String, corners: CornerPoints) {
        batchItems = batchItems + (path to corners)
    }

    fun finishBatch() {
        if (batchItems.isEmpty() || isCapturing || isComposingId) return
        val items = batchItems
        batchItems = emptyList()
        onBatchCompletedNow(items, targetDocumentId)
    }

    fun handleClose() {
        if (mode == ScanMode.BATCH && batchItems.isNotEmpty() && !isCapturing && !isComposingId) {
            // Closing a half-finished batch should not silently drop captured pages.
            finishBatch()
        } else {
            onCloseNow()
        }
    }

    fun handleBarcodeResult(result: BarcodeResult) {
        barcodeCard = result
        onBarcodeDetectedNow(result)
    }

    fun retakeIdFront() {
        if (isCapturing || isComposingId) return
        idFront = null
        idCardStep = 0
    }

    fun withFrameCorners(captureMode: ScanMode): CornerPoints {
        if (captureMode != ScanMode.SINGLE && captureMode != ScanMode.BATCH) return CornerPoints.FULL
        return if (autoDetect) detectedCorners ?: CornerPoints.FULL else CornerPoints.FULL
    }

    // ---- ID card: take one side, compose once both are ready --------------
    fun acceptIdCardSide(side: Bitmap) {
        val front = idFront
        if (front == null || front.isRecycled) {
            idFront = side
            idCardStep = 1
            return
        }
        isComposingId = true
        idCardStep = 2
        scope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val sheet = PageComposer.composeIdCardA4(front, side)
                    try {
                        persistBitmap(storageNow, sheet, "idcard")
                    } finally {
                        sheet.recycle()
                    }
                }
            }
            isComposingId = false
            result.onSuccess { composedPath ->
                idFront = null
                idCardStep = 0
                onIdCardCompletedNow(composedPath, targetDocumentId)
            }.onFailure { error ->
                // Keep the front side so the user can simply re-shoot the back side.
                idCardStep = 1
                showMessage("生成 A4 拼合图失败：${error.message ?: "请重试"}")
            }
        }
    }

    // ---- Shutter handlers (all run off the main thread for bitmap work) ---
    fun captureDocumentPhoto(capture: ImageCapture, captureMode: ScanMode) {
        isCapturing = true
        capture.takePicture(
            captureExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    var upright: Bitmap? = null
                    try {
                        val bytes = image.readJpegBytes()
                        upright = decodeJpegToUpright(bytes, image.imageInfo.rotationDegrees, CAPTURE_MAX_SIDE)
                        if (upright == null) {
                            mainExecutor.execute {
                                isCapturing = false
                                showMessage("照片解码失败，请重新拍摄")
                            }
                            return
                        }
                        val path = persistBitmap(storageNow, upright, "scan")
                        mainExecutor.execute {
                            isCapturing = false
                            val corners = withFrameCorners(captureMode)
                            if (captureMode == ScanMode.SINGLE) {
                                deliverSingle(path, corners)
                            } else {
                                appendToBatch(path, corners)
                            }
                        }
                    } catch (t: Throwable) {
                        mainExecutor.execute {
                            isCapturing = false
                            showMessage("保存照片失败：${t.message ?: "请检查存储空间后重试"}")
                        }
                    } finally {
                        image.close()
                        upright?.let { if (!it.isRecycled) it.recycle() }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainExecutor.execute {
                        isCapturing = false
                        showMessage("拍照失败：${exception.message ?: "请重试"}")
                    }
                }
            },
        )
    }

    fun captureIdCardPhoto(capture: ImageCapture) {
        // Snapshot the guide on the main thread; it is the same region the overlay draws.
        val guide = computeIdGuideNorm(overlaySize, previewAspect ?: DEFAULT_FRAME_ASPECT)
        isCapturing = true
        capture.takePicture(
            captureExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    var upright: Bitmap? = null
                    try {
                        upright = decodeJpegToUpright(
                            bytes = image.readJpegBytes(),
                            rotationDegrees = image.imageInfo.rotationDegrees,
                            maxSide = ID_CAPTURE_MAX_SIDE,
                        )
                        val source = upright
                        if (source == null) {
                            mainExecutor.execute {
                                isCapturing = false
                                showMessage("照片解码失败，请重新拍摄")
                            }
                            return
                        }
                        val side = prepareIdCardSide(source, guide)
                        mainExecutor.execute {
                            isCapturing = false
                            acceptIdCardSide(side)
                        }
                    } catch (t: Throwable) {
                        mainExecutor.execute {
                            isCapturing = false
                            showMessage("证件处理失败：${t.message ?: "请重试"}")
                        }
                    } finally {
                        image.close()
                        upright?.let { if (!it.isRecycled) it.recycle() }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainExecutor.execute {
                        isCapturing = false
                        showMessage("拍照失败：${exception.message ?: "请重试"}")
                    }
                }
            },
        )
    }

    fun captureQrPhoto(capture: ImageCapture) {
        isCapturing = true
        capture.takePicture(
            captureExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bitmap = try {
                        decodeJpegToUpright(image.readJpegBytes(), image.imageInfo.rotationDegrees, 2048)
                    } catch (_: Throwable) {
                        null
                    } finally {
                        image.close()
                    }
                    if (bitmap == null) {
                        mainExecutor.execute {
                            isCapturing = false
                            showMessage("照片解码失败，请重试")
                        }
                        return
                    }
                    scope.launch {
                        val results = try {
                            withContext(Dispatchers.Default) { barcodeEngineNow.scanBitmap(bitmap) }
                        } catch (ce: CancellationException) {
                            if (!bitmap.isRecycled) bitmap.recycle()
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                        if (!bitmap.isRecycled) bitmap.recycle()
                        isCapturing = false
                        val first = results.firstOrNull()
                        if (first != null) {
                            handleBarcodeResult(first)
                        } else {
                            showMessage("未识别到二维码或条形码，请靠近一点再试")
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainExecutor.execute {
                        isCapturing = false
                        showMessage("识别失败：${exception.message ?: "请重试"}")
                    }
                }
            },
        )
    }

    fun onShutter() {
        if (isCapturing || isComposingId) return
        val capture = imageCapture
        if (capture == null) {
            showMessage("相机尚未就绪，请稍候重试")
            return
        }
        when (mode) {
            ScanMode.SINGLE, ScanMode.BATCH -> captureDocumentPhoto(capture, mode)
            ScanMode.ID_CARD -> captureIdCardPhoto(capture)
            ScanMode.QR_CODE -> captureQrPhoto(capture)
        }
    }

    fun selectMode(next: ScanMode) {
        if (next == mode || isCapturing || isComposingId) return
        mode = next
        if (next != ScanMode.ID_CARD) {
            idFront = null
            idCardStep = 0
        }
        detectedCorners = null
        barcodeCard = null
    }

    // ---- Launchers --------------------------------------------------------
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (granted) {
            permissionDenied = false
            canAskAgain = true
        } else {
            permissionDenied = true
            val activity = context.findActivity()
            canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null || isCapturing || isComposingId) return@rememberLauncherForActivityResult
        val importMode = mode
        isCapturing = true
        scope.launch {
            var source: Bitmap? = null
            try {
                source = withContext(Dispatchers.IO) {
                    runCatching { decodeUriToUpright(context, uri, IMPORT_MAX_SIDE) }.getOrNull()
                }
                val bitmap = source
                if (bitmap == null) {
                    showMessage("导入失败：无法读取所选图片")
                    return@launch
                }
                when (importMode) {
                    ScanMode.SINGLE, ScanMode.BATCH -> {
                        val corners = withContext(Dispatchers.Default) {
                            if (autoDetect) {
                                runCatching { DocumentDetector.detectDocumentCorners(bitmap) }.getOrNull()
                            } else {
                                null
                            }
                        } ?: CornerPoints.FULL
                        val path = withContext(Dispatchers.IO) {
                            runCatching { persistBitmap(storageNow, bitmap, "import") }.getOrNull()
                        }
                        if (path == null) {
                            showMessage("导入失败：无法保存图片")
                        } else if (importMode == ScanMode.SINGLE) {
                            deliverSingle(path, corners)
                        } else {
                            appendToBatch(path, corners)
                        }
                    }

                    ScanMode.ID_CARD -> {
                        val guide = computeIdGuideNorm(overlaySize, previewAspect ?: DEFAULT_FRAME_ASPECT)
                        val side = withContext(Dispatchers.Default) {
                            runCatching { prepareIdCardSide(bitmap, guide) }.getOrNull()
                        }
                        if (side == null) {
                            showMessage("导入失败：无法处理所选图片")
                        } else {
                            acceptIdCardSide(side)
                        }
                    }

                    ScanMode.QR_CODE -> {
                        val results = withContext(Dispatchers.Default) {
                            runCatching { barcodeEngineNow.scanBitmap(bitmap) }.getOrNull().orEmpty()
                        }
                        val first = results.firstOrNull()
                        if (first != null) {
                            handleBarcodeResult(first)
                        } else {
                            showMessage("所选图片中未识别到二维码或条形码")
                        }
                    }
                }
            } finally {
                isCapturing = false
                source?.let { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    // ---- Permission lifecycle --------------------------------------------
    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = hasCameraPermission(context)
                hasPermission = granted
                if (!granted) {
                    val activity = context.findActivity()
                    canAskAgain = activity != null &&
                        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ---- Camera binding ----------------------------------------------------
    LaunchedEffect(previewView, previewReady, hasPermission, lifecycleOwner, bindAttempt) {
        val view = previewView
        if (!hasPermission || !previewReady || view == null) return@LaunchedEffect

        var provider: ProcessCameraProvider? = null
        var localAnalysis: ImageAnalysis? = null
        try {
            cameraError = null
            val cameraProvider = context.awaitCameraProvider()
            provider = cameraProvider

            // All three use cases share the 4:3 aspect ratio so analysis coordinates,
            // preview content and the captured photo describe the same field of view.
            val aspectSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()

            val previewUseCase = CameraPreview.Builder()
                .setResolutionSelector(aspectSelector)
                .build()
                .also { it.setSurfaceProvider(view.surfaceProvider) }

            val captureUseCase = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(aspectSelector)
                .build()

            val analysisSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        android.util.Size(1280, 960),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                )
                .build()

            val analysisUseCase = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setResolutionSelector(analysisSelector)
                .build()
            analysisUseCase.setAnalyzer(analysisExecutor, analyzer)
            localAnalysis = analysisUseCase

            cameraProvider.unbindAll()
            val boundCamera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                previewUseCase,
                captureUseCase,
                analysisUseCase,
            )
            imageCapture = captureUseCase
            camera = boundCamera
            hasFlashUnit = boundCamera.cameraInfo.hasFlashUnit()
            captureUseCase.flashMode = flashMode.toCameraX()
            if (hasFlashUnit && mode == ScanMode.QR_CODE && flashMode == FlashMode.ON) {
                boundCamera.cameraControl.enableTorch(true)
            }
            // Keep this effect alive until its keys change or the screen leaves composition,
            // so the cleanup below runs exactly when the binding must be released.
            awaitCancellation()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            cameraError = t.message?.takeIf { it.isNotBlank() }?.let { "相机启动失败：$it" }
                ?: "相机启动失败，请检查相机权限或稍后重试"
        } finally {
            localAnalysis?.clearAnalyzer()
            runCatching { provider?.unbindAll() }
            imageCapture = null
            camera = null
            hasFlashUnit = false
        }
    }

    // Keep the still-capture flash mode and QR torch in sync with the top-bar toggle.
    LaunchedEffect(flashMode, mode, imageCapture, camera, hasFlashUnit) {
        runCatching { imageCapture?.flashMode = flashMode.toCameraX() }
        val torchOn = flashMode == FlashMode.ON && mode == ScanMode.QR_CODE && hasFlashUnit
        runCatching { camera?.cameraControl?.enableTorch(torchOn) }
    }

    // Turning live detection off hides the overlay and falls back to a full-frame crop.
    LaunchedEffect(autoDetect) {
        if (!autoDetect) detectedCorners = null
    }

    // ---- Layout ------------------------------------------------------------
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { overlaySize = it },
    ) {
        if (!hasPermission) {
            PermissionGuide(
                denied = permissionDenied,
                canAskAgain = canAskAgain,
                onRequest = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onOpenSettings = { openAppSettings(context) },
                onClose = { onCloseNow() },
            )
        } else {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        setBackgroundColor(android.graphics.Color.BLACK)
                        doOnLayout { previewReady = true }
                        previewView = this
                    }
                },
                onRelease = {
                    previewView = null
                    previewReady = false
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Real-time overlay: detected quad / ID-card guide / QR frame + optional grid.
            ScannerOverlay(
                mode = mode,
                corners = if (autoDetect) detectedCorners else null,
                frameAspect = previewAspect,
                showGrid = showGrid,
                idGuide = if (mode == ScanMode.ID_CARD) {
                    computeIdGuideNorm(overlaySize, previewAspect ?: DEFAULT_FRAME_ASPECT)
                } else {
                    null
                },
                modifier = Modifier.matchParentSize(),
            )

            // Top bar + contextual hint pill.
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ScannerTopBar(
                    title = modeTitle(mode),
                    subtitle = modeSubtitle(mode),
                    showAutoDetect = mode == ScanMode.SINGLE || mode == ScanMode.BATCH,
                    showGrid = showGrid,
                    autoDetect = autoDetect,
                    flashMode = flashMode,
                    onClose = { handleClose() },
                    onToggleGrid = { showGrid = !showGrid },
                    onToggleAutoDetect = { autoDetect = !autoDetect },
                    onCycleFlash = {
                        flashMode = flashMode.next()
                        val cam = camera
                        if (cam != null && !cam.cameraInfo.hasFlashUnit()) {
                            showMessage("当前摄像头不支持闪光灯")
                        }
                    },
                )
                ScannerHint(
                    mode = mode,
                    autoDetect = autoDetect,
                    hasCorners = detectedCorners != null,
                    idCardStep = idCardStep,
                )
            }

            // Bottom controls: mode tabs, gallery import, shutter, batch / front-slot.
            ScannerBottomControls(
                mode = mode,
                isBusy = isCapturing || isComposingId,
                canShutter = imageCapture != null && (cameraError == null),
                batchItems = batchItems,
                idFront = idFront,
                onSelectMode = { selectMode(it) },
                onShutter = { onShutter() },
                onPickGallery = {
                    runCatching { galleryLauncher.launch("image/*") }
                        .onFailure { showMessage("无法打开相册") }
                },
                onFinishBatch = { finishBatch() },
                onRetakeFront = { retakeIdFront() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            // Barcode / QR result card.
            AnimatedVisibility(
                visible = barcodeCard != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 216.dp),
            ) {
                val result = barcodeCard
                if (result != null) {
                    BarcodeResultCard(
                        result = result,
                        isLink = remember(result.rawValue) { barcodeEngineNow.isUrl(result.rawValue) },
                        onCopy = {
                            copyPlainText(context, "条码内容", result.rawValue)
                            showMessage("已复制到剪贴板")
                        },
                        onOpenLink = {
                            if (!openExternalUrl(context, result.rawValue)) {
                                showMessage("没有可打开该链接的应用")
                            }
                        },
                        onDismiss = { barcodeCard = null },
                    )
                }
            }

            // ID-card A4 composition progress.
            if (isComposingId) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.66f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = ScannerPalette.CardSurface,
                        border = BorderStroke(1.dp, ScannerPalette.CardOutline),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator(
                                color = ScannerPalette.Accent,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = "正在生成 A4 拼合图…",
                                color = ScannerPalette.OnDark,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "正在将人像面与国徽面排版到 A4 页面",
                                color = ScannerPalette.OnDarkMuted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // Camera binding failure with a retry action.
            val error = cameraError
            if (error != null && !isComposingId) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.74f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = ScannerPalette.CardSurface,
                        border = BorderStroke(1.dp, ScannerPalette.CardOutline),
                        modifier = Modifier.padding(horizontal = 28.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NoPhotography,
                                contentDescription = null,
                                tint = ScannerPalette.Accent,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "相机不可用",
                                color = ScannerPalette.OnDark,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = error,
                                color = ScannerPalette.OnDarkMuted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(
                                onClick = {
                                    cameraError = null
                                    bindAttempt += 1
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ScannerPalette.Accent,
                                    contentColor = ScannerPalette.AccentDeep,
                                ),
                            ) {
                                Text("重试", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 132.dp, start = 20.dp, end = 20.dp),
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(14.dp),
                    containerColor = ScannerPalette.CardSurface,
                    contentColor = ScannerPalette.OnDark,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Live overlay
// ---------------------------------------------------------------------------

@Composable
private fun ScannerOverlay(
    mode: ScanMode,
    corners: CornerPoints?,
    frameAspect: Float?,
    showGrid: Boolean,
    idGuide: Rect?,
    modifier: Modifier = Modifier,
) {
    val qrProgress by rememberInfiniteTransition(label = "qrScanLine").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "qrScanProgress",
    )

    Canvas(modifier = modifier) {
        val viewW = size.width
        val viewH = size.height
        if (viewW <= 0f || viewH <= 0f) return@Canvas

        val aspect = frameAspect?.takeIf { it.isFinite() && it > 0f } ?: (viewW / viewH)
        val content = fillCenterContentRect(viewW, viewH, aspect)

        // Rule-of-thirds guides first, so highlights draw on top of them.
        if (showGrid && mode != ScanMode.QR_CODE) {
            drawThirdsGrid(viewW, viewH)
        }

        when (mode) {
            ScanMode.SINGLE, ScanMode.BATCH -> {
                if (corners != null) drawDetectedQuad(corners, content)
            }

            ScanMode.ID_CARD -> {
                if (idGuide != null) drawIdCardGuide(idGuide, content)
            }

            ScanMode.QR_CODE -> drawQrScannerFrame(qrProgress)
        }
    }
}

private fun DrawScope.drawThirdsGrid(viewW: Float, viewH: Float) {
    val color = Color.White.copy(alpha = 0.30f)
    val dash = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 9.dp.toPx()), 0f)
    val stroke = 1.dp.toPx()
    for (i in 1..2) {
        val x = viewW * i / 3f
        val y = viewH * i / 3f
        drawLine(color, Offset(x, 0f), Offset(x, viewH), strokeWidth = stroke, pathEffect = dash)
        drawLine(color, Offset(0f, y), Offset(viewW, y), strokeWidth = stroke, pathEffect = dash)
    }
}

private fun DrawScope.drawDetectedQuad(corners: CornerPoints, content: Rect) {
    fun map(point: PointNorm): Offset = Offset(
        x = content.left + point.x.coerceIn(0f, 1f) * content.width,
        y = content.top + point.y.coerceIn(0f, 1f) * content.height,
    )

    val pts = listOf(
        map(corners.topLeft),
        map(corners.topRight),
        map(corners.bottomRight),
        map(corners.bottomLeft),
    )
    val quad = Path().apply {
        moveTo(pts[0].x, pts[0].y)
        lineTo(pts[1].x, pts[1].y)
        lineTo(pts[2].x, pts[2].y)
        lineTo(pts[3].x, pts[3].y)
        close()
    }

    // Translucent teal wash over the detected page, a soft glow, then the crisp edge.
    drawPath(quad, color = ScannerPalette.Accent.copy(alpha = 0.14f))
    drawPath(
        path = quad,
        color = ScannerPalette.Accent.copy(alpha = 0.28f),
        style = Stroke(width = 9.dp.toPx(), join = StrokeJoin.Round),
    )
    drawPath(
        path = quad,
        color = ScannerPalette.Accent,
        style = Stroke(width = 2.5.dp.toPx(), join = StrokeJoin.Round),
    )

    // Four corner brackets: two white rays along the adjacent edges plus a bright dot.
    val ray = 24.dp.toPx()
    val bracketStroke = 4.5.dp.toPx()
    for (i in 0 until 4) {
        val cur = pts[i]
        val prev = pts[(i + 3) % 4]
        val next = pts[(i + 1) % 4]
        drawLine(
            color = Color.White,
            start = cur,
            end = cur + (prev - cur).normalizeSafe() * ray,
            strokeWidth = bracketStroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = Color.White,
            start = cur,
            end = cur + (next - cur).normalizeSafe() * ray,
            strokeWidth = bracketStroke,
            cap = StrokeCap.Round,
        )
        drawCircle(color = Color.White, radius = 3.2.dp.toPx(), center = cur)
    }
}

private fun DrawScope.drawIdCardGuide(guideNorm: Rect, content: Rect) {
    val guide = Rect(
        left = content.left + guideNorm.left * content.width,
        top = content.top + guideNorm.top * content.height,
        right = content.left + guideNorm.right * content.width,
        bottom = content.top + guideNorm.bottom * content.height,
    )
    val radius = CornerRadius(20.dp.toPx(), 20.dp.toPx())

    // Dim everything outside the card frame using an even-odd path.
    val scrim = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(0f, 0f, size.width, size.height))
        addRoundRect(RoundRect(guide, radius))
    }
    drawPath(scrim, color = Color.Black.copy(alpha = 0.45f))

    // Soft glow behind the dashed outline.
    drawRoundRect(
        color = ScannerPalette.Accent.copy(alpha = 0.22f),
        topLeft = guide.topLeft,
        size = guide.size,
        cornerRadius = radius,
        style = Stroke(width = 7.dp.toPx()),
    )
    // Standard card guide frame in white dashes.
    drawRoundRect(
        color = Color.White,
        topLeft = guide.topLeft,
        size = guide.size,
        cornerRadius = radius,
        style = Stroke(
            width = 2.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 9.dp.toPx()), 0f),
        ),
    )
    // Solid accent corner ticks for precise alignment.
    val tick = 22.dp.toPx()
    val stroke = 4.dp.toPx()
    val c = ScannerPalette.Accent
    drawLine(c, Offset(guide.left, guide.top + tick), Offset(guide.left, guide.top), stroke, StrokeCap.Round)
    drawLine(c, Offset(guide.left, guide.top), Offset(guide.left + tick, guide.top), stroke, StrokeCap.Round)
    drawLine(c, Offset(guide.right - tick, guide.top), Offset(guide.right, guide.top), stroke, StrokeCap.Round)
    drawLine(c, Offset(guide.right, guide.top), Offset(guide.right, guide.top + tick), stroke, StrokeCap.Round)
    drawLine(c, Offset(guide.right, guide.bottom - tick), Offset(guide.right, guide.bottom), stroke, StrokeCap.Round)
    drawLine(c, Offset(guide.right, guide.bottom), Offset(guide.right - tick, guide.bottom), stroke, StrokeCap.Round)
    drawLine(c, Offset(guide.left + tick, guide.bottom), Offset(guide.left, guide.bottom), stroke, StrokeCap.Round)
    drawLine(c, Offset(guide.left, guide.bottom), Offset(guide.left, guide.bottom - tick), stroke, StrokeCap.Round)
}

private fun DrawScope.drawQrScannerFrame(progress: Float) {
    val side = min(size.width * 0.68f, size.height * 0.42f)
    val center = Offset(size.width / 2f, size.height * 0.42f)
    val frame = Rect(center.x - side / 2f, center.y - side / 2f, center.x + side / 2f, center.y + side / 2f)
    val radius = CornerRadius(24.dp.toPx(), 24.dp.toPx())

    // Dim outside the viewfinder.
    val scrim = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(0f, 0f, size.width, size.height))
        addRoundRect(RoundRect(frame, radius))
    }
    drawPath(scrim, color = Color.Black.copy(alpha = 0.42f))

    drawRoundRect(
        color = Color.White.copy(alpha = 0.85f),
        topLeft = frame.topLeft,
        size = frame.size,
        cornerRadius = radius,
        style = Stroke(width = 2.dp.toPx()),
    )

    // Four glowing corner brackets sitting just outside the frame.
    val offset = 6.dp.toPx()
    val bracket = 34.dp.toPx()
    val stroke = 5.dp.toPx()
    val c = ScannerPalette.Accent
    fun bracket(corner: Offset, dx: Float, dy: Float) {
        drawLine(c, corner, corner + Offset(dx * bracket, 0f), stroke, StrokeCap.Round)
        drawLine(c, corner, corner + Offset(0f, dy * bracket), stroke, StrokeCap.Round)
    }
    bracket(Offset(frame.left - offset, frame.top - offset), 1f, 1f)
    bracket(Offset(frame.right + offset, frame.top - offset), -1f, 1f)
    bracket(Offset(frame.right + offset, frame.bottom + offset), -1f, -1f)
    bracket(Offset(frame.left - offset, frame.bottom + offset), 1f, -1f)

    // Animated scan line sweeping vertically inside the viewfinder.
    val inset = 30.dp.toPx()
    val lineY = frame.top + inset + (frame.height - inset * 2f) * progress.coerceIn(0f, 1f)
    val start = Offset(frame.left + 10.dp.toPx(), lineY)
    val end = Offset(frame.right - 10.dp.toPx(), lineY)
    drawLine(c.copy(alpha = 0.22f), start, end, strokeWidth = 14.dp.toPx(), cap = StrokeCap.Round)
    drawLine(c.copy(alpha = 0.55f), start, end, strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
    drawLine(Color.White, start, end, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
}

private fun Offset.normalizeSafe(): Offset {
    val length = hypot(x, y)
    return if (length > 1e-4f) Offset(x / length, y / length) else Offset.Zero
}

// ---------------------------------------------------------------------------
// Top bar & hints
// ---------------------------------------------------------------------------

private fun modeTitle(mode: ScanMode): String = when (mode) {
    ScanMode.SINGLE -> "单页扫描"
    ScanMode.BATCH -> "连续拍摄"
    ScanMode.ID_CARD -> "证件双面"
    ScanMode.QR_CODE -> "扫码识别"
}

private fun modeSubtitle(mode: ScanMode): String = when (mode) {
    ScanMode.SINGLE -> "自动识别边缘，拍完即可精修切边"
    ScanMode.BATCH -> "连续拍摄多页，点击右下角完成"
    ScanMode.ID_CARD -> "人像面 + 国徽面，自动拼合 A4"
    ScanMode.QR_CODE -> "对准二维码或条形码，自动识别"
}

@Composable
private fun ScannerTopBar(
    title: String,
    subtitle: String,
    showAutoDetect: Boolean,
    showGrid: Boolean,
    autoDetect: Boolean,
    flashMode: FlashMode,
    onClose: () -> Unit,
    onToggleGrid: () -> Unit,
    onToggleAutoDetect: () -> Unit,
    onCycleFlash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundIconButton(
            icon = Icons.Rounded.Close,
            label = "关闭扫描",
            onClick = onClose,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        ) {
            Text(
                text = title,
                color = ScannerPalette.OnDark,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = ScannerPalette.OnDarkMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToggleIconButton(
                icon = Icons.Rounded.GridOn,
                label = if (showGrid) "隐藏九宫格辅助线" else "显示九宫格辅助线",
                active = showGrid,
                onClick = onToggleGrid,
            )
            if (showAutoDetect) {
                ToggleIconButton(
                    icon = Icons.Rounded.AutoAwesome,
                    label = if (autoDetect) "关闭自动检测边缘" else "开启自动检测边缘",
                    active = autoDetect,
                    onClick = onToggleAutoDetect,
                )
            }
            ToggleIconButton(
                icon = flashMode.icon,
                label = flashMode.label,
                active = flashMode != FlashMode.OFF,
                onClick = onCycleFlash,
            )
        }
    }
}

@Composable
private fun RoundIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.size(42.dp),
        shape = CircleShape,
        color = ScannerPalette.ControlSurface,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
    ) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = ScannerPalette.OnDark,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun ToggleIconButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.size(42.dp),
        shape = CircleShape,
        color = if (active) ScannerPalette.Accent else ScannerPalette.ControlSurface,
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (active) 0f else 0.14f)),
    ) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) ScannerPalette.AccentDeep else ScannerPalette.OnDark,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

@Composable
private fun ScannerHint(
    mode: ScanMode,
    autoDetect: Boolean,
    hasCorners: Boolean,
    idCardStep: Int,
    modifier: Modifier = Modifier,
) {
    val text = when (mode) {
        ScanMode.SINGLE, ScanMode.BATCH -> when {
            !autoDetect -> "自动检测已关闭 · 将按全图裁切"
            hasCorners -> "已锁定文档边缘，点击快门拍摄"
            else -> "将文档放入画面，自动识别纸张边缘"
        }

        ScanMode.ID_CARD -> when (idCardStep) {
            0 -> "第 1/2 步：请拍摄证件人像面"
            1 -> "第 2/2 步：请拍摄证件国徽面"
            else -> "正在生成 A4 拼合图…"
        }

        ScanMode.QR_CODE -> "将二维码 / 条形码放入取景框内"
    }
    val highlighted = (mode == ScanMode.SINGLE || mode == ScanMode.BATCH) && autoDetect && hasCorners

    Surface(
        modifier = modifier.padding(top = 2.dp),
        shape = RoundedCornerShape(50),
        color = Color.Black.copy(alpha = 0.56f),
        border = BorderStroke(
            1.dp,
            if (highlighted) ScannerPalette.Accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (mode == ScanMode.ID_CARD) {
                StepDots(activeIndex = idCardStep.coerceIn(0, 1))
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (highlighted) ScannerPalette.Accent else Color.White.copy(alpha = 0.7f)),
                )
            }
            Text(
                text = text,
                color = ScannerPalette.OnDark,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StepDots(activeIndex: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (index in 0..1) {
            val color = when {
                index < activeIndex -> ScannerPalette.Success
                index == activeIndex -> ScannerPalette.Accent
                else -> Color.White.copy(alpha = 0.32f)
            }
            Box(
                modifier = Modifier
                    .size(if (index == activeIndex) 9.dp else 7.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Bottom controls
// ---------------------------------------------------------------------------

@Composable
private fun ScannerBottomControls(
    mode: ScanMode,
    isBusy: Boolean,
    canShutter: Boolean,
    batchItems: List<Pair<String, CornerPoints>>,
    idFront: Bitmap?,
    onSelectMode: (ScanMode) -> Unit,
    onShutter: () -> Unit,
    onPickGallery: () -> Unit,
    onFinishBatch: () -> Unit,
    onRetakeFront: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ModeTabBar(mode = mode, enabled = !isBusy, onSelectMode = onSelectMode)
        Spacer(Modifier.height(18.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .padding(horizontal = 24.dp),
        ) {
            // Bottom-left: import an existing picture from the gallery.
            Surface(
                onClick = onPickGallery,
                enabled = !isBusy,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(56.dp),
                shape = RoundedCornerShape(18.dp),
                color = ScannerPalette.ControlSurface,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = "从相册导入",
                        tint = ScannerPalette.OnDark,
                        modifier = Modifier.size(25.dp),
                    )
                }
            }

            // Center: large circular shutter.
            ShutterButton(
                enabled = canShutter && !isBusy,
                busy = isBusy,
                label = when (mode) {
                    ScanMode.SINGLE -> "拍摄单页"
                    ScanMode.BATCH -> "连拍一页"
                    ScanMode.ID_CARD -> if (idFront == null) "拍摄证件人像面" else "拍摄证件国徽面"
                    ScanMode.QR_CODE -> "拍照识别二维码"
                },
                onClick = onShutter,
                modifier = Modifier.align(Alignment.Center),
            )

            // Bottom-right: batch thumbnail + count badge, or the captured ID front side.
            when (mode) {
                ScanMode.BATCH -> BatchBadge(
                    items = batchItems,
                    enabled = !isBusy && batchItems.isNotEmpty(),
                    onClick = onFinishBatch,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )

                ScanMode.ID_CARD -> IdFrontSlot(
                    idFront = idFront,
                    enabled = !isBusy,
                    onRetakeFront = onRetakeFront,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )

                else -> Spacer(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(56.dp),
                )
            }
        }
    }
}

@Composable
private fun ModeTabBar(
    mode: ScanMode,
    enabled: Boolean,
    onSelectMode: (ScanMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(30.dp),
        color = Color.Black.copy(alpha = 0.58f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ScanMode.entries.forEach { item ->
                ModeTabItem(
                    item = item,
                    selected = item == mode,
                    enabled = enabled,
                    onClick = { onSelectMode(item) },
                )
            }
        }
    }
}

@Composable
private fun ModeTabItem(
    item: ScanMode,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val foreground = when {
        selected -> ScannerPalette.AccentDeep
        enabled -> ScannerPalette.OnDark
        else -> ScannerPalette.OnDarkMuted.copy(alpha = 0.55f)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) ScannerPalette.Accent else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = foreground,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = item.displayName,
            color = foreground,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ShutterButton(
    enabled: Boolean,
    busy: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ringColor = if (enabled || busy) Color.White else Color.White.copy(alpha = 0.45f)
    val innerScale by animateFloatAsState(
        targetValue = if (busy) 0.76f else 1f,
        label = "shutterInnerScale",
    )
    Box(
        modifier = modifier
            .size(86.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .border(width = 3.5.dp, color = ringColor, shape = CircleShape)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                stateDescription = if (busy) "正在处理" else "就绪"
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(66.dp)
                .graphicsLayer {
                    scaleX = innerScale
                    scaleY = innerScale
                }
                .clip(CircleShape)
                .background(if (enabled || busy) Color.White else Color.White.copy(alpha = 0.55f)),
        )
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(46.dp),
                color = ScannerPalette.AccentDeep,
                strokeWidth = 3.dp,
            )
        }
    }
}

@Composable
private fun BatchBadge(
    items: List<Pair<String, CornerPoints>>,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lastPath = items.lastOrNull()?.first
    Box(modifier = modifier.size(64.dp)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .align(Alignment.Center)
                .clip(RoundedCornerShape(16.dp))
                .background(ScannerPalette.ControlSurface)
                .border(
                    width = 1.dp,
                    color = if (enabled) ScannerPalette.Accent else Color.White.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(16.dp),
                )
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = "完成连拍",
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (lastPath != null) {
                AsyncImage(
                    model = File(lastPath),
                    contentDescription = "最近拍摄的页面缩略图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(15.dp)),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.BurstMode,
                    contentDescription = null,
                    tint = ScannerPalette.OnDarkMuted,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        if (items.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .defaultMinSize(minWidth = 24.dp, minHeight = 24.dp)
                    .clip(CircleShape)
                    .background(ScannerPalette.Accent)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = items.size.coerceAtMost(99).toString(),
                    color = ScannerPalette.AccentDeep,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun IdFrontSlot(
    idFront: Bitmap?,
    enabled: Boolean,
    onRetakeFront: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val preview: ImageBitmap? = remember(idFront) {
        idFront?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    Box(modifier = modifier.size(64.dp)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .align(Alignment.Center)
                .clip(RoundedCornerShape(16.dp))
                .background(ScannerPalette.ControlSurface)
                .border(
                    width = 1.dp,
                    color = if (preview != null) ScannerPalette.Success else Color.White.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(16.dp),
                )
                .clickable(
                    enabled = enabled && preview != null,
                    role = Role.Button,
                    onClickLabel = "重拍证件人像面",
                    onClick = onRetakeFront,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) {
                Image(
                    bitmap = preview,
                    contentDescription = "已拍证件人像面，点击可重拍",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Badge,
                    contentDescription = "尚未拍摄证件人像面",
                    tint = ScannerPalette.OnDarkMuted,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        if (preview != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(ScannerPalette.Success),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = ScannerPalette.AccentDeep,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Barcode result card
// ---------------------------------------------------------------------------

@Composable
private fun BarcodeResultCard(
    result: BarcodeResult,
    isLink: Boolean,
    onCopy: () -> Unit,
    onOpenLink: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(24.dp),
        color = ScannerPalette.CardSurface,
        border = BorderStroke(1.dp, ScannerPalette.CardOutline),
        shadowElevation = 10.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(ScannerPalette.Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = null,
                        tint = ScannerPalette.Accent,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "识别成功",
                        color = ScannerPalette.OnDark,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${result.formatName} · ${result.displayType}",
                        color = ScannerPalette.OnDarkMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭结果卡片并继续扫描",
                        tint = ScannerPalette.OnDarkMuted,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.White.copy(alpha = 0.06f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = result.rawValue,
                        color = ScannerPalette.OnDark,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCopy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.26f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ScannerPalette.OnDark),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(text = "复制内容", fontSize = 13.sp, maxLines = 1)
                }
                if (isLink) {
                    Button(
                        onClick = onOpenLink,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ScannerPalette.Accent,
                            contentColor = ScannerPalette.AccentDeep,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "打开链接",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Permission guide
// ---------------------------------------------------------------------------

@Composable
private fun PermissionGuide(
    denied: Boolean,
    canAskAgain: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val permanentlyDenied = denied && !canAskAgain

    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
        ) {
            // Soft brand-colored blobs for depth.
            Canvas(modifier = Modifier.matchParentSize()) {
                drawCircle(
                    color = colors.primary.copy(alpha = 0.07f),
                    radius = size.minDimension * 0.55f,
                    center = Offset(size.width * 0.94f, size.height * 0.05f),
                )
                drawCircle(
                    color = colors.secondary.copy(alpha = 0.08f),
                    radius = size.minDimension * 0.40f,
                    center = Offset(size.width * 0.04f, size.height * 0.93f),
                )
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    tint = colors.onBackground,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // Layered camera badge.
                Box(
                    modifier = Modifier
                        .size(148.dp)
                        .clip(CircleShape)
                        .background(colors.primary.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(116.dp)
                            .clip(CircleShape)
                            .background(colors.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(84.dp)
                                .clip(RoundedCornerShape(26.dp))
                                .background(colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (permanentlyDenied) Icons.Rounded.NoPhotography else Icons.Rounded.CameraAlt,
                                contentDescription = null,
                                tint = colors.onPrimaryContainer,
                                modifier = Modifier.size(42.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(28.dp))

                Text(
                    text = if (permanentlyDenied) "相机权限已被关闭" else "开启相机，开始扫描",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = when {
                        permanentlyDenied ->
                            "请前往系统设置，为 OmniScan 开启「相机」权限；返回后即可继续拍摄文档与扫码。"

                        denied ->
                            "没有相机权限，无法拍摄文档和扫描二维码。授权后即可体验智能切边、证件双面和连续拍摄。"

                        else ->
                            "OmniScan 需要使用相机来拍摄文档、自动识别纸张边缘并扫描二维码。所有图片仅保存在本机。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                )

                Spacer(Modifier.height(28.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PermissionFeatureRow(
                        icon = Icons.Rounded.DocumentScanner,
                        text = "实时识别文档边缘，自动切边校正",
                    )
                    PermissionFeatureRow(
                        icon = Icons.Rounded.Badge,
                        text = "证件正反面一键拼合 A4 纸",
                    )
                    PermissionFeatureRow(
                        icon = Icons.Rounded.QrCodeScanner,
                        text = "二维码与条形码即扫即得",
                    )
                }

                Spacer(Modifier.height(32.dp))

                Button(
                    onClick = if (permanentlyDenied) onOpenSettings else onRequest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 360.dp)
                        .height(54.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = if (permanentlyDenied) Icons.Rounded.Settings else Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            permanentlyDenied -> "前往系统设置开启"
                            denied -> "重新授权相机"
                            else -> "允许使用相机"
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onClose) {
                    Text(
                        text = "暂不开启，返回上一页",
                        color = colors.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionFeatureRow(icon: ImageVector, text: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                fontSize = 13.sp,
            )
        }
    }
}

@Preview(name = "相机权限引导 · Light", showBackground = true)
@Composable
private fun PermissionGuidePreview() {
    OmniScanTheme(darkTheme = false) {
        PermissionGuide(
            denied = false,
            canAskAgain = true,
            onRequest = {},
            onOpenSettings = {},
            onClose = {},
        )
    }
}

// ---------------------------------------------------------------------------
// Frame analyzer
// ---------------------------------------------------------------------------

/**
 * CameraX [ImageAnalysis.Analyzer] shared by every scan mode.
 *
 * Analysis frames are requested as RGBA_8888, converted to an upright bitmap and
 * throttled: ~200 ms for corner detection, ~260 ms for barcode decoding. Only
 * [analyze] runs on the analysis executor; state is handed back to the main
 * thread through [mainExecutor].
 */
private class ScanFrameAnalyzer(
    private val barcodeEngine: BarcodeEngine,
    private val mainExecutor: Executor,
    private val modeProvider: () -> ScanMode,
    private val autoDetectProvider: () -> Boolean,
    private val resultVisibleProvider: () -> Boolean,
    private val onDetection: (corners: CornerPoints?, frameAspect: Float) -> Unit,
    private val onBarcode: (BarcodeResult) -> Unit,
) : ImageAnalysis.Analyzer {

    private var lastAnalysisAt = 0L
    private var previousCorners: CornerPoints? = null
    private var missStreak = 0
    private var lastMode: ScanMode? = null

    @Volatile
    private var qrInFlight = false

    override fun analyze(image: ImageProxy) {
        val mode = modeProvider()
        val now = SystemClock.elapsedRealtime()

        if (mode != lastMode) {
            lastMode = mode
            previousCorners = null
            missStreak = 0
            lastAnalysisAt = 0L
        }
        val interval = if (mode == ScanMode.QR_CODE) QR_INTERVAL_MS else DETECT_INTERVAL_MS
        if (now - lastAnalysisAt < interval) {
            image.close()
            return
        }
        lastAnalysisAt = now

        val upright = try {
            image.toUprightBitmap()
        } catch (_: Throwable) {
            null
        } finally {
            image.close()
        }
        if (upright == null || upright.isRecycled) return

        val aspect = upright.width.toFloat() / upright.height.toFloat()

        when (mode) {
            ScanMode.SINGLE, ScanMode.BATCH -> {
                var smoothed: CornerPoints? = null
                if (autoDetectProvider()) {
                    val raw = try {
                        DocumentDetector.detectDocumentCorners(upright)
                    } catch (_: Throwable) {
                        null
                    }
                    if (raw == null) {
                        missStreak += 1
                    } else {
                        missStreak = 0
                    }
                    smoothed = if (missStreak > MAX_MISS_STREAK) {
                        // Give up on a vanished document so the overlay does not stick forever.
                        previousCorners = null
                        null
                    } else {
                        DocumentDetector.smoothCorners(previousCorners, raw).also { previousCorners = it }
                    }
                } else {
                    previousCorners = null
                    missStreak = 0
                }
                upright.recycle()
                mainExecutor.execute { onDetection(smoothed, aspect) }
            }

            ScanMode.ID_CARD -> {
                // The guide frame is fixed; only report the frame aspect for exact mapping.
                upright.recycle()
                previousCorners = null
                missStreak = 0
                mainExecutor.execute { onDetection(null, aspect) }
            }

            ScanMode.QR_CODE -> {
                if (qrInFlight || resultVisibleProvider()) {
                    upright.recycle()
                    return
                }
                qrInFlight = true
                val inputImage = try {
                    InputImage.fromBitmap(upright, 0)
                } catch (_: Throwable) {
                    qrInFlight = false
                    upright.recycle()
                    return
                }
                try {
                    barcodeEngine.scanInputImage(
                        inputImage = inputImage,
                        onSuccess = { results ->
                            val first = results.firstOrNull()
                            if (first != null) {
                                mainExecutor.execute {
                                    if (!resultVisibleProvider()) onBarcode(first)
                                }
                            }
                        },
                        onComplete = {
                            qrInFlight = false
                            if (!upright.isRecycled) upright.recycle()
                        },
                    )
                } catch (_: Throwable) {
                    qrInFlight = false
                    if (!upright.isRecycled) upright.recycle()
                }
            }
        }
    }

    private companion object {
        /** Consecutive misses (~1.2 s) before the detected quad is cleared. */
        const val MAX_MISS_STREAK = 6
    }
}

// ---------------------------------------------------------------------------
// Geometry helpers
// ---------------------------------------------------------------------------

/**
 * Rectangle covered by content of [frameAspect] (width / height) when it is
 * centered and scaled to cover the whole view — the same geometry as
 * `ContentScale.Crop` / PreviewView's `FILL_CENTER`. The returned rect can be
 * larger than the view on the cropped axis.
 */
private fun fillCenterContentRect(viewWidth: Float, viewHeight: Float, frameAspect: Float): Rect {
    if (viewWidth <= 0f || viewHeight <= 0f || !frameAspect.isFinite() || frameAspect <= 0f) {
        return Rect(0f, 0f, max(viewWidth, 0f), max(viewHeight, 0f))
    }
    val scale = max(viewWidth / frameAspect, viewHeight)
    val displayedWidth = frameAspect * scale
    val displayedHeight = scale
    val left = (viewWidth - displayedWidth) / 2f
    val top = (viewHeight - displayedHeight) / 2f
    return Rect(left, top, left + displayedWidth, top + displayedHeight)
}

/**
 * Maps the on-screen dashed ID-card guide into normalized preview-frame
 * coordinates so the captured photo can be cropped to exactly what the user saw.
 * The guide is 86% of the preview width, centered horizontally, with its center
 * at 44% of the preview height and an ID-1 aspect ratio.
 */
private fun computeIdGuideNorm(viewSize: IntSize, frameAspect: Float): Rect {
    val viewWidth = if (viewSize.width > 1) viewSize.width.toFloat() else 1000f
    val viewHeight = if (viewSize.height > 1) viewSize.height.toFloat() else 2000f
    val aspect = if (frameAspect.isFinite() && frameAspect > 0f) frameAspect else DEFAULT_FRAME_ASPECT
    val content = fillCenterContentRect(viewWidth, viewHeight, aspect)
    if (content.width <= 0f || content.height <= 0f) return Rect(0.25f, 0.35f, 0.75f, 0.60f)

    val guideWidth = viewWidth * ID_GUIDE_WIDTH_FRACTION
    val guideHeight = guideWidth / ID_CARD_ASPECT
    val guideLeft = (viewWidth - guideWidth) / 2f
    val guideTop = viewHeight * ID_GUIDE_CENTER_Y_FRACTION - guideHeight / 2f

    val left = ((guideLeft - content.left) / content.width).coerceIn(0f, 1f)
    val top = ((guideTop - content.top) / content.height).coerceIn(0f, 1f)
    val right = ((guideLeft + guideWidth - content.left) / content.width).coerceIn(0f, 1f)
    val bottom = ((guideTop + guideHeight - content.top) / content.height).coerceIn(0f, 1f)
    return Rect(
        left = left,
        top = top,
        right = max(right, left + 0.08f).coerceAtMost(1f),
        bottom = max(bottom, top + 0.05f).coerceAtMost(1f),
    )
}

// ---------------------------------------------------------------------------
// Bitmap / camera helpers
// ---------------------------------------------------------------------------

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    runCatching { context.startActivity(intent) }
}

private suspend fun Context.awaitCameraProvider(): ProcessCameraProvider =
    suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(this@awaitCameraProvider)
        future.addListener(
            {
                if (continuation.isActive) {
                    try {
                        continuation.resume(future.get())
                    } catch (t: Throwable) {
                        continuation.resumeWithException(t)
                    }
                }
            },
            ContextCompat.getMainExecutor(this@awaitCameraProvider),
        )
    }

/**
 * The single integration point with [FileStorageManager].
 *
 * Every bitmap produced by the scanner (captures, gallery imports, the composed
 * ID-card A4 sheet) is persisted as JPEG through this helper, so an API change
 * in the storage layer only needs to be reflected here.
 */
private fun persistBitmap(storage: FileStorageManager, bitmap: Bitmap, prefix: String): String {
    val saved: String? = storage.saveBitmap(bitmap, prefix)
    return saved ?: throw IOException("无法保存图片到本地存储")
}

/** Copies the JPEG payload of an in-memory capture into a byte array. */
private fun ImageProxy.readJpegBytes(): ByteArray {
    val buffer = planes.first().buffer
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    return bytes
}

/**
 * Converts an RGBA_8888 analysis frame into an upright ARGB_8888 bitmap. The
 * padded row stride produced by some devices is cropped away before rotating by
 * the frame's rotation degrees.
 */
private fun ImageProxy.toUprightBitmap(): Bitmap? {
    if (width <= 0 || height <= 0) return null
    val plane = planes.firstOrNull() ?: return null
    val pixelStride = plane.pixelStride
    if (pixelStride != 4) return null
    val rowPadding = plane.rowStride - pixelStride * width
    if (rowPadding < 0) return null
    val paddedWidth = width + rowPadding / pixelStride
    val buffer = plane.buffer
    val raw = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
    buffer.rewind()
    raw.copyPixelsFromBuffer(buffer)
    val cropped = if (paddedWidth == width) {
        raw
    } else {
        Bitmap.createBitmap(raw, 0, 0, width, height).also { raw.recycle() }
    }
    return rotateForDisplay(cropped, imageInfo.rotationDegrees)
}

/** Decodes [bytes] with sub-sampling so the longest side stays near [maxSide], then rotates upright. */
private fun decodeJpegToUpright(bytes: ByteArray, rotationDegrees: Int, maxSide: Int): Bitmap? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    return rotateForDisplay(decoded, rotationDegrees)
}

/** Decodes a gallery [Uri] down-sampled to [maxSide] and applies its EXIF orientation. */
private fun decodeUriToUpright(context: Context, uri: Uri, maxSide: Int): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream -> BitmapFactory.decodeStream(stream, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val options = BitmapFactory.Options().apply {
        inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, options)
    } ?: return null

    val orientation = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    return applyExifOrientation(decoded, orientation)
}

private fun computeInSampleSize(width: Int, height: Int, maxSide: Int): Int {
    val longest = max(width, height)
    if (longest <= maxSide || maxSide <= 0) return 1
    return ceil(longest.toDouble() / maxSide.toDouble()).toInt().coerceAtLeast(1)
}

/** Rotates [source] clockwise by [degrees]; recycles the source when a new bitmap is created. */
private fun rotateForDisplay(source: Bitmap, degrees: Int): Bitmap {
    val normalized = ((degrees % 360) + 360) % 360
    if (normalized == 0) return source
    val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
    val rotated = try {
        Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    } catch (_: Throwable) {
        return source
    }
    if (rotated !== source) {
        runCatching { source.recycle() }
    }
    return rotated
}

private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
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
        else -> return source
    }
    return try {
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (rotated !== source) source.recycle()
        rotated
    } catch (_: Throwable) {
        source
    }
}

/**
 * Produces the card-sized bitmap for one ID-card side: prefers the perspective
 * corrected auto-detected quad when it sits inside the guide frame and has a
 * card-like aspect ratio, otherwise crops exactly the guide region.
 */
private fun prepareIdCardSide(source: Bitmap, guideNorm: Rect): Bitmap {
    val detected = runCatching { DocumentDetector.detectDocumentCorners(source) }.getOrNull()
    if (detected != null && quadMatchesGuide(detected, guideNorm)) {
        val warped = runCatching { ImageEnhancer.warpPerspective(source, detected) }.getOrNull()
        if (warped != null && !warped.isRecycled && warped.width >= 32 && warped.height >= 32) {
            val ratio = warped.width.toFloat() / warped.height.toFloat()
            if (ratio in 1.20f..2.10f) return warped
        }
        if (warped != null && warped !== source && !warped.isRecycled) {
            runCatching { warped.recycle() }
        }
    }

    val left = (guideNorm.left * source.width).roundToInt().coerceIn(0, source.width - 1)
    val top = (guideNorm.top * source.height).roundToInt().coerceIn(0, source.height - 1)
    val right = (guideNorm.right * source.width).roundToInt().coerceIn(left + 1, source.width)
    val bottom = (guideNorm.bottom * source.height).roundToInt().coerceIn(top + 1, source.height)
    return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
}

/** True when the detected quad is centered on and comparable in area to the guide region. */
private fun quadMatchesGuide(corners: CornerPoints, guide: Rect): Boolean {
    val pts = listOf(corners.topLeft, corners.topRight, corners.bottomRight, corners.bottomLeft)
    val centerX = pts.sumOf { it.x.toDouble() } / 4.0
    val centerY = pts.sumOf { it.y.toDouble() } / 4.0
    val marginX = max(guide.width * 0.12f, 0.03f)
    val marginY = max(guide.height * 0.12f, 0.03f)
    if (centerX < guide.left - marginX || centerX > guide.right + marginX) return false
    if (centerY < guide.top - marginY || centerY > guide.bottom + marginY) return false

    var twiceArea = 0.0
    for (i in 0 until 4) {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        twiceArea += a.x.toDouble() * b.y - b.x.toDouble() * a.y
    }
    val quadArea = abs(twiceArea) / 2.0
    val guideArea = guide.width.toDouble() * guide.height.toDouble()
    if (guideArea <= 1e-6) return false
    val areaRatio = quadArea / guideArea
    return areaRatio in 0.35..3.0
}

// ---------------------------------------------------------------------------
// Clipboard / link helpers
// ---------------------------------------------------------------------------

private fun copyPlainText(context: Context, label: String, value: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    runCatching { manager?.setPrimaryClip(ClipData.newPlainText(label, value)) }
}

/** Opens an already validated http(s) / www barcode payload in an external browser. */
private fun openExternalUrl(context: Context, rawValue: String): Boolean {
    val trimmed = rawValue.trim()
    val normalized = if (trimmed.startsWith("www.", ignoreCase = true)) "https://$trimmed" else trimmed
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized)))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

package com.omniscan.app.ui.navigation

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.omniscan.app.AppContainer
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.model.ScanMode
import com.omniscan.app.engine.cv.DocumentDetector
import com.omniscan.app.engine.cv.ImageEnhancer
import com.omniscan.app.ui.editor.PageEditorScreen
import com.omniscan.app.ui.home.DocumentDetailRoute
import com.omniscan.app.ui.home.HomeRoute
import com.omniscan.app.ui.scanner.CameraScannerScreen
import com.omniscan.app.ui.scanner.CropAdjustScreen
import com.omniscan.app.ui.settings.SettingsScreen
import com.omniscan.app.ui.tools.BookSplitScreen
import com.omniscan.app.ui.tools.ExamEraserScreen
import com.omniscan.app.ui.tools.IdPhotoScreen
import com.omniscan.app.ui.tools.OfficeConvertMode
import com.omniscan.app.ui.tools.OfficeConvertScreen
import com.omniscan.app.ui.tools.PdfAdvancedMode
import com.omniscan.app.ui.tools.PdfAdvancedToolsScreen
import com.omniscan.app.ui.tools.PdfToolMode
import com.omniscan.app.ui.tools.PdfToolsScreen
import com.omniscan.app.ui.tools.QrScannerScreen
import com.omniscan.app.ui.tools.SmartCounterScreen
import com.omniscan.app.ui.tools.ToolsScreen
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// Lightweight in-memory hand-off between destinations
// ---------------------------------------------------------------------------

/**
 * 切边页的输入：可能是刚拍摄 / 导入的新图片，也可能是编辑器里已有的页面快照。
 * 路径与完整 [ScanPage] 不进入路由字符串，避免文件路径中的 `/`、`?` 等字符破坏匹配。
 */
data class PendingCrop(
    val originalImagePath: String,
    val initialCorners: CornerPoints,
    val targetDocumentId: Long? = null,
    val folderId: Long? = null,
    val title: String? = null,
    val existingPage: ScanPage? = null,
)

/**
 * 只保存跨页面传递所需的短期数据。条目在切边页销毁时清理；进程重建后丢失时
 * 切边页会安全返回上一页，不会用非法路由参数崩溃。
 */
object PendingCaptureHolder {

    private val crops = LinkedHashMap<String, PendingCrop>()

    fun putCrop(payload: PendingCrop): String {
        val key = UUID.randomUUID().toString()
        synchronized(crops) {
            crops[key] = payload
            // 正常流程最多只有一个待确认切边；限制容量，防止异常退出导致长期累积。
            while (crops.size > MAX_ENTRIES) {
                val oldest = crops.keys.firstOrNull() ?: break
                crops.remove(oldest)
            }
        }
        return key
    }

    fun findCrop(key: String): PendingCrop? = synchronized(crops) { crops[key] }

    fun removeCrop(key: String) {
        synchronized(crops) { crops.remove(key) }
    }

    private const val MAX_ENTRIES = 8
}

// ---------------------------------------------------------------------------
// Routes
// ---------------------------------------------------------------------------

private object Routes {
    const val MAIN = "main"

    const val CAMERA = "camera?mode={mode}&docId={docId}"
    fun camera(mode: ScanMode, targetDocumentId: Long? = null): String =
        "camera?mode=${mode.name}&docId=${targetDocumentId ?: 0L}"

    const val CROP = "crop/{key}"
    fun crop(key: String): String = "crop/$key"

    const val DOCUMENT_DETAIL = "document/{documentId}"
    fun documentDetail(documentId: Long): String = "document/$documentId"

    const val PAGE_EDITOR = "editor/{documentId}/{pageId}"
    fun pageEditor(documentId: Long, pageId: Long): String = "editor/$documentId/$pageId"

    const val PDF_TOOLS = "pdf-tools/{mode}"
    fun pdfTools(mode: PdfToolMode): String = "pdf-tools/${mode.name}"

    const val QR_SCANNER = "qr-scanner"

    const val EXAM_ERASER = "exam_eraser"

    const val BOOK_SPLIT = "book_split"

    const val SMART_COUNTER = "smart_counter"

    const val OFFICE_CONVERT = "office_convert/{mode}"
    fun officeConvert(mode: OfficeConvertMode): String = "office_convert/${mode.name}"

    const val PDF_ADVANCED = "pdf_advanced/{mode}"
    fun pdfAdvanced(mode: PdfAdvancedMode): String = "pdf_advanced/${mode.name}"

    const val SETTINGS = "settings"

    const val ID_PHOTO = "id_photo"
}

private object Args {
    const val MODE = "mode"
    const val DOC_ID = "docId"
    const val KEY = "key"
    const val DOCUMENT_ID = "documentId"
    const val PAGE_ID = "pageId"
}

private enum class MainTab(
    val label: String,
    val icon: ImageVector,
) {
    DOCUMENTS("文档", Icons.Rounded.Description),
    SCAN("扫描", Icons.Rounded.DocumentScanner),
    TOOLS("工具箱", Icons.Rounded.Build),
}

// ---------------------------------------------------------------------------
// Navigation graph
// ---------------------------------------------------------------------------

/**
 * OmniScan 的全应用导航图。
 *
 * - 主框架包含「文档 / 扫描 / 工具箱」三个底部 Tab；
 * - 扫描流程统一经由切边页确认，再增强、落库并打开文档详情；
 * - 连拍、证件双面、分享导入与相册导入在后台批量处理，期间显示阻塞进度层；
 * - [incomingIntent] 用于处理 `ACTION_SEND`、`ACTION_SEND_MULTIPLE` 与
 *   `com.omniscan.app.action.SCAN_TO_PDF`，处理后通过 [onIncomingIntentConsumed] 清除，
 *   避免配置变更或重组时重复触发。
 */
@Composable
fun OmniScanNavGraph(
    container: AppContainer,
    incomingIntent: Intent? = null,
    onIncomingIntentConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()

    var selectedTabName by rememberSaveable { mutableStateOf(MainTab.DOCUMENTS.name) }
    val selectedTab = remember(selectedTabName) {
        MainTab.entries.firstOrNull { it.name == selectedTabName } ?: MainTab.DOCUMENTS
    }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var pendingFolderId by remember { mutableStateOf<Long?>(null) }

    fun showToast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun openDocument(documentId: Long) {
        selectedTabName = MainTab.DOCUMENTS.name
        navController.navigate(Routes.documentDetail(documentId)) {
            popUpTo(Routes.MAIN) { inclusive = false }
            launchSingleTop = true
        }
    }

    fun launchCamera(
        mode: ScanMode,
        targetDocumentId: Long? = null,
        folderId: Long? = null,
    ) {
        pendingFolderId = folderId
        navController.navigate(Routes.camera(mode, targetDocumentId))
    }

    fun handleSingleCaptured(
        originalPath: String,
        corners: CornerPoints,
        targetDocumentId: Long?,
    ) {
        val target = targetDocumentId?.takeIf { it > 0L }
        val key = PendingCaptureHolder.putCrop(
            PendingCrop(
                originalImagePath = originalPath,
                initialCorners = corners,
                targetDocumentId = target,
                folderId = if (target == null) pendingFolderId else null,
                title = if (target == null) newDocumentTitle("扫描文档") else null,
            ),
        )
        navController.navigate(Routes.crop(key))
    }

    fun handleBatchCaptured(
        items: List<Pair<String, CornerPoints>>,
        targetDocumentId: Long?,
    ) {
        if (items.isEmpty() || busyMessage != null) return
        val target = targetDocumentId?.takeIf { it > 0L }
        val folderId = if (target == null) pendingFolderId else null
        scope.launch {
            busyMessage = "正在处理 ${items.size} 页…"
            try {
                val documentId = createDocumentFromCaptured(
                    container = container,
                    items = items,
                    targetDocumentId = target,
                    folderId = folderId,
                )
                pendingFolderId = null
                openDocument(documentId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                showToast("批量扫描失败：${t.message ?: "请稍后重试"}")
            } finally {
                busyMessage = null
            }
        }
    }

    fun handleIdCardCompleted(composedPath: String, targetDocumentId: Long?) {
        if (busyMessage != null) return
        val target = targetDocumentId?.takeIf { it > 0L }
        val folderId = if (target == null) pendingFolderId else null
        scope.launch {
            busyMessage = "正在保存证件扫描…"
            try {
                val documentId = createDocumentFromIdCard(
                    container = container,
                    composedPath = composedPath,
                    targetDocumentId = target,
                    folderId = folderId,
                )
                pendingFolderId = null
                openDocument(documentId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                showToast("保存证件扫描失败：${t.message ?: "请稍后重试"}")
            } finally {
                busyMessage = null
            }
        }
    }

    fun handleImport(
        uris: List<Uri>,
        folderId: Long?,
        titlePrefix: String,
        targetDocumentId: Long? = null,
    ) {
        if (uris.isEmpty() || busyMessage != null) return
        val target = targetDocumentId?.takeIf { it > 0L }
        scope.launch {
            busyMessage = "正在导入 ${uris.size} 张图片…"
            try {
                val documentId = createDocumentFromUris(
                    container = container,
                    uris = uris,
                    targetDocumentId = target,
                    folderId = folderId,
                    title = newDocumentTitle(titlePrefix),
                )
                pendingFolderId = null
                openDocument(documentId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                showToast("导入失败：${t.message ?: "请检查图片后重试"}")
            } finally {
                busyMessage = null
            }
        }
    }

    BackHandler(enabled = busyMessage != null) { }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = Routes.MAIN,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(Routes.MAIN) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        NavigationBar {
                            MainTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = selectedTab == tab,
                                    onClick = { selectedTabName = tab.name },
                                    icon = {
                                        Icon(
                                            imageVector = tab.icon,
                                            contentDescription = tab.label,
                                        )
                                    },
                                    label = { Text(tab.label) },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        when (selectedTab) {
                            MainTab.DOCUMENTS -> HomeRoute(
                                repository = container.repository,
                                onOpenDocument = { documentId -> openDocument(documentId) },
                                onOpenCamera = { mode, folderId ->
                                    launchCamera(mode = mode, folderId = folderId)
                                },
                                onImportImages = { uris ->
                                    handleImport(
                                        uris = uris,
                                        folderId = null,
                                        titlePrefix = "导入扫描",
                                    )
                                },
                                modifier = Modifier.fillMaxSize(),
                            )

                            MainTab.SCAN -> CameraScannerScreen(
                                initialMode = ScanMode.SINGLE,
                                targetDocumentId = null,
                                barcodeEngine = container.barcodeEngine,
                                storage = container.storage,
                                onSingleCaptured = { path, corners, target ->
                                    handleSingleCaptured(path, corners, target)
                                },
                                onBatchCompleted = { items, target ->
                                    handleBatchCaptured(items, target)
                                },
                                onIdCardCompleted = { path, target ->
                                    handleIdCardCompleted(path, target)
                                },
                                onBarcodeDetected = { _ -> Unit },
                                onClose = { selectedTabName = MainTab.DOCUMENTS.name },
                            )

                            MainTab.TOOLS -> ToolsScreen(
                                onOpenIdCardScan = {
                                    launchCamera(mode = ScanMode.ID_CARD)
                                },
                                onOpenBatchScan = {
                                    launchCamera(mode = ScanMode.BATCH)
                                },
                                onOpenPdfTools = { mode ->
                                    navController.navigate(Routes.pdfTools(mode))
                                },
                                onOpenQrScanner = {
                                    navController.navigate(Routes.QR_SCANNER)
                                },
                                onOpenExamEraser = {
                                    navController.navigate(Routes.EXAM_ERASER)
                                },
                                onOpenBookSplit = {
                                    navController.navigate(Routes.BOOK_SPLIT)
                                },
                                onOpenSmartCounter = {
                                    navController.navigate(Routes.SMART_COUNTER)
                                },
                                onOpenOfficeConvert = { mode ->
                                    navController.navigate(Routes.officeConvert(mode))
                                },
                                onOpenPdfAdvanced = { mode ->
                                    navController.navigate(Routes.pdfAdvanced(mode))
                                },
                                onOpenSettings = {
                                    navController.navigate(Routes.SETTINGS)
                                },
                                onOpenIdPhoto = {
                                    navController.navigate(Routes.ID_PHOTO)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }

            composable(
                route = Routes.DOCUMENT_DETAIL,
                arguments = listOf(
                    navArgument(Args.DOCUMENT_ID) { type = NavType.LongType },
                ),
            ) { entry ->
                val documentId = entry.arguments?.getLong(Args.DOCUMENT_ID) ?: 0L
                DocumentDetailRoute(
                    documentId = documentId,
                    repository = container.repository,
                    onBack = { navController.popBackStack() },
                    onEditPage = { docId, pageId ->
                        navController.navigate(Routes.pageEditor(docId, pageId))
                    },
                    onAddPageFromCamera = { docId ->
                        launchCamera(
                            mode = ScanMode.SINGLE,
                            targetDocumentId = docId,
                        )
                    },
                    onAddPageFromGallery = { docId, uris ->
                        handleImport(
                            uris = uris,
                            folderId = null,
                            titlePrefix = "追加页面",
                            targetDocumentId = docId,
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            composable(
                route = Routes.PAGE_EDITOR,
                arguments = listOf(
                    navArgument(Args.DOCUMENT_ID) { type = NavType.LongType },
                    navArgument(Args.PAGE_ID) {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                ),
            ) { entry ->
                val documentId = entry.arguments?.getLong(Args.DOCUMENT_ID) ?: 0L
                val pageId = entry.arguments?.getLong(Args.PAGE_ID) ?: 0L
                PageEditorScreen(
                    documentId = documentId,
                    pageId = pageId,
                    repository = container.repository,
                    onBack = { navController.popBackStack() },
                    onRecrop = { page ->
                        val key = PendingCaptureHolder.putCrop(
                            PendingCrop(
                                originalImagePath = page.originalImagePath,
                                initialCorners = page.corners,
                                existingPage = page,
                            ),
                        )
                        navController.navigate(Routes.crop(key))
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            composable(
                route = Routes.CAMERA,
                arguments = listOf(
                    navArgument(Args.MODE) {
                        type = NavType.StringType
                        defaultValue = ScanMode.SINGLE.name
                    },
                    navArgument(Args.DOC_ID) {
                        type = NavType.LongType
                        defaultValue = 0L
                    },
                ),
            ) { entry ->
                val modeName = entry.arguments?.getString(Args.MODE) ?: ScanMode.SINGLE.name
                val initialMode = remember(modeName) {
                    ScanMode.entries.firstOrNull { it.name == modeName } ?: ScanMode.SINGLE
                }
                val targetDocumentId = entry.arguments
                    ?.getLong(Args.DOC_ID)
                    ?.takeIf { it > 0L }
                CameraScannerScreen(
                    initialMode = initialMode,
                    targetDocumentId = targetDocumentId,
                    barcodeEngine = container.barcodeEngine,
                    storage = container.storage,
                    onSingleCaptured = { path, corners, target ->
                        handleSingleCaptured(path, corners, target)
                    },
                    onBatchCompleted = { items, target ->
                        handleBatchCaptured(items, target)
                    },
                    onIdCardCompleted = { path, target ->
                        handleIdCardCompleted(path, target)
                    },
                    onBarcodeDetected = { _ -> Unit },
                    onClose = {
                        pendingFolderId = null
                        navController.popBackStack()
                    },
                )
            }

            composable(
                route = Routes.CROP,
                arguments = listOf(
                    navArgument(Args.KEY) { type = NavType.StringType },
                ),
            ) { entry ->
                val key = entry.arguments?.getString(Args.KEY).orEmpty()
                val payload = remember(key) { PendingCaptureHolder.findCrop(key) }
                var submitting by remember(key) { mutableStateOf(false) }

                if (payload == null) {
                    LaunchedEffect(key) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.MAIN)
                        }
                    }
                } else {
                    CropAdjustScreen(
                        originalImagePath = payload.originalImagePath,
                        initialCorners = payload.initialCorners,
                        onConfirm = { corners ->
                            if (!submitting && busyMessage == null) {
                                submitting = true
                                scope.launch {
                                    busyMessage = "正在切边并增强…"
                                    try {
                                        val existing = payload.existingPage
                                        val documentId = saveCropAndPersist(
                                            container = container,
                                            payload = payload,
                                            corners = corners,
                                        )
                                        PendingCaptureHolder.removeCrop(key)
                                        pendingFolderId = null
                                        if (existing != null) {
                                            // 重新切边后重建编辑器条目，确保 ViewModel 重新读取最新页面。
                                            navController.navigate(
                                                Routes.pageEditor(documentId, existing.id),
                                            ) {
                                                popUpTo(Routes.PAGE_EDITOR) { inclusive = true }
                                                launchSingleTop = true
                                            }
                                        } else {
                                            openDocument(documentId)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (t: Throwable) {
                                        submitting = false
                                        showToast("处理失败：${t.message ?: "请重试"}")
                                    } finally {
                                        busyMessage = null
                                    }
                                }
                            }
                        },
                        onRetake = {
                            PendingCaptureHolder.removeCrop(key)
                            navController.popBackStack()
                        },
                    )
                }
            }

            composable(
                route = Routes.PDF_TOOLS,
                arguments = listOf(
                    navArgument(Args.MODE) { type = NavType.StringType },
                ),
            ) { entry ->
                val modeName = entry.arguments?.getString(Args.MODE).orEmpty()
                val mode = remember(modeName) {
                    PdfToolMode.entries.firstOrNull { it.name == modeName } ?: PdfToolMode.MERGE
                }
                PdfToolsScreen(
                    mode = mode,
                    onBack = { navController.popBackStack() },
                    onOpenDocument = { documentId -> openDocument(documentId) },
                    onCreateDocument = { draft ->
                        container.repository.createDocument(
                            title = draft.title,
                            folderId = draft.folderId,
                            tags = draft.tags,
                            isPinned = draft.isPinned,
                            pages = draft.pages,
                        ).id
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            composable(Routes.QR_SCANNER) {
                QrScannerScreen(
                    onBack = { navController.popBackStack() },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            composable(Routes.EXAM_ERASER) {
                ExamEraserScreen(
                    repository = container.repository,
                    onBack = { navController.popBackStack() },
                    onOpenDocument = { documentId -> openDocument(documentId) },
                )
            }

            composable(Routes.BOOK_SPLIT) {
                BookSplitScreen(
                    repository = container.repository,
                    onBack = { navController.popBackStack() },
                    onOpenDocument = { documentId -> openDocument(documentId) },
                )
            }

            composable(Routes.SMART_COUNTER) {
                SmartCounterScreen(
                    storage = container.storage,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.OFFICE_CONVERT,
                arguments = listOf(
                    navArgument(Args.MODE) { type = NavType.StringType },
                ),
            ) { entry ->
                val modeName = entry.arguments?.getString(Args.MODE).orEmpty()
                val mode = remember(modeName) {
                    OfficeConvertMode.entries.firstOrNull { it.name == modeName }
                        ?: OfficeConvertMode.TO_WORD
                }
                OfficeConvertScreen(
                    mode = mode,
                    repository = container.repository,
                    ocrEngine = container.ocrEngine,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.PDF_ADVANCED,
                arguments = listOf(
                    navArgument(Args.MODE) { type = NavType.StringType },
                ),
            ) { entry ->
                val modeName = entry.arguments?.getString(Args.MODE).orEmpty()
                val mode = remember(modeName) {
                    PdfAdvancedMode.entries.firstOrNull { it.name == modeName }
                        ?: PdfAdvancedMode.COMPRESS
                }
                PdfAdvancedToolsScreen(
                    mode = mode,
                    pdfAdvancedEngine = container.pdfAdvancedEngine,
                    storage = container.storage,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    settingsManager = container.settingsManager,
                    repository = container.repository,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.ID_PHOTO) {
                IdPhotoScreen(
                    repository = container.repository,
                    onBack = { navController.popBackStack() },
                    onOpenDocument = { documentId -> openDocument(documentId) },
                )
            }
        }

        val overlayMessage = busyMessage
        if (overlayMessage != null) {
            ProcessingOverlay(message = overlayMessage)
        }
    }

    // External share / shortcut intents are handled once per Intent instance.
    LaunchedEffect(incomingIntent) {
        val intent = incomingIntent ?: return@LaunchedEffect
        when (intent.action) {
            ACTION_SCAN_TO_PDF -> {
                launchCamera(mode = ScanMode.SINGLE)
                onIncomingIntentConsumed()
            }

            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val sharedUris = extractSharedUris(intent)
                val imageUris = sharedUris.filter { uri ->
                    val declaredType = intent.type
                    val resolvedType = runCatching {
                        context.contentResolver.getType(uri)
                    }.getOrNull()
                    declaredType?.startsWith("image/") == true ||
                        resolvedType?.startsWith("image/") == true
                }
                if (imageUris.isNotEmpty()) {
                    handleImport(
                        uris = imageUris,
                        folderId = null,
                        titlePrefix = "分享导入",
                    )
                } else {
                    showToast("未找到可导入的图片")
                }
                onIncomingIntentConsumed()
            }

            else -> onIncomingIntentConsumed()
        }
    }
}

// ---------------------------------------------------------------------------
// Capture / import persistence pipeline
// ---------------------------------------------------------------------------

private const val MAX_PAGE_SOURCE_SIDE = 4096

private suspend fun saveCropAndPersist(
    container: AppContainer,
    payload: PendingCrop,
    corners: CornerPoints,
): Long {
    val existing = payload.existingPage
    if (existing != null) {
        val original = withContext(Dispatchers.IO) {
            container.storage.loadBitmap(existing.originalImagePath, MAX_PAGE_SOURCE_SIDE)
        } ?: throw IOException("无法读取原始页面图片")
        val processed = try {
            withContext(Dispatchers.Default) {
                ImageEnhancer.processPage(
                    original = original,
                    corners = corners,
                    filter = existing.filterType,
                    brightness = existing.brightness,
                    contrast = existing.contrast,
                    rotationDeg = existing.rotationDeg,
                )
            }
        } finally {
            if (!original.isRecycled) original.recycle()
        }
        val savedPath = try {
            withContext(Dispatchers.IO) {
                container.storage.saveProcessedBitmap(processed)
            }
        } finally {
            if (!processed.isRecycled) processed.recycle()
        }
        val updated = existing.copy(
            processedImagePath = savedPath,
            corners = corners,
        )
        val ok = try {
            withContext(Dispatchers.IO) { container.repository.updatePage(updated) }
        } catch (t: Throwable) {
            container.storage.deleteFileQuietly(savedPath)
            throw t
        }
        if (!ok) {
            container.storage.deleteFileQuietly(savedPath)
            throw IOException("页面不存在或已被删除")
        }
        return existing.documentId
    }

    val page = buildEnhancedPage(
        container = container,
        originalPath = payload.originalImagePath,
        corners = corners,
        detectCorners = false,
    )
    return try {
        withContext(Dispatchers.IO) {
            val target = payload.targetDocumentId
            if (target != null) {
                container.repository.addPageToDocument(target, page)
                target
            } else {
                container.repository.createDocument(
                    title = payload.title ?: newDocumentTitle("扫描文档"),
                    folderId = payload.folderId,
                    pages = listOf(page),
                ).id
            }
        }
    } catch (t: Throwable) {
        container.storage.deleteFileQuietly(page.processedImagePath)
        throw t
    }
}

private suspend fun createDocumentFromCaptured(
    container: AppContainer,
    items: List<Pair<String, CornerPoints>>,
    targetDocumentId: Long?,
    folderId: Long?,
): Long {
    val pages = ArrayList<ScanPage>(items.size)
    try {
        for ((originalPath, corners) in items) {
            pages.add(
                buildEnhancedPage(
                    container = container,
                    originalPath = originalPath,
                    corners = corners,
                    detectCorners = false,
                ),
            )
        }
        return withContext(Dispatchers.IO) {
            if (targetDocumentId != null) {
                container.repository.addPages(targetDocumentId, pages)
                targetDocumentId
            } else {
                container.repository.createDocument(
                    title = newDocumentTitle("批量扫描"),
                    folderId = folderId,
                    pages = pages,
                ).id
            }
        }
    } catch (t: Throwable) {
        pages.forEach { page ->
            container.storage.deleteFileQuietly(page.processedImagePath)
        }
        throw t
    }
}

private suspend fun createDocumentFromIdCard(
    container: AppContainer,
    composedPath: String,
    targetDocumentId: Long?,
    folderId: Long?,
): Long {
    val page = ScanPage(
        documentId = 0L,
        pageIndex = 0,
        originalImagePath = composedPath,
        processedImagePath = composedPath,
        filterType = FilterType.ORIGINAL,
        corners = CornerPoints.FULL,
    )
    return withContext(Dispatchers.IO) {
        if (targetDocumentId != null) {
            container.repository.addPageToDocument(targetDocumentId, page)
            targetDocumentId
        } else {
            container.repository.createDocument(
                title = newDocumentTitle("证件扫描"),
                folderId = folderId,
                pages = listOf(page),
            ).id
        }
    }
}

private suspend fun createDocumentFromUris(
    container: AppContainer,
    uris: List<Uri>,
    targetDocumentId: Long?,
    folderId: Long?,
    title: String,
): Long {
    val pages = ArrayList<ScanPage>(uris.size)
    try {
        for (uri in uris) {
            val originalPath = withContext(Dispatchers.IO) {
                container.storage.copyUriToOriginalFile(uri)
            }
            pages.add(
                buildEnhancedPage(
                    container = container,
                    originalPath = originalPath,
                    corners = CornerPoints.FULL,
                    detectCorners = true,
                ),
            )
        }
        if (pages.isEmpty()) throw IOException("没有可导入的图片")
        return withContext(Dispatchers.IO) {
            if (targetDocumentId != null) {
                container.repository.addPages(targetDocumentId, pages)
                targetDocumentId
            } else {
                container.repository.createDocument(
                    title = title,
                    folderId = folderId,
                    pages = pages,
                ).id
            }
        }
    } catch (t: Throwable) {
        pages.forEach { page ->
            container.storage.deleteFileQuietly(page.processedImagePath)
        }
        throw t
    }
}

/**
 * 解码原图 -> 切边/滤镜增强 -> 写入独立成品文件。自动检测仅用于相册 / 分享导入；
 * 相机画面已给出用户确认过的角点。
 */
private suspend fun buildEnhancedPage(
    container: AppContainer,
    originalPath: String,
    corners: CornerPoints,
    detectCorners: Boolean,
): ScanPage {
    val original: Bitmap = withContext(Dispatchers.IO) {
        container.storage.loadBitmap(originalPath, MAX_PAGE_SOURCE_SIDE)
    } ?: throw IOException("无法读取图片：${originalPath.substringAfterLast('/')}")

    val (usedCorners, processed) = try {
        withContext(Dispatchers.Default) {
            val resolvedCorners = if (detectCorners) {
                runCatching { DocumentDetector.detectDocumentCorners(original) }
                    .getOrNull()
                    ?: CornerPoints.FULL
            } else {
                corners
            }
            resolvedCorners to ImageEnhancer.processPage(
                original = original,
                corners = resolvedCorners,
                filter = FilterType.MAGIC_COLOR,
            )
        }
    } finally {
        if (!original.isRecycled) original.recycle()
    }

    val processedPath = try {
        withContext(Dispatchers.IO) {
            container.storage.saveProcessedBitmap(processed)
        }
    } finally {
        if (!processed.isRecycled) processed.recycle()
    }
    return ScanPage(
        documentId = 0L,
        pageIndex = 0,
        originalImagePath = originalPath,
        processedImagePath = processedPath,
        filterType = FilterType.MAGIC_COLOR,
        corners = usedCorners,
    )
}

// ---------------------------------------------------------------------------
// Small UI / intent helpers
// ---------------------------------------------------------------------------

@Composable
private fun ProcessingOverlay(message: String) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.38f))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun extractSharedUris(intent: Intent): List<Uri> {
    val result = ArrayList<Uri>()
    when (intent.action) {
        Intent.ACTION_SEND -> {
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(result::add)
        }

        Intent.ACTION_SEND_MULTIPLE -> {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(result::addAll)
        }
    }
    if (result.isEmpty()) {
        val clipData = intent.clipData
        if (clipData != null) {
            for (index in 0 until clipData.itemCount) {
                clipData.getItemAt(index).uri?.let(result::add)
            }
        }
    }
    return result.distinct()
}

private fun newDocumentTitle(prefix: String): String {
    val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.getDefault()).format(Date())
    return "${prefix}_$stamp"
}

private const val ACTION_SCAN_TO_PDF = "com.omniscan.app.action.SCAN_TO_PDF"

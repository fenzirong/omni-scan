package com.omniscan.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.PdfPageSize
import com.omniscan.app.data.prefs.AppSettings
import com.omniscan.app.data.prefs.AppSettingsManager
import com.omniscan.app.data.prefs.StorageStats
import com.omniscan.app.data.prefs.ThemeMode
import com.omniscan.app.data.repository.ScanRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val OPEN_SOURCE_PROJECTS = listOf(
    "OpenCV",
    "ML Kit",
    "PDFBox-Android",
    "CameraX",
    "Jetpack Compose",
)

private const val QUALITY_MIN = 40
private const val QUALITY_MAX = 100

/**
 * OmniScan 设置中心：外观主题、扫描导出默认值、PIN 应用锁、本地存储备份与关于信息。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsManager: AppSettingsManager,
    repository: ScanRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val snackbarHostState = remember { SnackbarHostState() }
    val settings by settingsManager.settings.collectAsStateWithLifecycle()

    var stats by remember { mutableStateOf<StorageStats?>(null) }
    var statsLoading by remember { mutableStateOf(true) }
    var refreshToken by remember { mutableIntStateOf(0) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var showPinDialog by remember { mutableStateOf(false) }
    var enableLockAfterSetup by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }

    // 清理/备份期间拦截系统返回，避免 IO 中途离开页面。
    BackHandler(enabled = busyMessage != null) { }

    LaunchedEffect(refreshToken) {
        statsLoading = true
        stats = withContext(Dispatchers.IO) {
            runCatching { settingsManager.calculateStorageStats(context) }
                .getOrDefault(StorageStats())
        }
        statsLoading = false
    }

    val clearExportsAndCache: () -> Unit = {
        if (busyMessage == null) {
            scope.launch {
                busyMessage = "正在清理导出与缓存…"
                var message: String? = null
                try {
                    val freed = withContext(Dispatchers.IO) {
                        settingsManager.clearExportAndCache(context)
                    }
                    message = if (freed > 0L) {
                        "已清理并释放 ${formatBytes(freed)}"
                    } else {
                        "没有可清理的导出或缓存文件"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    message = t.message?.trim()?.takeIf { it.isNotEmpty() } ?: "清理失败，请重试"
                } finally {
                    busyMessage = null
                    refreshToken++
                }
                message?.let { snackbarHostState.showSnackbar(it) }
            }
        }
    }

    val backupAndShare: () -> Unit = {
        if (busyMessage == null) {
            scope.launch {
                busyMessage = "正在打包备份…"
                var message: String? = null
                try {
                    val hasDocuments = withContext(Dispatchers.IO) {
                        repository.getDocuments().isNotEmpty()
                    }
                    if (!hasDocuments) {
                        message = "暂无可备份的扫描文档"
                    } else {
                        val zipFile = withContext(Dispatchers.IO) {
                            val backupDir = File(context.cacheDir, "backups")
                            if (!backupDir.exists() && !backupDir.mkdirs() && !backupDir.isDirectory) {
                                throw IOException("无法创建备份缓存目录")
                            }
                            val output = File(
                                backupDir,
                                "OmniScan_Backup_${backupTimestamp()}.zip",
                            )
                            settingsManager.exportAllDocumentsZip(context, repository, output)
                        }
                        message = shareBackup(context, zipFile, repository)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    message = t.message?.trim()?.takeIf { it.isNotEmpty() }
                        ?: "生成 ZIP 备份失败，请重试"
                } finally {
                    busyMessage = null
                    refreshToken++
                }
                message?.let { snackbarHostState.showSnackbar(it) }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = colors.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "设置中心",
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            enabled = busyMessage == null,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowBack,
                                contentDescription = "返回",
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = colors.background,
                        scrolledContainerColor = colors.surfaceContainer,
                        titleContentColor = colors.onBackground,
                        navigationIconContentColor = colors.onBackground,
                    ),
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 12.dp,
                    end = 16.dp,
                    bottom = 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item {
                    AppearanceSection(
                        themeMode = settings.themeMode,
                        onThemeSelected = settingsManager::setThemeMode,
                    )
                }
                item {
                    ScanExportSection(
                        settings = settings,
                        onFilterSelected = settingsManager::setDefaultFilter,
                        onPageSizeSelected = settingsManager::setDefaultPdfPageSize,
                        onJpegQualityChange = settingsManager::setDefaultJpegQuality,
                    )
                }
                item {
                    PrivacySection(
                        settings = settings,
                        onLockToggle = { enabled ->
                            if (enabled) {
                                if (settings.hasPinSet) {
                                    settingsManager.setAppLockEnabled(true)
                                } else {
                                    enableLockAfterSetup = true
                                    showPinDialog = true
                                }
                            } else {
                                settingsManager.setAppLockEnabled(false)
                            }
                        },
                        onPinClick = {
                            enableLockAfterSetup = !settings.hasPinSet
                            showPinDialog = true
                        },
                    )
                }
                item {
                    StorageSection(
                        stats = stats,
                        loading = statsLoading,
                        busy = busyMessage != null,
                        onRefresh = { if (busyMessage == null) refreshToken++ },
                        onBackupClick = backupAndShare,
                        onClearClick = { showClearDialog = true },
                    )
                }
                item { AboutSection() }
            }
        }

        busyMessage?.let { message ->
            BusyOverlay(message = message)
        }

        if (showPinDialog) {
            PinSetupDialog(
                isModifying = settings.hasPinSet,
                confirmLabel = if (enableLockAfterSetup) "开启应用锁" else "保存新 PIN",
                onDismiss = { showPinDialog = false },
                onConfirmed = { pin ->
                    val wasModifying = settings.hasPinSet
                    settingsManager.setPin(pin)
                    if (enableLockAfterSetup) {
                        settingsManager.setAppLockEnabled(true)
                    }
                    showPinDialog = false
                    val message = when {
                        enableLockAfterSetup -> "PIN 已设置，应用锁已开启"
                        wasModifying -> "PIN 密码已更新"
                        else -> "PIN 密码已保存"
                    }
                    scope.launch { snackbarHostState.showSnackbar(message) }
                },
            )
        }

        if (showClearDialog) {
            AlertDialog(
                onDismissRequest = {
                    if (busyMessage == null) showClearDialog = false
                },
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = colors.error,
                    )
                },
                title = {
                    Text(
                        text = "清理导出与缓存？",
                        fontWeight = FontWeight.Bold,
                    )
                },
                text = {
                    Text(
                        text = "将删除全部已导出的 PDF / 图片与临时缓存。扫描原图、处理后页面、文档记录和 PIN 设置都不会被删除，此操作无法撤销。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        lineHeight = 21.sp,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showClearDialog = false
                            clearExportsAndCache()
                        },
                    ) {
                        Text(
                            text = "清理并释放空间",
                            color = colors.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showClearDialog = false }) {
                        Text("取消")
                    }
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 分组与设置项
// ---------------------------------------------------------------------------

@Composable
private fun AppearanceSection(
    themeMode: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
) {
    SettingsSection(
        title = "外观与主题",
        subtitle = "选择界面明暗风格，立即生效",
        icon = Icons.Rounded.AutoAwesome,
    ) {
        Text(
            text = "主题模式",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.SYSTEM).forEach { mode ->
                ChoicePill(
                    label = mode.displayName,
                    selected = themeMode == mode,
                    onClick = { onThemeSelected(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanExportSection(
    settings: AppSettings,
    onFilterSelected: (FilterType) -> Unit,
    onPageSizeSelected: (PdfPageSize) -> Unit,
    onJpegQualityChange: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var qualityValue by remember(settings.defaultJpegQuality) {
        mutableFloatStateOf(
            settings.defaultJpegQuality.coerceIn(QUALITY_MIN, QUALITY_MAX).toFloat(),
        )
    }
    val fieldLabelStyle = MaterialTheme.typography.bodyLarge
    val hintStyle = MaterialTheme.typography.bodySmall

    SettingsSection(
        title = "扫描与导出默认偏好",
        subtitle = "新扫描与新导出将按这里的默认值开始",
        icon = Icons.Rounded.Tune,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "默认滤镜",
                    modifier = Modifier.weight(1f),
                    style = fieldLabelStyle,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    text = settings.defaultFilter.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterType.entries.forEach { filter ->
                    ChoicePill(
                        label = filter.displayName,
                        selected = settings.defaultFilter == filter,
                        onClick = { onFilterSelected(filter) },
                    )
                }
            }
            Text(
                text = "新建扫描页面时自动套用，仍可在页面编辑器中随时调整。",
                style = hintStyle,
                color = colors.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }

        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "默认 PDF 纸张",
                    modifier = Modifier.weight(1f),
                    style = fieldLabelStyle,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    text = settings.defaultPdfPageSize.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PdfPageSize.entries.forEach { pageSize ->
                    ChoicePill(
                        label = pageSize.displayName,
                        selected = settings.defaultPdfPageSize == pageSize,
                        onClick = { onPageSizeSelected(pageSize) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                text = "用于 PDF 导出；“自适应图片”会按每页图片尺寸生成页面。",
                style = hintStyle,
                color = colors.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }

        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "默认图片压缩质量",
                    modifier = Modifier.weight(1f),
                    style = fieldLabelStyle,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Text(
                    text = "${qualityValue.roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.primary,
                )
            }
            Slider(
                value = qualityValue,
                onValueChange = { qualityValue = it },
                onValueChangeFinished = {
                    onJpegQualityChange(qualityValue.roundToInt().coerceIn(QUALITY_MIN, QUALITY_MAX))
                },
                valueRange = QUALITY_MIN.toFloat()..QUALITY_MAX.toFloat(),
                steps = 11,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "文件更小",
                    style = hintStyle,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "画质更高",
                    style = hintStyle,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PrivacySection(
    settings: AppSettings,
    onLockToggle: (Boolean) -> Unit,
    onPinClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SettingsSection(
        title = "隐私与安全",
        subtitle = "用 4 位 PIN 为应用启动加一道本地防线",
        icon = Icons.Rounded.Lock,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "应用启动密码锁",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        settings.appLockEnabled -> "已开启，启动 OmniScan 时需要输入 PIN"
                        settings.hasPinSet -> "已设置 PIN，当前未开启启动验证"
                        else -> "尚未设置 PIN，开启前需先创建 4 位密码"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = settings.appLockEnabled,
                onCheckedChange = onLockToggle,
            )
        }

        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (settings.hasPinSet) "修改 PIN 密码" else "设置 PIN 密码",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (settings.hasPinSet) {
                        "4 位数字，输入两次确认"
                    } else {
                        "创建一个 4 位数字 PIN 以启用应用锁"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            FilledTonalButton(
                onClick = onPinClick,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(if (settings.hasPinSet) "修改" else "设置")
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "PIN 仅以 SHA-256 哈希保存在本机，不会上传，也不会明文保存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun StorageSection(
    stats: StorageStats?,
    loading: Boolean,
    busy: Boolean,
    onRefresh: () -> Unit,
    onBackupClick: () -> Unit,
    onClearClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SettingsSection(
        title = "存储与备份",
        subtitle = "查看本地占用、释放空间，并导出完整 ZIP 备份",
        icon = Icons.Rounded.PhotoLibrary,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "本地存储占用",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (loading) {
                        "正在统计…"
                    } else {
                        "合计 ${formatBytes(stats?.totalBytes ?: 0L)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                )
            }
            IconButton(
                onClick = onRefresh,
                enabled = !loading && !busy,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新存储统计",
                    tint = if (loading || busy) {
                        colors.onSurfaceVariant.copy(alpha = 0.38f)
                    } else {
                        colors.onSurfaceVariant
                    },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StorageStatTile(
                label = "扫描图片",
                bytes = stats?.scanImageBytes,
                loading = loading,
                modifier = Modifier.weight(1f),
            )
            StorageStatTile(
                label = "导出文件",
                bytes = stats?.exportBytes,
                loading = loading,
                modifier = Modifier.weight(1f),
            )
            StorageStatTile(
                label = "临时缓存",
                bytes = stats?.cacheBytes,
                loading = loading,
                modifier = Modifier.weight(1f),
            )
        }

        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))

        Button(
            onClick = onBackupClick,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Share,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("打包全部文档并分享 ZIP")
        }

        OutlinedButton(
            onClick = onClearClick,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
            border = BorderStroke(1.dp, colors.error.copy(alpha = 0.5f)),
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("清理导出与临时缓存")
        }

        Text(
            text = "清理不会删除扫描原图、处理后页面或文档记录。ZIP 备份按文档名分目录，包含每页图片与 manifest.json 元数据。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            lineHeight = 18.sp,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutSection() {
    val colors = MaterialTheme.colorScheme
    SettingsSection(
        title = "关于 OmniScan",
        subtitle = "本地优先的文档扫描与整理工具",
        icon = Icons.Rounded.Badge,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(58.dp),
                shape = RoundedCornerShape(18.dp),
                color = colors.primaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.DocumentScanner,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "OmniScan",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = colors.primaryContainer.copy(alpha = 0.78f),
                    ) {
                        Text(
                            text = "v2.0.0",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.onPrimaryContainer,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "扫描 · 增强 · OCR · PDF",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = "纯离线 · 无广告 · 无追踪",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "扫描、识别、编辑与导出全部在本机完成。无需账号，不上传文档，不展示广告，也不收集使用行为。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "开源致谢",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OPEN_SOURCE_PROJECTS.forEach { project ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = colors.surfaceContainerHigh,
                        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
                    ) {
                        Text(
                            text = project,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = "感谢以上开源项目让 OmniScan 成为可能。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 可复用设置组件与弹窗
// ---------------------------------------------------------------------------

@Composable
private fun SettingsSection(
    title: String,
    subtitle: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(36.dp),
                shape = RoundedCornerShape(12.dp),
                color = colors.primaryContainer.copy(alpha = 0.76f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    lineHeight = 17.sp,
                )
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun ChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.semantics {
            this.selected = selected
            role = Role.RadioButton
        },
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primary else colors.surfaceContainerHigh,
        contentColor = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.65f),
        ),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun StorageStatTile(
    label: String,
    bytes: Long?,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh.copy(alpha = 0.82f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (bytes == null && loading) "…" else formatBytes(bytes ?: 0L),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun PinSetupDialog(
    isModifying: Boolean,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirmed: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun sanitize(raw: String): String =
        raw.filter { it in '0'..'9' }.take(AppSettingsManager.PIN_LENGTH)

    fun submit() {
        val validation = when {
            !AppSettingsManager.isValidPin(pin) -> "请输入 4 位数字 PIN"
            confirmation != pin -> "两次输入的 PIN 不一致，请重新确认"
            else -> null
        }
        error = validation
        if (validation == null) {
            onConfirmed(pin)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Surface(
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                color = colors.primaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
        title = {
            Text(
                text = if (isModifying) "修改 PIN 密码" else "设置 PIN 密码",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "请输入 4 位数字密码，并再次输入以确认。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = {
                        pin = sanitize(it)
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("新 PIN 密码") },
                    singleLine = true,
                    isError = error != null,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ),
                )
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = {
                        confirmation = sanitize(it)
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("再次输入 PIN 密码") },
                    singleLine = true,
                    isError = error != null,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { submit() },
                    ),
                )
                Text(
                    text = error ?: " ",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 20.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
        },
        confirmButton = {
            Button(onClick = { submit() }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun BusyOverlay(message: String) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 3.dp,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "请稍候，处理完成后即可继续使用",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 文件私有工具函数
// ---------------------------------------------------------------------------

private fun shareBackup(
    context: Context,
    zipFile: File,
    repository: ScanRepository,
): String {
    return try {
        val uri = repository.storage.getShareUri(zipFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "OmniScan 扫描文档备份")
            clipData = ClipData.newUri(context.contentResolver, "OmniScan ZIP 备份", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, "分享 OmniScan ZIP 备份"))
        "ZIP 备份已生成并准备分享"
    } catch (e: ActivityNotFoundException) {
        "备份已生成，但未找到可分享 ZIP 的应用"
    } catch (e: Exception) {
        val detail = e.message?.takeIf { it.isNotBlank() }
        if (detail == null) "备份已生成，但分享失败" else "备份已生成，但分享失败：$detail"
    }
}

private fun backupTimestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun formatBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val kb = safe / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

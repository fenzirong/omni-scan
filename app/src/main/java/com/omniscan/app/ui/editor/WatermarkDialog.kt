package com.omniscan.app.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omniscan.app.data.model.WatermarkConfig
import com.omniscan.app.engine.cv.PageComposer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 防盗用水印的快捷文案。 */
val WATERMARK_PRESETS: List<String> = listOf(
    "仅供办理业务使用",
    "仅限银行开户使用，他用无效",
    "内部机密 严禁外传",
)

/**
 * 防盗用水印配置弹窗。
 *
 * 提供快捷文案芯片、自定义文字输入、透明度 / 字号 / 角度滑块与平铺开关，
 * 并用与正式渲染完全相同的 [PageComposer.applyWatermark] 在一张模拟页面小图上实时预览。
 *
 * @param initialConfig 打开弹窗时的初始配置（通常是上次应用的水印或默认配置）。
 * @param hasAppliedWatermark 当前页是否已经应用过水印（决定是否展示“移除现有水印”与按钮文案）。
 * @param onApply 点击“应用到页面 / 更新水印”时回调完整配置。
 * @param onRemove 点击“移除现有水印”时回调。
 */
@Composable
fun WatermarkDialog(
    initialConfig: WatermarkConfig,
    hasAppliedWatermark: Boolean,
    onDismiss: () -> Unit,
    onApply: (WatermarkConfig) -> Unit,
    onRemove: () -> Unit,
) {
    var text by remember(initialConfig) { mutableStateOf(initialConfig.text) }
    var alpha by remember(initialConfig) { mutableFloatStateOf(initialConfig.alpha.coerceIn(0.05f, 0.8f)) }
    var textSizeSp by remember(initialConfig) { mutableFloatStateOf(initialConfig.textSizeSp.coerceIn(10f, 48f)) }
    var angleDeg by remember(initialConfig) { mutableFloatStateOf(initialConfig.angleDeg.coerceIn(-90f, 90f)) }
    var tile by remember(initialConfig) { mutableStateOf(initialConfig.tile) }
    val colorArgb = initialConfig.colorArgb

    // 模拟页面只生成一次，用作实时预览的底图。
    val mockPage = remember { buildMockDocumentBitmap() }

    val previewConfig = WatermarkConfig(
        enabled = true,
        text = text,
        alpha = alpha,
        textSizeSp = textSizeSp,
        angleDeg = angleDeg,
        tile = tile,
        colorArgb = colorArgb,
    )
    // 文字 / 参数变化时防抖重算预览；produceState 在 key 变化时会取消上一次计算。
    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = previewConfig,
        key2 = mockPage,
    ) {
        value = withContext(Dispatchers.Default) {
            delay(60)
            runCatching { PageComposer.applyWatermark(mockPage, previewConfig) }.getOrNull()
        }
    }

    val canApply = text.isNotBlank()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .padding(vertical = 12.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ---- 标题栏 ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BrandingWatermark,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "防盗用水印",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "添加专属水印，防止证件被挪作他用",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭水印弹窗")
                    }
                }

                // ---- 可滚动内容区 ----
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                ) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "快捷文案",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    PresetChips(
                        selectedText = text,
                        onSelect = { preset -> text = preset },
                    )

                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.take(40) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("水印文字") },
                        placeholder = { Text("输入自定义水印内容") },
                        supportingText = {
                            Text(
                                text = if (canApply) "共 ${text.length} 字" else "请输入水印文字",
                                color = if (canApply) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            )
                        },
                    )

                    Spacer(Modifier.height(4.dp))

                    // ---- 实时小窗预览 ----
                    Text(
                        text = "实时预览",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFE9EFEC),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val preview = previewBitmap
                            if (preview != null && !preview.isRecycled) {
                                Image(
                                    bitmap = remember(preview) { preview.asImageBitmap() },
                                    contentDescription = "水印效果实时预览",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(6.dp)),
                                )
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // ---- 参数滑块 ----
                    WatermarkSliderRow(
                        label = "透明度",
                        valueText = "${(alpha * 100f).roundToInt()}%",
                        value = alpha,
                        range = 0.05f..0.8f,
                        onValueChange = { alpha = it },
                    )
                    WatermarkSliderRow(
                        label = "字号",
                        valueText = "${textSizeSp.roundToInt()} sp",
                        value = textSizeSp,
                        range = 10f..48f,
                        onValueChange = { textSizeSp = it },
                    )
                    WatermarkSliderRow(
                        label = "角度",
                        valueText = "${angleDeg.roundToInt()}°",
                        value = angleDeg,
                        range = -90f..90f,
                        onValueChange = { angleDeg = it },
                    )

                    // ---- 平铺开关 ----
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "平铺铺满整页",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (tile) "水印将按行交错平铺，覆盖整个页面" else "仅在页面中央显示一条水印",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = tile,
                            onCheckedChange = { tile = it },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // ---- 底部操作栏 ----
                HorizontalDivider(
                    modifier = Modifier.padding(top = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasAppliedWatermark) {
                        TextButton(onClick = onRemove) {
                            Text(
                                text = "移除现有水印",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text("取消")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onApply(
                                WatermarkConfig(
                                    enabled = true,
                                    text = text.trim(),
                                    alpha = alpha,
                                    textSizeSp = textSizeSp,
                                    angleDeg = angleDeg,
                                    tile = tile,
                                    colorArgb = colorArgb,
                                ),
                            )
                        },
                        enabled = canApply,
                    ) {
                        Text(if (hasAppliedWatermark) "更新水印" else "应用到页面")
                    }
                }
            }
        }
    }
}

/** 快捷文案芯片组：自动换行，点击即填入文字。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetChips(
    selectedText: String,
    onSelect: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WATERMARK_PRESETS.forEach { preset ->
            val selected = selectedText.trim() == preset
            Surface(
                onClick = { onSelect(preset) },
                shape = RoundedCornerShape(50),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                ),
            ) {
                Text(
                    text = preset,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 一行「标签 + 当前值 + 滑块」。 */
@Composable
private fun WatermarkSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 生成一张 480 x 640 的模拟单据位图（标题 + 多行灰色“文字” + 红色印章圈），
 * 仅用于水印实时小窗预览。水印字号按位图宽度等比缩放，因此预览与真实页面的
 * 相对大小关系一致。
 */
private fun buildMockDocumentBitmap(width: Int = 480, height: Int = 640): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(android.graphics.Color.WHITE)

    val unit = width / 360f // 以 360 单位宽度的“页面”为基准换算尺寸
    val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF37474F.toInt()
        textSize = 19f * unit
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB0BEC5.toInt()
        strokeWidth = 4.5f * unit
        strokeCap = android.graphics.Paint.Cap.ROUND
    }
    val softLinePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCFD8DC.toInt()
        strokeWidth = 4f * unit
        strokeCap = android.graphics.Paint.Cap.ROUND
    }
    val rulePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE0E0E0.toInt()
        strokeWidth = 1.5f * unit
    }
    val sealPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x40D32F2F
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 4f * unit
    }

    val left = 28f * unit
    val right = width - left
    canvas.drawText("业务受理确认单", left, 50f * unit, titlePaint)
    canvas.drawLine(left, 64f * unit, right, 64f * unit, rulePaint)

    var y = 96f * unit
    var row = 0
    while (y < height - 28f * unit) {
        val ratio = when (row % 5) {
            0 -> 0.92f
            1 -> 0.74f
            2 -> 0.86f
            3 -> 0.56f
            else -> 0.80f
        }
        canvas.drawLine(
            left,
            y,
            left + (right - left) * ratio,
            y,
            if (row % 3 == 0) softLinePaint else linePaint,
        )
        y += 24f * unit
        row++
    }

    // 右下角的“印章”装饰圈
    canvas.drawCircle(width - 86f * unit, height - 96f * unit, 42f * unit, sealPaint)
    return bitmap
}

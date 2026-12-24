package com.omniscan.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backspace
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private const val PIN_LENGTH = 4
private const val PIN_KEY_SIZE = 72

/**
 * 全屏 PIN 解锁覆盖层。
 *
 * 输入满 4 位后调用 [onVerifyPin]：验证成功时回调 [onUnlocked]；失败则清空输入、
 * 触发一次长按震动、播放横向抖动动画，并显示红色错误提示。
 * 该界面不保存 PIN，也不会绕过系统返回键离开当前保护层。
 */
@Composable
fun AppLockOverlay(
    onVerifyPin: (String) -> Boolean,
    onUnlocked: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var pin by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val shake = remember { Animatable(0f) }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val hasError = errorMessage != null

    val backgroundBrush = remember(colors.background, colors.primaryContainer) {
        Brush.verticalGradient(
            listOf(
                colors.background,
                colors.primaryContainer.copy(alpha = 0.42f),
                colors.background,
            ),
        )
    }

    // 锁定期间拦截系统返回，避免通过返回键跳过 PIN 验证。
    BackHandler(enabled = true) { }

    fun submitDigit(digit: Char) {
        if (pin.length >= PIN_LENGTH) return
        errorMessage = null
        val candidate = pin + digit
        pin = candidate
        if (candidate.length != PIN_LENGTH) return

        if (onVerifyPin(candidate)) {
            onUnlocked()
            return
        }

        pin = ""
        errorMessage = "PIN 码错误，请重新输入"
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            shake.snapTo(0f)
            shake.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 420
                    -22f at 45
                    22f at 95
                    -16f at 150
                    16f at 205
                    -8f at 265
                    8f at 325
                    0f at 380
                },
            )
        }
    }

    fun deleteDigit() {
        if (pin.isNotEmpty()) {
            pin = pin.dropLast(1)
        }
        errorMessage = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush),
    ) {
        // 背景装饰光晕：保持界面有层次，同时不干扰中心输入区域。
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 84.dp, y = (-72).dp)
                .size(260.dp)
                .clip(CircleShape)
                .background(colors.primary.copy(alpha = 0.08f)),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-76).dp, y = 76.dp)
                .size(230.dp)
                .clip(CircleShape)
                .background(colors.secondary.copy(alpha = 0.07f)),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 顶部安全盾牌
                Box(
                    modifier = Modifier
                        .size(108.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(
                                width = 1.dp,
                                color = colors.primary.copy(alpha = 0.22f),
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = "安全保护",
                            tint = colors.primary,
                            modifier = Modifier.size(42.dp),
                        )
                    }
                }

                Spacer(Modifier.height(22.dp))
                Text(
                    text = "OmniScan 隐私保护",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "输入 4 位 PIN 密码，解锁您的扫描文档",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                )

                Spacer(Modifier.height(30.dp))

                // 4 位圆点指示器；错误时全部变为错误色并跟随后续输入恢复。
                Row(
                    modifier = Modifier.graphicsLayer { translationX = shake.value },
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(PIN_LENGTH) { index ->
                        val filled = index < pin.length
                        val dotColor by animateColorAsState(
                            targetValue = when {
                                hasError -> colors.error
                                filled -> colors.primary
                                else -> colors.outlineVariant
                            },
                            animationSpec = tween(durationMillis = 140),
                            label = "pinDotColor",
                        )
                        Box(
                            modifier = Modifier
                                .size(17.dp)
                                .clip(CircleShape)
                                .background(if (filled) dotColor else Color.Transparent)
                                .border(width = 1.5.dp, color = dotColor, shape = CircleShape),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    text = errorMessage ?: " ",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 24.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (hasError) FontWeight.Medium else FontWeight.Normal,
                    color = colors.error,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(16.dp))

                // 现代数字键盘：1-9、0 与退格。
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    for (rowDigits in listOf("123", "456", "789")) {
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            rowDigits.forEach { digit ->
                                PinKey(
                                    digit = digit,
                                    onClick = { submitDigit(digit) },
                                )
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.size(PIN_KEY_SIZE.dp))
                        PinKey(
                            digit = '0',
                            onClick = { submitDigit('0') },
                        )
                        Surface(
                            onClick = ::deleteDigit,
                            enabled = pin.isNotEmpty(),
                            modifier = Modifier.size(PIN_KEY_SIZE.dp),
                            shape = CircleShape,
                            color = Color.Transparent,
                            contentColor = colors.onSurfaceVariant,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Backspace,
                                    contentDescription = "删除一位",
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
                Text(
                    text = "PIN 仅保存在本机，不会上传",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun PinKey(
    digit: Char,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.size(PIN_KEY_SIZE.dp),
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = digit.toString(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
                fontSize = 26.sp,
                color = colors.onSurface,
            )
        }
    }
}

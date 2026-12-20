package com.omniscan.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Primary brand color used for hero actions and emphasis. */
val ScanPrimary = Color(0xFF006B5E)

/** Brighter brand teal used as the secondary accent. */
val ScanTeal = Color(0xFF00897B)

private val LightColorScheme = lightColorScheme(
    primary = ScanPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9CF2E1),
    onPrimaryContainer = Color(0xFF00201C),
    inversePrimary = Color(0xFF7FD8C6),
    secondary = ScanTeal,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFFA6F2E6),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Color(0xFF3F6375),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC4E7FC),
    onTertiaryContainer = Color(0xFF001E2C),
    background = Color(0xFFF6FBF9),
    onBackground = Color(0xFF171D1B),
    surface = Color(0xFFF6FBF9),
    onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFDCE5E1),
    onSurfaceVariant = Color(0xFF3F4946),
    surfaceTint = ScanPrimary,
    inverseSurface = Color(0xFF2B3230),
    inverseOnSurface = Color(0xFFECF2EF),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF6F7976),
    outlineVariant = Color(0xFFBFC9C5),
    scrim = Color.Black,
    surfaceBright = Color(0xFFF6FBF9),
    surfaceContainer = Color(0xFFEAEFED),
    surfaceContainerHigh = Color(0xFFE4EAE7),
    surfaceContainerHighest = Color(0xFFDFE4E2),
    surfaceContainerLow = Color(0xFFF0F5F3),
    surfaceContainerLowest = Color.White,
    surfaceDim = Color(0xFFD6DBD9),
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF7FD8C6),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005045),
    onPrimaryContainer = Color(0xFF9CF2E1),
    inversePrimary = ScanPrimary,
    secondary = Color(0xFF4CDBC9),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF005048),
    onSecondaryContainer = Color(0xFF70F7E1),
    tertiary = Color(0xFFA7CBDD),
    onTertiary = Color(0xFF0B3545),
    tertiaryContainer = Color(0xFF294C5C),
    onTertiaryContainer = Color(0xFFC3E8FA),
    background = Color(0xFF0E1513),
    onBackground = Color(0xFFDDE4E1),
    surface = Color(0xFF0E1513),
    onSurface = Color(0xFFDDE4E1),
    surfaceVariant = Color(0xFF3F4946),
    onSurfaceVariant = Color(0xFFBFC9C5),
    surfaceTint = Color(0xFF7FD8C6),
    inverseSurface = Color(0xFFDDE4E1),
    inverseOnSurface = Color(0xFF2B3230),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF899390),
    outlineVariant = Color(0xFF3F4946),
    scrim = Color.Black,
    surfaceBright = Color(0xFF343B39),
    surfaceContainer = Color(0xFF1B2120),
    surfaceContainerHigh = Color(0xFF252B2A),
    surfaceContainerHighest = Color(0xFF303635),
    surfaceContainerLow = Color(0xFF171D1B),
    surfaceContainerLowest = Color(0xFF090F0E),
    surfaceDim = Color(0xFF0E1513),
)

private val OmniScanTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
)

private val OmniScanShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Material 3 theme for OmniScan.
 *
 * Follows the system light/dark setting by default. Brand colors are fixed
 * (no wallpaper-based dynamic color) so the scan-teal identity stays consistent
 * on every device. Pass [darkTheme] explicitly in previews and tests.
 */
@Composable
fun OmniScanTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = OmniScanTypography,
        shapes = OmniScanShapes,
        content = content,
    )
}


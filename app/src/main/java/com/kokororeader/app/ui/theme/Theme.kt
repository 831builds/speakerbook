package com.kokororeader.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF5A623),
    onPrimary = Color(0xFF1A1200),
    primaryContainer = Color(0xFF3E2A06),
    onPrimaryContainer = Color(0xFFFFDF9E),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0F172A),
    secondaryContainer = Color(0xFF232B3A),
    onSecondaryContainer = Color(0xFFE2E8F0),
    background = Color(0xFF0F131A),
    onBackground = Color(0xFFF2EDE4),
    surface = Color(0xFF171C26),
    onSurface = Color(0xFFF2EDE4),
    surfaceVariant = Color(0xFF202736),
    onSurfaceVariant = Color(0xFFA8B3C5),
    outline = Color(0xFF333D52),
    error = Color(0xFFF87171)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFB45309),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFEF3C7),
    onPrimaryContainer = Color(0xFF451A03),
    secondary = Color(0xFF475569),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEAE3D5),
    onSecondaryContainer = Color(0xFF1E293B),
    background = Color(0xFFFAF6EE),
    onBackground = Color(0xFF1F1A15),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F1A15),
    surfaceVariant = Color(0xFFF1E9DA),
    onSurfaceVariant = Color(0xFF5C5248),
    outline = Color(0xFFD6CBB8),
    error = Color(0xFFDC2626)
)

val BookAccentColors = listOf(
    Color(0xFFD97706), // Warm Amber
    Color(0xFF2563EB), // Cobalt Ink
    Color(0xFF059669), // Emerald Cloth
    Color(0xFF9333EA), // Plum Binding
    Color(0xFFDC2626), // Crimson Linen
    Color(0xFF0891B2)  // Deep Teal
)

val ActiveSentenceHighlightDark = Color(0x4DF5A623)
val ActiveSentenceHighlightLight = Color(0x55F59E0B)

private val AppTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 29.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun KokoroReaderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content
    )
}

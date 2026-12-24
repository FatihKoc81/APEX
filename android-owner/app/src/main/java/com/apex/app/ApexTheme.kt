package com.apex.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The only color scheme of the app. Every Material role is set, so no button, switch or dialog
 * can fall back to Material's default purple (owner 2026-12-24: the old look must never come back).
 */
internal val ApexColors = darkColorScheme(
    primary = AccentBlue, onPrimary = Color.White, primaryContainer = Color(0xFF1C3F8F), onPrimaryContainer = Color.White, inversePrimary = AccentBlue,
    secondary = TextMuted, onSecondary = Color.Black, secondaryContainer = CardBorder, onSecondaryContainer = TextMain,
    tertiary = AccentBlue, onTertiary = Color.White, tertiaryContainer = Color(0xFF1C3F8F), onTertiaryContainer = Color.White,
    background = ApexCanvas, onBackground = TextMain, surface = CardColor, onSurface = TextMain,
    surfaceVariant = Color(0xFF383838), onSurfaceVariant = TextMuted, surfaceTint = CardColor,
    inverseSurface = TextMain, inverseOnSurface = Color.Black, outline = Color(0xFF6B6B6B), outlineVariant = CardBorder, scrim = Color.Black,
    surfaceBright = Color(0xFF3A3A3A), surfaceDim = ApexCanvas, surfaceContainerLowest = Color(0xFF101010), surfaceContainerLow = Color(0xFF212121),
    surfaceContainer = Color(0xFF262626), surfaceContainerHigh = Color(0xFF2B2B2B), surfaceContainerHighest = CardColor,
)

@Composable
internal fun ApexTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = ApexColors, content = content)

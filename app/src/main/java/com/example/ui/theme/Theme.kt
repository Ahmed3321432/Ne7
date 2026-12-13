package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

private val MusaediDarkColorScheme = darkColorScheme(
    primary = CalmMint,
    onPrimary = ObsidianVoid,
    primaryContainer = ObsidianSurfaceHigh,
    onPrimaryContainer = TextPrimary,
    secondary = WarmAmber,
    onSecondary = ObsidianVoid,
    tertiary = WarmCoral,
    onTertiary = ObsidianVoid,
    background = ObsidianVoid,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    outline = ObsidianOutline,
    error = CrimsonHangup,
    onError = TextPrimary
)

@Composable
fun MusaediTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = MusaediDarkColorScheme,
            typography = MusaediTypography,
            content = content
        )
    }
}

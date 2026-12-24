package com.audiostream.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val AudioStreamDarkColors = darkColorScheme(
    primary = Indigo400,
    onPrimary = Slate950,
    primaryContainer = Indigo950,
    onPrimaryContainer = Indigo300,
    secondary = AiCoreViolet,
    onSecondary = Slate50,
    tertiary = SponsorAmber,
    onTertiary = Slate950,
    background = Slate950,
    onBackground = Slate50,
    surface = Slate900,
    onSurface = Slate50,
    surfaceVariant = Slate800,
    onSurfaceVariant = Slate400,
    outline = Slate700,
    error = ErrorRose,
    onError = Slate50
)

@Composable
fun AudioStreamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AudioStreamDarkColors,
        typography = AudioStreamTypography,
        content = content
    )
}

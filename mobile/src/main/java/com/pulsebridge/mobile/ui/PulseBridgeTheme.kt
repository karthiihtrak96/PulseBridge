package com.pulsebridge.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object PbColors {
    val Background = Color(0xFF0B0F17)
    val Surface = Color(0xFF131A26)
    val SurfaceHigh = Color(0xFF1B2434)
    val Border = Color(0xFF243045)
    val EcgGreen = Color(0xFF10B981)
    val EcgGreenSoft = Color(0xFF064E3B)
    val BpAmber = Color(0xFFF59E0B)
    val BpAmberSoft = Color(0xFF78350F)
    val AlertRed = Color(0xFFF43F5E)
    val InfoBlue = Color(0xFF38BDF8)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
}

private val DarkColors = darkColorScheme(
    primary = PbColors.EcgGreen,
    secondary = PbColors.BpAmber,
    background = PbColors.Background,
    surface = PbColors.Surface,
    surfaceVariant = PbColors.SurfaceHigh,
    onPrimary = Color.Black,
    onSecondary = Color.Black,
    onBackground = PbColors.TextPrimary,
    onSurface = PbColors.TextPrimary,
    onSurfaceVariant = PbColors.TextSecondary,
    error = PbColors.AlertRed
)

@Composable
fun PulseBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}

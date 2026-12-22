package com.pulsebridge.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Samsung One UI / Samsung Health Monitor inspired dark OLED palette
 * so the OnePlus 13S companion matches Galaxy Watch 8 seamlessly.
 */
object PbColors {
    val Background = Color(0xFF010204)
    val Surface = Color(0xFF14171D)
    val SurfaceHigh = Color(0xFF1D212A)
    val Border = Color(0xFF272D39)
    val EcgGreen = Color(0xFF00D47E)
    val EcgGreenSoft = Color(0xFF082A1E)
    val BpAmber = Color(0xFFFF4D67)      // Samsung Health coral-red accent for BP/Heart
    val BpAmberSoft = Color(0xFF31131B)
    val CautionAmber = Color(0xFFFFB020)
    val AlertRed = Color(0xFFFF4D67)
    val InfoBlue = Color(0xFF3E91FF)     // One UI signature blue
    val TextPrimary = Color(0xFFF5F7FA)
    val TextSecondary = Color(0xFF9AA4B2)
    val TextMuted = Color(0xFF6B7485)
}

private val DarkColors = darkColorScheme(
    primary = PbColors.EcgGreen,
    secondary = PbColors.BpAmber,
    background = PbColors.Background,
    surface = PbColors.Surface,
    surfaceVariant = PbColors.SurfaceHigh,
    onPrimary = Color.Black,
    onSecondary = Color.White,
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

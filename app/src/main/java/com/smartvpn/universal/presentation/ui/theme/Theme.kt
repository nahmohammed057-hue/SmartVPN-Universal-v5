package com.smartvpn.universal.presentation.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DarkSpaceBlack = Color(0xFF0A0E17)
val DarkNavySurface = Color(0xFF141E30)
val NeonEmerald = Color(0xFF00FFAA)
val NeonCrimson = Color(0xFFFF3366)
val CyberCyan = Color(0xFF26D0CE)

private val DarkColorScheme = darkColorScheme(
    primary = NeonEmerald,
    secondary = CyberCyan,
    background = DarkSpaceBlack,
    surface = DarkNavySurface,
    error = NeonCrimson,
    onPrimary = DarkSpaceBlack,
    onBackground = Color.White.copy(alpha = 0.9f),
    onSurface = Color.White.copy(alpha = 0.9f)
)

@Composable
fun SmartVpnTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        content = content
    )
}

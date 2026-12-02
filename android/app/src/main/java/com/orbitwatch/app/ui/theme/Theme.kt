package com.orbitwatch.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object OrbitColors {
    val Night = Color(0xFF0B1026)
    val Surface = Color(0xFF131A38)
    val SurfaceHigh = Color(0xFF1C2447)
    val Accent = Color(0xFF5EEAD4)
    val Amber = Color(0xFFFBBF24)
    val Excellent = Color(0xFF4ADE80)
    val Good = Color(0xFFA3E635)
    val Fair = Color(0xFFFBBF24)
    val Poor = Color(0xFFFB923C)
    val Invisible = Color(0xFF64748B)
    val Shadow = Color(0xFF475569)
}

private val NightScheme = darkColorScheme(
    primary = OrbitColors.Accent,
    onPrimary = Color(0xFF042F2E),
    secondary = OrbitColors.Amber,
    onSecondary = Color(0xFF3B2A00),
    background = OrbitColors.Night,
    onBackground = Color(0xFFE2E8F0),
    surface = OrbitColors.Surface,
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = OrbitColors.SurfaceHigh,
    onSurfaceVariant = Color(0xFF9AA6C7),
    error = Color(0xFFF87171),
)

@Composable
fun OrbitWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NightScheme, typography = Typography(), content = content)
}

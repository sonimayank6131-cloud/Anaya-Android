package com.naman.anaya.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF090B10)
val SurfaceDark = Color(0xFF10141D)
val SurfaceElevated = Color(0xFF161B27)
val WarmGold = Color(0xFFE8B87D)
val CalmTeal = Color(0xFF60C2B4)
val SoftIndigo = Color(0xFF7F94EC)
val RoseDanger = Color(0xFFF07178)
val ChalkInk = Color(0xFFF2F4F8)
val MutedSlate = Color(0xFF8F98AB)

private val AnayaColorScheme = darkColorScheme(
    primary = WarmGold,
    onPrimary = Color(0xFF111318),
    secondary = SoftIndigo,
    background = ObsidianBg,
    surface = SurfaceDark,
    surfaceVariant = SurfaceElevated,
    onBackground = ChalkInk,
    onSurface = ChalkInk,
    onSurfaceVariant = MutedSlate,
    error = RoseDanger
)

@Composable
fun AnayaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AnayaColorScheme, content = content)
}

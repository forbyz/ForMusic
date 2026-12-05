package com.zukatune.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val AmoledBlack = Color(0xFF0A0A0D)
val SurfaceDark = Color(0xFF13141A)
val SurfaceElevated = Color(0xFF1C1E27)
val AccentCoral = Color(0xFFFF4D6D)
val AccentCoralMuted = Color(0xFF3A1822)
val TextPrimary = Color(0xFFF4F5F8)
val TextSecondary = Color(0xFF9BA0B0)
val DividerSubtle = Color(0xFF242733)

private val ZukaTuneColorScheme = darkColorScheme(
    primary = AccentCoral,
    onPrimary = Color.White,
    primaryContainer = AccentCoralMuted,
    onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = Color(0xFF7B8CDE),
    onSecondary = Color.White,
    background = AmoledBlack,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = DividerSubtle,
    error = Color(0xFFFF6B6B),
    onError = Color.Black
)

@Composable
fun ZukaTuneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ZukaTuneColorScheme,
        content = content
    )
}

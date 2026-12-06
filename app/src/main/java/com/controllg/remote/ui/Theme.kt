package com.controllg.remote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val LgRed = Color(0xFFE4002B)
val PowerRed = Color(0xFFD32F2F)
val KeySurface = Color(0xFF2A2D34)
val KeySurfaceHigh = Color(0xFF353943)

private val Colors = darkColorScheme(
    primary = LgRed,
    onPrimary = Color.White,
    secondary = Color(0xFF9AA4B2),
    background = Color(0xFF15171C),
    onBackground = Color(0xFFEDEFF3),
    surface = Color(0xFF1C1F25),
    onSurface = Color(0xFFEDEFF3),
    surfaceVariant = KeySurface,
    onSurfaceVariant = Color(0xFFC9CED6),
    surfaceContainer = Color(0xFF1C1F25),
)

@Composable
fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}

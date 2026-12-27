package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val CloneWarsColorScheme = darkColorScheme(
    primary = JediCyan,
    onPrimary = HoloOnAccent,
    primaryContainer = JediCyanContainer,
    onPrimaryContainer = JediCyan,
    secondary = YodaEmerald,
    onSecondary = HoloOnAccent,
    secondaryContainer = YodaEmeraldContainer,
    onSecondaryContainer = YodaEmerald,
    tertiary = JediCyanBright,
    onTertiary = HoloOnAccent,
    background = SpaceAbyss,
    onBackground = HoloTextPrimary,
    surface = SpaceSurface,
    onSurface = HoloTextPrimary,
    surfaceVariant = SpaceSurfaceElevated,
    onSurfaceVariant = HoloTextSecondary,
    outline = SpaceOutline,
    outlineVariant = JediCyanBorder,
    error = StatusError,
    onError = SpaceAbyss
)

@Composable
fun CloneWarsPspTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = CloneWarsColorScheme,
        typography = Typography,
        content = content
    )
}

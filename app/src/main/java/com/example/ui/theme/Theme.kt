package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val MadeEzDarkColorScheme = darkColorScheme(
    primary = PureWhite,
    onPrimary = PureBlack,
    primaryContainer = CharcoalElevated,
    onPrimaryContainer = PureWhite,
    secondary = DarkMutedText,
    onSecondary = PureBlack,
    background = PureBlack,
    onBackground = PureWhite,
    surface = ObsidianSurface,
    onSurface = PureWhite,
    surfaceVariant = CharcoalElevated,
    onSurfaceVariant = DarkMutedText,
    outline = DarkHairline,
    outlineVariant = DarkHairline,
    error = RoseAccent,
    onError = PureWhite
)

private val MadeEzLightColorScheme = lightColorScheme(
    primary = PureBlack,
    onPrimary = PureWhite,
    primaryContainer = MistContainer,
    onPrimaryContainer = PureBlack,
    secondary = LightMutedText,
    onSecondary = PureWhite,
    background = PureWhite,
    onBackground = PureBlack,
    surface = AlabasterSurface,
    onSurface = PureBlack,
    surfaceVariant = MistContainer,
    onSurfaceVariant = LightMutedText,
    outline = LightHairline,
    outlineVariant = LightHairline,
    error = RoseAccent,
    onError = PureWhite
)

private val MadeEzShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun MadeEzTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) MadeEzDarkColorScheme else MadeEzLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = MadeEzTypography,
        shapes = MadeEzShapes,
        content = content
    )
}

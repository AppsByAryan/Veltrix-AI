package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val VeltrixDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = MidnightNavy,
    primaryContainer = DarkSurfaceGlass,
    onPrimaryContainer = IceWhite,
    secondary = VeltrixViolet,
    onSecondary = IceWhite,
    secondaryContainer = Color(0xFF281F54),
    onSecondaryContainer = IceWhite,
    tertiary = StatusReadyEmerald,
    onTertiary = MidnightNavy,
    background = MidnightNavy,
    onBackground = IceWhite,
    surface = DarkSurface,
    onSurface = IceWhite,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = TextSecondaryDark,
    outline = DarkOutline,
    outlineVariant = Color(0xFF202B49),
    error = StatusErrorCoral,
    onError = MidnightNavy
)

private val VeltrixLightColorScheme = lightColorScheme(
    primary = ElectricCyanDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5F6FF),
    onPrimaryContainer = DeepNavyText,
    secondary = VeltrixVioletDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE7FF),
    onSecondaryContainer = DeepNavyText,
    tertiary = Color(0xFF008F64),
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = DeepNavyText,
    surface = LightSurface,
    onSurface = DeepNavyText,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    outline = LightOutline,
    outlineVariant = Color(0xFFD9E3F8),
    error = Color(0xFFD32F2F),
    onError = Color.White
)

val VeltrixShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun VeltrixTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) VeltrixDarkColorScheme else VeltrixLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = VeltrixTypography,
        shapes = VeltrixShapes,
        content = content
    )
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    VeltrixTheme(darkTheme = darkTheme, content = content)
}

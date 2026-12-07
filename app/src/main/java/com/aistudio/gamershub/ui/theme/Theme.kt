package com.aistudio.gamershub.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColors = darkColorScheme(
    primary = EmberOrange,
    onPrimary = Color(0xFF1A0D00),
    primaryContainer = Color(0xFF472100),
    onPrimaryContainer = Color(0xFFFFDCC2),
    secondary = ElectricViolet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF282056),
    onSecondaryContainer = Color(0xFFE0DCFF),
    tertiary = NeonCyan,
    onTertiary = Color(0xFF002026),
    background = BackgroundObsidian,
    onBackground = TextPrimary,
    surface = SurfaceObsidian,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLow = SurfaceObsidian,
    surfaceContainer = SurfaceElevated,
    surfaceContainerHigh = SurfaceHighest,
    outline = OutlineSubtle,
    error = DangerRed,
    onError = Color.White
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFD85B00),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE1CC),
    onPrimaryContainer = Color(0xFF3E1800),
    secondary = Color(0xFF5542D6),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE5E0FF),
    onSecondaryContainer = Color(0xFF180C5E),
    tertiary = Color(0xFF0284C7),
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = Color(0xFFD0D6E4),
    error = DangerRed,
    onError = Color.White
)

val GamersHubShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun GamersHubTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = GamersHubTypography,
        shapes = GamersHubShapes,
        content = content
    )
}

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

private val DarkColorScheme = darkColorScheme(
    primary = SafetyAmber,
    onPrimary = Color(0xFF1F1300),
    primaryContainer = SafetyAmberContainerDark,
    onPrimaryContainer = SafetyAmberLight,
    secondary = BlueprintCyan,
    onSecondary = Color(0xFF002030),
    secondaryContainer = BlueprintContainerDark,
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = EmeraldOptimal,
    onTertiary = Color(0xFF002116),
    tertiaryContainer = EmeraldContainerDark,
    onTertiaryContainer = Color(0xFFA7F3D0),
    error = HazardRed,
    onError = Color.White,
    errorContainer = HazardContainerDark,
    onErrorContainer = Color(0xFFFECACA),
    background = SlateCanvasDark,
    onBackground = SlateTextPrimaryDark,
    surface = SlateSurfaceDark,
    onSurface = SlateTextPrimaryDark,
    surfaceVariant = SlateSurfaceHighDark,
    onSurfaceVariant = SlateTextSecondaryDark,
    outline = SlateOutlineDark,
    outlineVariant = Color(0xFF232E3B)
)

private val LightColorScheme = lightColorScheme(
    primary = SafetyAmberDeep,
    onPrimary = Color.White,
    primaryContainer = SafetyAmberContainerLight,
    onPrimaryContainer = Color(0xFF451A03),
    secondary = BlueprintCyanDeep,
    onSecondary = Color.White,
    secondaryContainer = BlueprintContainerLight,
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = EmeraldOptimalDark,
    onTertiary = Color.White,
    tertiaryContainer = EmeraldContainerLight,
    onTertiaryContainer = Color(0xFF064E3B),
    error = HazardRedDark,
    onError = Color.White,
    errorContainer = HazardContainerLight,
    onErrorContainer = Color(0xFF7F1D1D),
    background = ConcreteCanvasLight,
    onBackground = ConcreteTextPrimaryLight,
    surface = ConcreteSurfaceLight,
    onSurface = ConcreteTextPrimaryLight,
    surfaceVariant = ConcreteSurfaceHighLight,
    onSurfaceVariant = ConcreteTextSecondaryLight,
    outline = ConcreteOutlineLight,
    outlineVariant = Color(0xFFE2E8F0)
)

val SitePulseShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun SitePulseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SitePulseTypography,
        shapes = SitePulseShapes,
        content = content
    )
}

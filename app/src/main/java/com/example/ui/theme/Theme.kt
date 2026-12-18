package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TacticalDarkColorScheme = darkColorScheme(
    primary = RadarGreen,
    onPrimary = RadarGreenDark,
    primaryContainer = RadarGreenContainer,
    onPrimaryContainer = RadarGreen,
    secondary = SignalAmber,
    onSecondary = ObsidianBg,
    secondaryContainer = SignalAmberContainer,
    onSecondaryContainer = SignalAmber,
    tertiary = HunterCoral,
    onTertiary = ObsidianBg,
    tertiaryContainer = HunterCoralContainer,
    onTertiaryContainer = HunterCoral,
    background = ObsidianBg,
    onBackground = IceText,
    surface = SlateSurface,
    onSurface = IceText,
    surfaceVariant = SlateSurfaceHigh,
    onSurfaceVariant = MutedSlateText,
    outline = SlateOutline,
    outlineVariant = SlateSurfaceHigh,
    error = HunterCoral,
    onError = ObsidianBg,
    errorContainer = HunterCoralContainer,
    onErrorContainer = HunterCoral
)

private val TacticalShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun EsconditeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TacticalDarkColorScheme,
        typography = AppTypography,
        shapes = TacticalShapes,
        content = content
    )
}

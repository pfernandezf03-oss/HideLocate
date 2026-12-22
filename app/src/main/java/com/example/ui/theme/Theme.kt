package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemeMode(val label: String) {
    SYSTEM("Sistema"),
    LIGHT("Claro"),
    DARK("Oscuro")
}

@Immutable
data class HideLocatePalette(
    val isDark: Boolean,
    val bg: Color,
    val bgTopGradient: Color,
    val bgBottomGradient: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val outline: Color,
    val text: Color,
    val textMuted: Color,
    val green: Color,
    val onGreen: Color,
    val greenContainer: Color,
    val amber: Color,
    val amberContainer: Color,
    val coral: Color,
    val coralContainer: Color,
    val cyan: Color,
    val violet: Color,
    val gold: Color,
    val flashOrange: Color
)

private val DarkPalette = HideLocatePalette(
    isDark = true,
    bg = ObsidianBg,
    bgTopGradient = Color(0xFF0E2120),
    bgBottomGradient = Color(0xFF070C11),
    surface = SlateSurface,
    surfaceHigh = SlateSurfaceHigh,
    outline = SlateOutline,
    text = IceText,
    textMuted = MutedSlateText,
    green = RadarGreen,
    onGreen = RadarGreenDark,
    greenContainer = RadarGreenContainer,
    amber = SignalAmber,
    amberContainer = SignalAmberContainer,
    coral = HunterCoral,
    coralContainer = HunterCoralContainer,
    cyan = SkyCyan,
    violet = StealthVioletDark,
    gold = CoinGoldDark,
    flashOrange = FlashOrangeDark
)

private val LightPalette = HideLocatePalette(
    isDark = false,
    bg = LightCanvasBg,
    bgTopGradient = Color(0xFFE1F3EC),
    bgBottomGradient = Color(0xFFECF2F6),
    surface = LightCardSurface,
    surfaceHigh = LightCardSurfaceHigh,
    outline = LightCardOutline,
    text = LightInkText,
    textMuted = LightMutedText,
    green = LightRadarGreen,
    onGreen = LightRadarGreenOn,
    greenContainer = LightRadarGreenContainer,
    amber = LightSignalAmber,
    amberContainer = LightSignalAmberContainer,
    coral = LightHunterCoral,
    coralContainer = LightHunterCoralContainer,
    cyan = LightSkyCyan,
    violet = StealthVioletLight,
    gold = CoinGoldLight,
    flashOrange = FlashOrangeLight
)

val LocalHideLocatePalette = staticCompositionLocalOf { DarkPalette }

object AppPalette {
    val current: HideLocatePalette
        @Composable
        @ReadOnlyComposable
        get() = LocalHideLocatePalette.current
}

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
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceHigh,
    surfaceContainerHighest = Color(0xFF223341),
    outline = SlateOutline,
    outlineVariant = SlateSurfaceHigh,
    error = HunterCoral,
    onError = ObsidianBg,
    errorContainer = HunterCoralContainer,
    onErrorContainer = HunterCoral
)

private val TacticalLightColorScheme = lightColorScheme(
    primary = LightRadarGreen,
    onPrimary = LightRadarGreenOn,
    primaryContainer = LightRadarGreenContainer,
    onPrimaryContainer = Color(0xFF044D31),
    secondary = LightSignalAmber,
    onSecondary = Color.White,
    secondaryContainer = LightSignalAmberContainer,
    onSecondaryContainer = Color(0xFF5D3A00),
    tertiary = LightHunterCoral,
    onTertiary = Color.White,
    tertiaryContainer = LightHunterCoralContainer,
    onTertiaryContainer = Color(0xFF7D1122),
    background = LightCanvasBg,
    onBackground = LightInkText,
    surface = LightCardSurface,
    onSurface = LightInkText,
    surfaceVariant = LightCardSurfaceHigh,
    onSurfaceVariant = LightMutedText,
    surfaceContainerLow = LightCardSurface,
    surfaceContainer = LightCanvasBg,
    surfaceContainerHighest = LightCardSurfaceHigh,
    outline = LightCardOutline,
    outlineVariant = Color(0xFFDEE7ED),
    error = LightHunterCoral,
    onError = Color.White,
    errorContainer = LightHunterCoralContainer,
    onErrorContainer = Color(0xFF7D1122)
)

private val TacticalShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun EsconditeTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val palette = if (isDark) DarkPalette else LightPalette
    val colorScheme = if (isDark) TacticalDarkColorScheme else TacticalLightColorScheme

    CompositionLocalProvider(LocalHideLocatePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = TacticalShapes,
            content = content
        )
    }
}

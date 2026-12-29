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

private val LightColorScheme = lightColorScheme(
    primary = WalnutPrimary,
    onPrimary = Color.White,
    primaryContainer = RoseSpouseTag,
    onPrimaryContainer = WalnutPrimaryDark,
    secondary = AntiqueGold,
    onSecondary = Color.White,
    secondaryContainer = LinenSurfaceContainer,
    onSecondaryContainer = DeepRoastInk,
    tertiary = SageOlive,
    onTertiary = Color.White,
    background = ParchmentBackground,
    onBackground = DeepRoastInk,
    surface = ParchmentBackground,
    onSurface = DeepRoastInk,
    surfaceVariant = LinenSurfaceContainer,
    onSurfaceVariant = MutedUmber,
    surfaceContainerLowest = CardWhite,
    surfaceContainerLow = LinenSurfaceLow,
    surfaceContainer = LinenSurfaceContainer,
    surfaceContainerHigh = LinenSurfaceHigh,
    outline = SepiaConnector,
    outlineVariant = SoftBorder,
    error = HeirloomCrimson,
    onError = Color.White,
    errorContainer = HeirloomCrimsonSoft,
    onErrorContainer = HeirloomCrimson,
)

private val DarkColorScheme = darkColorScheme(
    primary = BrassAccent,
    onPrimary = EspressoBackground,
    primaryContainer = BrassContainer,
    onPrimaryContainer = BrassAccent,
    secondary = AntiqueGold,
    onSecondary = EspressoBackground,
    secondaryContainer = EspressoSurfaceHigh,
    onSecondaryContainer = CreamText,
    tertiary = SoftSageDark,
    onTertiary = EspressoBackground,
    background = EspressoBackground,
    onBackground = CreamText,
    surface = EspressoBackground,
    onSurface = CreamText,
    surfaceVariant = EspressoSurfaceHigh,
    onSurfaceVariant = WarmTaupeText,
    surfaceContainerLowest = EspressoCard,
    surfaceContainerLow = EspressoSurfaceLow,
    surfaceContainer = EspressoCard,
    surfaceContainerHigh = EspressoSurfaceHigh,
    outline = DarkConnector,
    outlineVariant = DarkBorder,
    error = SoftCrimsonDark,
    onError = EspressoBackground,
    errorContainer = DarkCrimsonContainer,
    onErrorContainer = SoftCrimsonDark,
)

private val FamilyTreeShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FamilyTreeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = FamilyTreeShapes,
        content = content
    )
}

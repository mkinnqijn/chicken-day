package com.xingheyuzhuan.shiguangschedule.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

private data class ChickenDayPalette(
    val primary: Color,
    val pageBackground: Color,
    val cardBackground: Color,
    val elevatedCardBackground: Color,
    val scrimNormal: Color,
    val scrimMedium: Color,
    val content: Color,
    val contentVariant: Color,
    val onPrimary: Color,
    val error: Color,
    val onError: Color,
    val shadow: Color
)

fun chickenDayMaterialColors(
    darkTheme: Boolean,
    primary: Color,
    pageBackground: Color,
    cardBackground: Color,
    elevatedCardBackground: Color,
    scrimNormal: Color,
    scrimMedium: Color,
    content: Color,
    contentVariant: Color,
    onPrimary: Color,
    error: Color,
    onError: Color,
    shadow: Color
): androidx.compose.material3.ColorScheme {
    val colors = ChickenDayPalette(primary, pageBackground, cardBackground, elevatedCardBackground,
        scrimNormal, scrimMedium, content, contentVariant, onPrimary, error, onError, shadow)
    val base = if (darkTheme) darkColorScheme() else lightColorScheme()
    val mutedSurface = colors.scrimNormal.compositeOver(colors.cardBackground)
    val strongerSurface = colors.scrimMedium.compositeOver(colors.cardBackground)
    val secondaryText = colors.contentVariant.compositeOver(colors.cardBackground)
    return base.copy(
        primary = colors.primary,
        onPrimary = colors.onPrimary,
        primaryContainer = colors.primary.copy(alpha = if (darkTheme) 0.22f else 0.12f)
            .compositeOver(colors.cardBackground),
        onPrimaryContainer = colors.content,
        secondary = colors.primary,
        onSecondary = colors.onPrimary,
        secondaryContainer = mutedSurface,
        onSecondaryContainer = colors.content,
        tertiary = colors.primary,
        onTertiary = colors.onPrimary,
        tertiaryContainer = mutedSurface,
        onTertiaryContainer = colors.content,
        background = colors.pageBackground,
        onBackground = colors.content,
        surface = colors.cardBackground,
        onSurface = colors.content,
        surfaceVariant = mutedSurface,
        onSurfaceVariant = secondaryText,
        surfaceTint = colors.primary,
        inverseSurface = colors.content,
        inverseOnSurface = colors.cardBackground,
        inversePrimary = colors.primary,
        error = colors.error,
        onError = colors.onError,
        errorContainer = colors.error.copy(alpha = 0.15f).compositeOver(colors.cardBackground),
        onErrorContainer = colors.content,
        outline = secondaryText,
        outlineVariant = strongerSurface,
        scrim = colors.shadow,
        surfaceBright = colors.elevatedCardBackground,
        surfaceDim = colors.pageBackground,
        surfaceContainerLowest = colors.pageBackground,
        surfaceContainerLow = colors.cardBackground,
        surfaceContainer = colors.elevatedCardBackground,
        surfaceContainerHigh = colors.elevatedCardBackground,
        surfaceContainerHighest = strongerSurface
    )
}

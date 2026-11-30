package com.nevoit.cresto.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nevoit.cresto.feature.settings.util.SettingsManager
import com.nevoit.glasense.theme.GlasenseColors
import com.nevoit.glasense.theme.GlasenseDarkPalette
import com.nevoit.glasense.theme.GlasenseLightPalette
import com.nevoit.glasense.theme.GlasenseSpecs
import com.nevoit.glasense.theme.GlasenseSpecsStandard
import com.nevoit.glasense.theme.GlasenseSpecsVariant
import com.nevoit.glasense.theme.GlasenseTheme
import com.nevoit.glasense.theme.tokens.Blue500
import com.nevoit.glasense.theme.utility.purify
import com.nevoit.glasense.theme.utility.umamify
import kotlinx.coroutines.flow.Flow
import org.koin.compose.koinInject

val AppColors: GlasenseColors
    @Composable
    get() = GlasenseTheme.colors

val AppSpecs: GlasenseSpecs
    @Composable
    get() = GlasenseTheme.specs

private fun systemDynamicSeedColor(context: Context): Color =
    Color(context.getColor(android.R.color.system_accent1_600))

private fun glasenseColorsFromScheme(scheme: ColorScheme, isDark: Boolean): GlasenseColors {
    val pageBackground = if (isDark) Color.Black else scheme.surfaceContainer
    val cardBackground = if (isDark) scheme.surfaceContainer else scheme.surface
    val background = if (isDark) pageBackground else cardBackground

    val pageBackgroundElevated = if (isDark) scheme.surfaceContainer else pageBackground
    val cardBackgroundElevated = if (isDark) scheme.surfaceContainerHigh else cardBackground

    val contentColor = if (isDark) Color.White else Color.Black

    val scrimLight = contentColor.copy(alpha = if (isDark) 0.05f else 0.025f)
    val scrimNormal = contentColor.copy(alpha = if (isDark) 0.1f else 0.05f)
    val scrimMedium = contentColor.copy(alpha = if (isDark) 0.2f else 0.1f)
    val scrimBold = contentColor.copy(alpha = if (isDark) 0.4f else 0.2f)

    return GlasenseColors(
        background = background,
        activeTrack = scheme.primary,
        inactiveTrack = scheme.surfaceContainerHighest,
        activeThumb = scheme.onPrimary,
        inactiveThumb = scheme.outline,
        pageBackground = pageBackground,
        cardBackground = cardBackground,
        elevatedPageBackground = pageBackgroundElevated,
        elevatedCardBackground = cardBackgroundElevated,
        scrimLight = scrimLight,
        scrimNormal = scrimNormal,
        scrimMedium = scrimMedium,
        scrimBold = scrimBold,
        primary = scheme.primary,
        onPrimary = scheme.onPrimary,
        content = contentColor,
        contentVariant = contentColor.copy(.5f),
        highlightText = scheme.tertiary.purify(0.8f),
        error = scheme.error.umamify(1.2f),
        onError = scheme.onError.umamify(1.2f),
        segmentedControlBackground = scheme.secondaryContainer,
        onSegmentedControlBackground = scheme.onSecondaryContainer,
        segmentedControlIndicator = scheme.secondary,
        onSegmentedControlIndicator = scheme.onSecondary,
        shadow = Color.Black
    )
}

internal fun resolveAppColors(
    context: Context,
    isDark: Boolean,
    dynamicColor: Boolean,
    customPrimaryEnabled: Boolean,
    themePrimaryColorArgb: Int
): GlasenseColors {
    val baseColors = if (dynamicColor) {
        glasenseColorsFromScheme(
            scheme = dynamicColorScheme(
                seedColor = systemDynamicSeedColor(context),
                isDark = isDark
            ),
            isDark = isDark
        )
    } else {
        if (isDark) GlasenseDarkPalette else GlasenseLightPalette
    }

    val resolvedPrimary = when {
        dynamicColor -> baseColors.primary
        customPrimaryEnabled -> Color(themePrimaryColorArgb)
        else -> Blue500
    }

    return baseColors.copy(
        primary = resolvedPrimary,
        activeTrack = if (customPrimaryEnabled) resolvedPrimary else baseColors.activeTrack
    )
}

data class AppAppearance(
    val darkTheme: Boolean? = null,
    val dynamicColor: Boolean = false,
    val lightAccent: Color = Blue500,
    val darkAccent: Color = Blue500
)

fun interface AppAppearanceSource {
    fun observe(): Flow<AppAppearance>
}

@Composable
fun GlasenseTheme(content: @Composable () -> Unit) {
    val source: AppAppearanceSource = koinInject()
    val appearance by remember(source) { source.observe() }
        .collectAsStateWithLifecycle(initialValue = AppAppearance())
    val dynamicColor = appearance.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val liquidGlass = SettingsManager.isLiquidGlassState.value
    val useDarkTheme = appearance.darkTheme ?: isSystemInDarkTheme()
    val accent = if (useDarkTheme) appearance.darkAccent else appearance.lightAccent
    val context = LocalContext.current
    val appColors = remember(context, useDarkTheme, dynamicColor, accent) {
        resolveAppColors(
            context = context,
            isDark = useDarkTheme,
            dynamicColor = dynamicColor,
            customPrimaryEnabled = accent != Blue500,
            themePrimaryColorArgb = accent.toArgb()
        )
    }

    val glasenseSpecs = if (liquidGlass || dynamicColor) {
        GlasenseSpecsVariant
    } else {
        GlasenseSpecsStandard
    }

    val liteMode = SettingsManager.isLiteModeState.value

    val glasenseSettings = remember(liquidGlass, liteMode) {
        ThemeSettings(
            liquidGlass = liquidGlass,
            liteMode = liteMode,
            dynamicColor = dynamicColor
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window

            val windowInsetsController = WindowCompat.getInsetsController(window, view)

            windowInsetsController.isAppearanceLightStatusBars = !useDarkTheme
            windowInsetsController.isAppearanceLightNavigationBars = !useDarkTheme
        }
    }

    GlasenseTheme(
        darkTheme = useDarkTheme,
        colors = appColors,
        specs = glasenseSpecs
    ) {
        CompositionLocalProvider(
            LocalThemeSettings provides glasenseSettings
        ) {
            content()
        }
    }
}

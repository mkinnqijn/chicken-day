package com.xingheyuzhuan.shiguangschedule

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.nevoit.cresto.theme.AppAppearance
import com.nevoit.cresto.theme.AppAppearanceSource
import com.nevoit.cresto.theme.AppColors
import com.nevoit.cresto.theme.GlasenseTheme
import com.nevoit.cresto.theme.isAppInDarkTheme
import com.xingheyuzhuan.shiguangschedule.data.model.AppThemeMode
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.ui.theme.ShiguangScheduleTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Single

@Single(binds = [AppAppearanceSource::class])
class ScheduleAppearanceSource(private val repository: AppSettingsRepository) : AppAppearanceSource {
    override fun observe() = repository.getAppSettings().map { settings ->
        AppAppearance(
            darkTheme = when (settings.themeMode) {
                AppThemeMode.FOLLOW_SYSTEM -> null
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            },
            dynamicColor = settings.useDynamicColor,
            lightAccent = Color(settings.customLightPrimary),
            darkAccent = Color(settings.customDarkPrimary)
        )
    }.distinctUntilChanged()
}

@Composable
fun ChickenDayTheme(content: @Composable () -> Unit) {
    GlasenseTheme {
        val darkTheme = isAppInDarkTheme()
        val colors = AppColors
        val scheme = remember(darkTheme, colors) {
            val base = if (darkTheme) darkColorScheme() else lightColorScheme()
            val mutedSurface = colors.scrimNormal.compositeOver(colors.cardBackground)
            val strongerSurface = colors.scrimMedium.compositeOver(colors.cardBackground)
            val secondaryText = colors.contentVariant.compositeOver(colors.cardBackground)
            base.copy(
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
        ShiguangScheduleTheme(colorScheme = scheme, darkTheme = darkTheme, content = content)
    }
}

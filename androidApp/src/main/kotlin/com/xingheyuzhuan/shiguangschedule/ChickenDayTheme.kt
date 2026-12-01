package com.xingheyuzhuan.shiguangschedule

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.nevoit.cresto.theme.AppAppearance
import com.nevoit.cresto.theme.AppAppearanceSource
import com.nevoit.cresto.theme.AppColors
import com.nevoit.cresto.theme.GlasenseTheme
import com.nevoit.cresto.theme.isAppInDarkTheme
import com.xingheyuzhuan.shiguangschedule.data.model.AppThemeMode
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.ui.theme.ShiguangScheduleTheme
import com.xingheyuzhuan.shiguangschedule.ui.theme.chickenDayMaterialColors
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
            chickenDayMaterialColors(
                darkTheme, colors.primary, colors.pageBackground, colors.cardBackground,
                colors.elevatedCardBackground, colors.scrimNormal, colors.scrimMedium, colors.content,
                colors.contentVariant, colors.onPrimary, colors.error, colors.onError, colors.shadow
            )
        }
        ShiguangScheduleTheme(colorScheme = scheme, darkTheme = darkTheme, content = content)
    }
}

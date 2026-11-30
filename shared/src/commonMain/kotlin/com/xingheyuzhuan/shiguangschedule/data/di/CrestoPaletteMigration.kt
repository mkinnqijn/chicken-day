package com.xingheyuzhuan.shiguangschedule.data.di

import androidx.compose.ui.graphics.toArgb
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel.Companion.KEY_CUSTOM_DARK_PRIMARY
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel.Companion.KEY_CUSTOM_LIGHT_PRIMARY
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel.Companion.KEY_USE_DYNAMIC_COLOR
import com.xingheyuzhuan.shiguangschedule.ui.theme.DefaultThemeColor

object CrestoPaletteMigration : DataMigration<Preferences> {
    private val migrated = booleanPreferencesKey("cresto_palette_migrated")
    private val oldDefaultPrimary = 0xFF73CAF8.toInt().toLong()

    override suspend fun shouldMigrate(currentData: Preferences): Boolean = currentData[migrated] != true

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply {
            // The old app saved both default accents and dynamic color when any general setting changed.
            if (this[KEY_CUSTOM_LIGHT_PRIMARY] == oldDefaultPrimary &&
                this[KEY_CUSTOM_DARK_PRIMARY] == oldDefaultPrimary
            ) {
                val primary = DefaultThemeColor.toArgb().toLong()
                this[KEY_CUSTOM_LIGHT_PRIMARY] = primary
                this[KEY_CUSTOM_DARK_PRIMARY] = primary
                this[KEY_USE_DYNAMIC_COLOR] = false
            }
            this[migrated] = true
        }.toPreferences()

    override suspend fun cleanUp() = Unit
}

package com.xingheyuzhuan.shiguangschedule.data.di

import androidx.compose.ui.graphics.toArgb
import androidx.datastore.preferences.core.preferencesOf
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel.Companion.KEY_CUSTOM_DARK_PRIMARY
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel.Companion.KEY_CUSTOM_LIGHT_PRIMARY
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel.Companion.KEY_SHOW_NON_CURRENT_WEEK_COURSES
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel.Companion.KEY_USE_DYNAMIC_COLOR
import com.xingheyuzhuan.shiguangschedule.ui.theme.DefaultThemeColor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrestoPaletteMigrationTest {
    private val oldPrimary = 0xFF73CAF8.toInt().toLong()

    @Test
    fun restoresCrestoPaletteForPersistedLegacyDefaults() = runBlocking {
        val legacy = preferencesOf(
            KEY_CUSTOM_LIGHT_PRIMARY to oldPrimary,
            KEY_CUSTOM_DARK_PRIMARY to oldPrimary,
            KEY_USE_DYNAMIC_COLOR to true,
            KEY_SHOW_NON_CURRENT_WEEK_COURSES to true
        )

        assertTrue(CrestoPaletteMigration.shouldMigrate(legacy))
        val result = CrestoPaletteMigration.migrate(legacy)

        assertEquals(DefaultThemeColor.toArgb().toLong(), result[KEY_CUSTOM_LIGHT_PRIMARY])
        assertEquals(DefaultThemeColor.toArgb().toLong(), result[KEY_CUSTOM_DARK_PRIMARY])
        assertEquals(false, result[KEY_USE_DYNAMIC_COLOR])
        assertEquals(true, result[KEY_SHOW_NON_CURRENT_WEEK_COURSES])
        assertFalse(CrestoPaletteMigration.shouldMigrate(result))
    }

    @Test
    fun retainsACustomColorAndItsDynamicSetting() = runBlocking {
        val customPrimary = 0xFF27AD91.toInt().toLong()
        val current = preferencesOf(
            KEY_CUSTOM_LIGHT_PRIMARY to customPrimary,
            KEY_CUSTOM_DARK_PRIMARY to oldPrimary,
            KEY_USE_DYNAMIC_COLOR to true
        )

        val result = CrestoPaletteMigration.migrate(current)

        assertEquals(customPrimary, result[KEY_CUSTOM_LIGHT_PRIMARY])
        assertEquals(oldPrimary, result[KEY_CUSTOM_DARK_PRIMARY])
        assertEquals(true, result[KEY_USE_DYNAMIC_COLOR])
    }
}

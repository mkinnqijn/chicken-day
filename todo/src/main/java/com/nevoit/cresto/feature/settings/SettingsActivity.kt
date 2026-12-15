package com.nevoit.cresto.feature.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.nevoit.cresto.data.todo.showLibraryProblemIfNeeded
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.nevoit.cresto.theme.GlasenseTheme
import com.nevoit.glasense.core.utility.clearBackground

enum class SettingsDestination(val value: String) {
    AI("ai"),
    DATA_STORAGE("data_storage");

    companion object {
        fun fromValue(value: String?): SettingsDestination {
            return entries.firstOrNull { it.value == value } ?: AI
        }
    }
}

class SettingsActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_SETTINGS_DESTINATION = "settings_destination"

        fun createIntent(context: Context, destination: SettingsDestination): Intent {
            return Intent(context, SettingsActivity::class.java)
                .putExtra(EXTRA_SETTINGS_DESTINATION, destination.value)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (showLibraryProblemIfNeeded()) return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false

        val destination = SettingsDestination.fromValue(
            intent.getStringExtra(EXTRA_SETTINGS_DESTINATION)
        )

        setContent {
            GlasenseTheme {
                when (destination) {
                    SettingsDestination.AI -> AIScreen()
                    SettingsDestination.DATA_STORAGE -> DataStorageScreen()
                }
            }
        }
        clearBackground()
    }

    override fun onStop() {
        super.onStop()
        TodayTodoWidgetRefresh.request(applicationContext, "settings_stopped")
    }
}

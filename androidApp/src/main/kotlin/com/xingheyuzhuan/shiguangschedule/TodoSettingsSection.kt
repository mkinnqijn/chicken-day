package com.xingheyuzhuan.shiguangschedule

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nevoit.cresto.R as TodoRes
import com.nevoit.cresto.data.todo.calendar.TodoCalendarSyncManager
import com.nevoit.cresto.feature.settings.OverdueWidgetCountSetting
import com.nevoit.cresto.feature.settings.SettingsActivity
import com.nevoit.cresto.feature.settings.SettingsDestination
import com.nevoit.cresto.feature.settings.util.SettingsManager
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.nevoit.cresto.theme.AppColors
import com.nevoit.cresto.ui.components.glasense.GlasenseSwitch

@Composable
fun TodoSettingsSection(openOverdueCountMenu: (Rect) -> Unit) {
    val context = LocalContext.current
    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val granted = TodoCalendarSyncManager.hasCalendarPermissions(context)
        SettingsManager.isAutoAddToSystemCalendar = granted
        if (!granted) {
            Toast.makeText(context, TodoRes.string.calendar_sync_permission_required, Toast.LENGTH_SHORT).show()
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(8.dp)) {
            Text(
                text = stringResource(R.string.todo_settings_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            TodoSettingSwitch(TodoRes.string.completion_sound, SettingsManager.isCompletionSoundEnabledState.value) {
                SettingsManager.isCompletionSoundEnabled = it
            }
            TodoSettingSwitch(TodoRes.string.due_today_marker, SettingsManager.isDueTodayMarkerState.value) {
                SettingsManager.isDueTodayMarker = it
            }
            TodoSettingSwitch(TodoRes.string.overdue_marker, SettingsManager.isOverdueMarkerState.value) {
                SettingsManager.isOverdueMarker = it
            }
            TodoSettingSwitch(
                TodoRes.string.auto_add_to_system_calendar,
                SettingsManager.isAutoAddToSystemCalendarState.value
            ) { enabled ->
                if (!enabled || TodoCalendarSyncManager.hasCalendarPermissions(context)) {
                    SettingsManager.isAutoAddToSystemCalendar = enabled
                } else {
                    calendarPermissionLauncher.launch(TodoCalendarSyncManager.REQUIRED_PERMISSIONS)
                }
            }
            TodoSettingSwitch(
                TodoRes.string.widget_show_overdue_todos,
                SettingsManager.isWidgetShowOverdueState.value
            ) {
                SettingsManager.isWidgetShowOverdue = it
                TodayTodoWidgetRefresh.request(context.applicationContext, "widget_overdue_setting")
            }
            OverdueWidgetCountSetting(onOpenMenu = openOverdueCountMenu)
            TodoSettingLink(R.string.todo_recognition_settings) {
                context.startActivity(SettingsActivity.createIntent(context, SettingsDestination.AI))
            }
            TodoSettingLink(R.string.todo_data_settings) {
                context.startActivity(SettingsActivity.createIntent(context, SettingsDestination.DATA_STORAGE))
            }
        }
    }
}

@Composable
private fun TodoSettingSwitch(title: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        trailingContent = {
            SettingsToggle(checked, onChange)
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
    )
}

@Composable
internal fun SettingsToggle(checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = AppColors
    GlasenseSwitch(
        backgroundColor = MaterialTheme.colorScheme.surface,
        checked = checked,
        colors = colors.copy(activeTrack = MaterialTheme.colorScheme.primary),
        onCheckedChange = onChange
    )
}

@Composable
private fun TodoSettingLink(title: Int, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

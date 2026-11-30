package com.xingheyuzhuan.shiguangschedule

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nevoit.cresto.R as TodoRes
import com.nevoit.cresto.data.todo.calendar.TodoCalendarSyncManager
import com.nevoit.cresto.feature.settings.SettingsActivity
import com.nevoit.cresto.feature.settings.SettingsDestination
import com.nevoit.cresto.feature.settings.util.SettingsManager
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh

@Composable
fun TodoSettingsSection() {
    val context = LocalContext.current
    var showOverdueLimit by rememberSaveable { mutableStateOf(false) }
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
                text = stringResource(TodoRes.string.todos),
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
            if (SettingsManager.isWidgetShowOverdueState.value) {
                TodoSettingLink(
                    title = TodoRes.string.widget_overdue_todo_count,
                    supporting = SettingsManager.widgetOverdueLimitState.intValue.toString(),
                    onClick = { showOverdueLimit = true }
                )
            }
            TodoSettingLink(R.string.todo_recognition_settings) {
                context.startActivity(SettingsActivity.createIntent(context, SettingsDestination.AI))
            }
            TodoSettingLink(R.string.todo_data_settings) {
                context.startActivity(SettingsActivity.createIntent(context, SettingsDestination.DATA_STORAGE))
            }
        }
    }

    if (showOverdueLimit) {
        AlertDialog(
            onDismissRequest = { showOverdueLimit = false },
            title = { Text(stringResource(TodoRes.string.widget_overdue_todo_count)) },
            text = {
                Column {
                    for (limit in SettingsManager.WIDGET_OVERDUE_MIN_ITEMS..SettingsManager.WIDGET_OVERDUE_MAX_ITEMS) {
                        ListItem(
                            headlineContent = { Text(limit.toString()) },
                            trailingContent = {
                                RadioButton(
                                    selected = limit == SettingsManager.widgetOverdueLimitState.intValue,
                                    onClick = null
                                )
                            },
                            modifier = Modifier.clickable {
                                SettingsManager.widgetOverdueLimit = limit
                                TodayTodoWidgetRefresh.request(context.applicationContext, "widget_overdue_limit")
                                showOverdueLimit = false
                            },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showOverdueLimit = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun TodoSettingSwitch(title: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
    )
}

@Composable
private fun TodoSettingLink(title: Int, supporting: String? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = supporting?.let { { Text(it) } },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

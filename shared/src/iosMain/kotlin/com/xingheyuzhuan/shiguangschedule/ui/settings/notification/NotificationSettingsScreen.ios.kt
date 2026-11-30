package com.xingheyuzhuan.shiguangschedule.ui.settings.notification

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.service.requestCourseNotificationPermission
import com.xingheyuzhuan.shiguangschedule.ui.components.ToastManager
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.action_cancel
import shiguangschedule.shared.generated.resources.action_confirm
import shiguangschedule.shared.generated.resources.dialog_title_set_remind_time
import shiguangschedule.shared.generated.resources.item_course_reminder
import shiguangschedule.shared.generated.resources.item_remind_time_before
import shiguangschedule.shared.generated.resources.label_minutes_input
import shiguangschedule.shared.generated.resources.remind_time_minutes_format
import shiguangschedule.shared.generated.resources.section_title_general
import shiguangschedule.shared.generated.resources.toast_notification_permission_denied

@Composable
actual fun PlatformGeneralSettingsSection(
    uiState: NotificationSettingsUiState,
    viewModel: NotificationSettingsViewModel
) {
    val scope = rememberCoroutineScope()
    val permissionDenied = stringResource(Res.string.toast_notification_permission_denied)
    var requestingPermission by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.section_title_general), style = MaterialTheme.typography.titleLarge)
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(Res.string.item_course_reminder))
                    Switch(
                        checked = uiState.reminderEnabled,
                        enabled = !requestingPermission,
                        onCheckedChange = { enabled ->
                            if (!enabled) {
                                viewModel.updateReminderEnabled(false)
                            } else {
                                requestingPermission = true
                                scope.launch {
                                    try {
                                        if (requestCourseNotificationPermission()) {
                                            viewModel.updateReminderEnabled(true)
                                        } else {
                                            ToastManager.show(permissionDenied)
                                        }
                                    } finally {
                                        requestingPermission = false
                                    }
                                }
                            }
                        }
                    )
                }
                SettingItemRow(
                    title = stringResource(Res.string.item_remind_time_before),
                    currentValue = stringResource(Res.string.remind_time_minutes_format, uiState.remindBeforeMinutes),
                    onClick = { viewModel.showDialog(NotificationDialogType.EditRemindMinutes) }
                )
            }
        }
    }
}

@Composable
actual fun PlatformNotificationDialogDispatcher(
    uiState: NotificationSettingsUiState,
    viewModel: NotificationSettingsViewModel
) {
    if (uiState.activeDialog != NotificationDialogType.EditRemindMinutes) return
    var minutes by remember(uiState.remindBeforeMinutes) { mutableStateOf(uiState.remindBeforeMinutes.toString()) }
    AlertDialog(onDismissRequest = viewModel::dismissDialog,
        title = { Text(stringResource(Res.string.dialog_title_set_remind_time)) },
        text = {
            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit) }, singleLine = true,
                label = { Text(stringResource(Res.string.label_minutes_input)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }, confirmButton = {
            Button(onClick = {
                viewModel.updateRemindBeforeMinutes(minutes.toIntOrNull() ?: 15)
                viewModel.dismissDialog()
            }) { Text(stringResource(Res.string.action_confirm)) }
        }, dismissButton = {
            TextButton(onClick = viewModel::dismissDialog) { Text(stringResource(Res.string.action_cancel)) }
        })
}

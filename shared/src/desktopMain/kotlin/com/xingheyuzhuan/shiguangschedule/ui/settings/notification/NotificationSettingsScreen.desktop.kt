package com.xingheyuzhuan.shiguangschedule.ui.settings.notification

import androidx.compose.runtime.Composable
import com.xingheyuzhuan.shiguangschedule.service.requestCourseNotificationPermission

@Composable
actual fun PlatformGeneralSettingsSection(uiState: NotificationSettingsUiState, viewModel: NotificationSettingsViewModel) =
    GeneralCourseReminderSettings(uiState, viewModel, ::requestCourseNotificationPermission)

@Composable
actual fun PlatformNotificationDialogDispatcher(uiState: NotificationSettingsUiState, viewModel: NotificationSettingsViewModel) =
    CourseReminderDialog(uiState, viewModel)

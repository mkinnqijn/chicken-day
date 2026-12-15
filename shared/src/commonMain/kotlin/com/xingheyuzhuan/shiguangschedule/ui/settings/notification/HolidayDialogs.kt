package com.xingheyuzhuan.shiguangschedule.ui.settings.notification

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.ui.components.ToastManager
import com.xingheyuzhuan.shiguangschedule.ui.components.DatePickerModal
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.action_cancel
import shiguangschedule.shared.generated.resources.action_close
import shiguangschedule.shared.generated.resources.action_confirm
import shiguangschedule.shared.generated.resources.a11y_delete
import shiguangschedule.shared.generated.resources.dialog_text_clear_confirmation
import shiguangschedule.shared.generated.resources.dialog_title_add_skipped_dates
import shiguangschedule.shared.generated.resources.dialog_title_clear_confirmation
import shiguangschedule.shared.generated.resources.dialog_title_view_skipped_dates
import shiguangschedule.shared.generated.resources.label_skip_end_date
import shiguangschedule.shared.generated.resources.label_skip_start_date
import shiguangschedule.shared.generated.resources.error_skip_end_before_start
import shiguangschedule.shared.generated.resources.delete_24px
import shiguangschedule.shared.generated.resources.skipped_dates_none
import shiguangschedule.shared.generated.resources.toast_clear_failed
import shiguangschedule.shared.generated.resources.toast_clear_success
import shiguangschedule.shared.generated.resources.toast_add_skipped_dates_failed
import shiguangschedule.shared.generated.resources.toast_add_skipped_dates_success
import shiguangschedule.shared.generated.resources.toast_delete_success
import shiguangschedule.shared.generated.resources.toast_remove_skipped_date_failed
import kotlin.time.Clock
import kotlin.time.Instant

@Composable
internal fun HolidayDialogDispatcher(uiState: NotificationSettingsUiState, viewModel: NotificationSettingsViewModel) {
    val coroutineScope = rememberCoroutineScope()
    when (uiState.activeDialog) {
        is NotificationDialogType.ClearConfirmation -> {
            val successMsg = stringResource(Res.string.toast_clear_success)

            AlertDialog(
                onDismissRequest = { viewModel.dismissDialog() },
                title = { Text(stringResource(Res.string.dialog_title_clear_confirmation)) },
                text = { Text(stringResource(Res.string.dialog_text_clear_confirmation)) },
                confirmButton = {
                    Button(onClick = {
                        viewModel.clearSkippedDates { result ->
                            result.fold(
                                onSuccess = { ToastManager.show(successMsg) },
                                onFailure = { e ->
                                    coroutineScope.launch {
                                        val errorMsg = getString(Res.string.toast_clear_failed, e.message ?: "")
                                        ToastManager.show(errorMsg)
                                    }
                                }
                            )
                        }
                        viewModel.dismissDialog()
                    }) { Text(stringResource(Res.string.action_confirm)) }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissDialog() }) { Text(stringResource(Res.string.action_cancel)) }
                }
            )
        }

        is NotificationDialogType.ViewSkippedDates -> {
            val deleteSuccessMsg = stringResource(Res.string.toast_delete_success)
            ViewSkippedDatesDialog(
                dates = uiState.skippedDates,
                onRemoveDate = { date ->
                    viewModel.removeSkippedDate(date) { result ->
                        result.fold(
                            onSuccess = { ToastManager.show(deleteSuccessMsg) },
                            onFailure = { error ->
                                coroutineScope.launch {
                                    ToastManager.show(
                                        getString(
                                            Res.string.toast_remove_skipped_date_failed,
                                            error.message ?: ""
                                        )
                                    )
                                }
                            }
                        )
                    }
                },
                onDismiss = { viewModel.dismissDialog() }
            )
        }

        is NotificationDialogType.AddSkippedDates -> {
            val successMsg = stringResource(Res.string.toast_add_skipped_dates_success)
            AddSkippedDatesDialog(
                onConfirm = { startDate, endDate ->
                    viewModel.addManualSkippedDateRange(startDate, endDate) { result ->
                        result.fold(
                            onSuccess = {
                                ToastManager.show(successMsg)
                                viewModel.dismissDialog()
                            },
                            onFailure = { error ->
                                coroutineScope.launch {
                                    ToastManager.show(
                                        getString(
                                            Res.string.toast_add_skipped_dates_failed,
                                            error.message ?: ""
                                        )
                                    )
                                }
                            }
                        )
                    }
                },
                onDismiss = { viewModel.dismissDialog() }
            )
        }

        else -> Unit
    }
}

@Composable
fun AddSkippedDatesDialog(
    onConfirm: (LocalDate, LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val today = remember {
        Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    }
    var startDate by remember { mutableStateOf(today) }
    var endDate by remember { mutableStateOf(today) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    val isValidRange = endDate >= startDate

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.dialog_title_add_skipped_dates)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SkippedDateButton(
                        label = stringResource(Res.string.label_skip_start_date),
                        date = startDate,
                        onClick = { showStartDatePicker = true },
                        modifier = Modifier.weight(1f)
                    )
                    SkippedDateButton(
                        label = stringResource(Res.string.label_skip_end_date),
                        date = endDate,
                        onClick = { showEndDatePicker = true },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (!isValidRange) {
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = stringResource(Res.string.error_skip_end_before_start),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(startDate, endDate) },
                enabled = isValidRange
            ) {
                Text(stringResource(Res.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.action_cancel))
            }
        }
    )

    if (showStartDatePicker) {
        DatePickerModal(
            onDateSelected = { millis ->
                millis?.let { startDate = it.toPickerLocalDate() }
            },
            onDismiss = { showStartDatePicker = false }
        )
    }
    if (showEndDatePicker) {
        DatePickerModal(
            onDateSelected = { millis ->
                millis?.let { endDate = it.toPickerLocalDate() }
            },
            onDismiss = { showEndDatePicker = false }
        )
    }
}

@Composable
private fun SkippedDateButton(
    label: String,
    date: LocalDate,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(text = label, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(date.toString())
        }
    }
}

@Composable
fun ViewSkippedDatesDialog(
    dates: Set<String>,
    onRemoveDate: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.dialog_title_view_skipped_dates)) },
        text = {
            if (dates.isEmpty()) {
                Text(stringResource(Res.string.skipped_dates_none))
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    modifier = Modifier.heightIn(max = 300.dp)
                ) {
                    items(dates.toList().sorted()) { date ->
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.padding(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = date,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                IconButton(
                                    onClick = { onRemoveDate(date) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = vectorResource(Res.drawable.delete_24px),
                                        contentDescription = stringResource(Res.string.a11y_delete),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) }
        }
    )
}

private fun Long.toPickerLocalDate(): LocalDate =
    Instant.fromEpochMilliseconds(this)
        .toLocalDateTime(TimeZone.UTC)
        .date

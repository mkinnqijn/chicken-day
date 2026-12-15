package com.xingheyuzhuan.shiguangschedule.agenda

import shiguangschedule.shared.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.ui.Alignment
import com.xingheyuzhuan.shiguangschedule.cloud.AgendaBackupPreview
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.DrawableResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosCloudSync
import com.xingheyuzhuan.shiguangschedule.tool.FileManagerCallbacks
import com.xingheyuzhuan.shiguangschedule.tool.rememberFileManager
import com.xingheyuzhuan.shiguangschedule.ui.theme.ChickenDaySettingsToggle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun IosAgendaSettings(cloud: IosCloudSync) {
    val scope = rememberCoroutineScope()
    val preference by cloud.agendaPreferences.state.collectAsState()
    val colors = MaterialTheme.colorScheme
    val rowColors = ListItemDefaults.colors(containerColor = colors.surface)
    var aiOptions by remember { mutableStateOf(false) }
    var widgetOptions by remember { mutableStateOf(false) }
    var backupOptions by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var automatic by remember(cloud) { mutableStateOf(cloud.agendaCalendar.automatic) }
    var widget by remember(cloud) { mutableStateOf(cloud.todoWidget.widgetPreferences()) }
    var busy by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<Pair<ByteArray, AgendaBackupPreview>?>(null) }
    var skipDuplicates by remember { mutableStateOf(true) }
    val files = rememberFileManager(FileManagerCallbacks(onFileImported = { bytes, _ ->
        if (bytes != null) scope.launch {
            busy = true
            try {
                val preview = cloud.agendaBackup.preview(bytes)
                skipDuplicates = true
                backupOptions = false
                pendingImport = bytes to preview
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = getString(Res.string.ios_agenda_invalid_backup)
            } finally {
                busy = false
            }
        }
    }))
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = colors.surface)) {
        Column(Modifier.padding(8.dp)) {
            Text(stringResource(Res.string.ios_agenda_agenda_settings), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            AgendaSettingToggle(stringResource(Res.string.ios_agenda_completion_sound), preference.completionSound, cloud.agendaPreferences::setCompletionSound)
            AgendaSettingToggle(stringResource(Res.string.ios_agenda_mark_due), preference.markToday, cloud.agendaPreferences::setMarkToday)
            AgendaSettingToggle(stringResource(Res.string.ios_agenda_mark_overdue), preference.markOverdue, cloud.agendaPreferences::setMarkOverdue)
            AgendaSettingToggle(stringResource(Res.string.ios_agenda_calendar_automatic), automatic) { enabled ->
                scope.launch {
                    if (cloud.agendaCalendar.setAutomatic(enabled)) {
                        automatic = enabled
                        if (enabled) cloud.afterTodoEdit()
                    } else notice = getString(Res.string.ios_agenda_calendar_permission)
                }
            }
            AgendaSettingToggle(stringResource(Res.string.ios_agenda_widget_overdue), widget.showOverdue) { enabled ->
                widget = widget.copy(showOverdue = enabled)
                cloud.todoWidget.setWidgetPreferences(widget)
                scope.launch { cloud.todoWidget.export(cloud.todos.snapshot.value.visibleTodos()) }
            }
            ListItem(
                headlineContent = { Text(stringResource(Res.string.ios_agenda_widget_overdue_limit), color = if (widget.showOverdue) colors.onSurface else colors.onSurfaceVariant) },
                trailingContent = {
                    Box {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(Res.string.ios_agenda_item_count, widget.overdueLimit), color = colors.onSurfaceVariant)
                            Column(Modifier.padding(start = 4.dp)) {
                                Icon(painterResource(Res.drawable.agenda_chevron_up), null, Modifier.size(12.dp), tint = colors.onSurfaceVariant)
                                Icon(painterResource(Res.drawable.agenda_chevron_down), null, Modifier.size(12.dp), tint = colors.onSurfaceVariant)
                            }
                        }
                        DropdownMenu(widgetOptions, { widgetOptions = false }) {
                            for (count in 1..8) {
                                DropdownMenuItem(text = { Text((if (count == widget.overdueLimit) "✓  " else "") + stringResource(Res.string.ios_agenda_item_count, count)) },
                                    onClick = {
                                        widgetOptions = false
                                        widget = widget.copy(overdueLimit = count)
                                        cloud.todoWidget.setWidgetPreferences(widget)
                                        scope.launch { cloud.todoWidget.export(cloud.todos.snapshot.value.visibleTodos()) }
                                    })
                            }
                        }
                    }
                },
                colors = rowColors,
                modifier = Modifier.clickable(enabled = widget.showOverdue) { widgetOptions = true }
            )
            ListItem(
                headlineContent = { Text(stringResource(Res.string.ios_agenda_ai_settings)) },
                colors = rowColors,
                modifier = Modifier.clickable { aiOptions = true }
            )
            ListItem(
                headlineContent = { Text(stringResource(Res.string.ios_agenda_agenda_backup)) },
                colors = rowColors,
                modifier = Modifier.clickable { backupOptions = true }
            )
            notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp)) }
        }
    }
    pendingImport?.let { (bytes, preview) ->
        val dismiss = { if (!busy) pendingImport = null }
        AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(Res.string.ios_agenda_import_preview)) }, text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(Res.string.ios_agenda_backup_counts, preview.todoCount, preview.childCount, preview.groupCount, preview.ruleCount))
                if (preview.duplicateCount > 0) Text(stringResource(Res.string.ios_agenda_backup_duplicates, preview.duplicateCount))
                preview.titles.forEach { Text(it, maxLines = 1) }
                if (preview.todoCount > preview.titles.size) Text(stringResource(Res.string.ios_agenda_backup_more, preview.todoCount - preview.titles.size))
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { skipDuplicates = true },
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(skipDuplicates, null, modifier = Modifier.padding(12.dp))
                    Text(stringResource(Res.string.ios_agenda_skip_duplicates))
                }
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { skipDuplicates = false },
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(!skipDuplicates, null, modifier = Modifier.padding(12.dp))
                    Text(stringResource(Res.string.ios_agenda_import_all))
                }
            }
        }, confirmButton = {
            TextButton(enabled = !busy && preview.todoCount != 0, onClick = {
                busy = true
                scope.launch {
                    try {
                        val count = cloud.agendaBackup.restore(bytes, skipDuplicates)
                        cloud.afterTodoEdit()
                        notice = if (count == 0) getString(Res.string.ios_agenda_backup_all_existing) else getString(Res.string.ios_agenda_backup_imported, count)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        notice = getString(Res.string.ios_agenda_backup_failed)
                    } finally {
                        pendingImport = null
                        busy = false
                    }
                }
            }) { Text(stringResource(Res.string.ios_agenda_import)) }
        }, dismissButton = { TextButton(dismiss, enabled = !busy) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    }
    if (aiOptions) AgendaAiSettingsDialog { aiOptions = false }
    if (backupOptions) AgendaSettingsPage(
        title = stringResource(Res.string.ios_agenda_storage),
        icon = Res.drawable.agenda_mini_drive,
        dismiss = { backupOptions = false }
    ) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface)) {
            ListItem(
                headlineContent = { Text(stringResource(Res.string.ios_agenda_export_backup)) },
                colors = rowColors,
                modifier = Modifier.clickable(enabled = !busy) {
                    scope.launch {
                        busy = true
                        try {
                            files.exportFile("chicken-day-todos.json", cloud.agendaBackup.export())
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            notice = getString(Res.string.ios_agenda_backup_export_failed)
                        } finally {
                            busy = false
                        }
                    }
                }
            )
            AgendaDivider()
            ListItem(
                headlineContent = { Text(stringResource(Res.string.ios_agenda_import_backup)) },
                colors = rowColors,
                modifier = Modifier.clickable(enabled = !busy) { files.importFile(listOf("json")) }
            )
        }
        notice?.let { Text(it, color = colors.error) }
    }
}

@Composable
private fun AgendaSettingToggle(label: String, checked: Boolean, toggle: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = { ChickenDaySettingsToggle(checked, toggle) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
    )
}


@Composable
private fun AgendaAiSettingsDialog(dismiss: () -> Unit) {
    var settings by remember { mutableStateOf(IosAgendaAiPreferences.settings()) }
    var key by remember { mutableStateOf("") }
    var keyExists by remember { mutableStateOf(IosAgendaAiPreferences.key() != null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val ai_delete_key_failed = stringResource(Res.string.ios_agenda_ai_delete_key_failed)
    val ai_bad_url = stringResource(Res.string.ios_agenda_ai_bad_url)
    val ai_save_key_failed = stringResource(Res.string.ios_agenda_ai_save_key_failed)
    AgendaSettingsPage("AI", Res.drawable.agenda_sparkles, dismiss,
        subtitle = stringResource(Res.string.ios_agenda_ai_data_destination),
        save = {
            if (settings.address.isNotBlank() && settings.endpoint() == null) {
                failure = ai_bad_url
            } else runCatching { IosAgendaAiPreferences.save(settings, key.takeIf(String::isNotBlank)) }
                .onSuccess { key = ""; dismiss() }
                .onFailure { failure = ai_save_key_failed }
        }
    ) {
        AgendaSettingField(stringResource(Res.string.ios_agenda_ai_endpoint), settings.address, url = true) {
            settings = settings.copy(address = it)
        }
        AgendaSettingField(if (keyExists) stringResource(Res.string.ios_agenda_ai_replace_key) else "API Key",
            key, secret = true) { key = it }
        AgendaSettingField(stringResource(Res.string.ios_agenda_ai_text_model), settings.textModel) {
            settings = settings.copy(textModel = it)
        }
        AgendaSettingField(stringResource(Res.string.ios_agenda_ai_image_model), settings.imageModel) {
            settings = settings.copy(imageModel = it)
        }
        if (keyExists) TextButton(onClick = {
            runCatching { IosAgendaAiPreferences.save(IosAgendaAiPreferences.settings(), "") }
                .onSuccess { keyExists = false; key = "" }
                .onFailure { failure = ai_delete_key_failed }
        }) { Text(stringResource(Res.string.ios_agenda_ai_clear_key), color = MaterialTheme.colorScheme.error) }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun AgendaSettingsPage(
    title: String, icon: DrawableResource, dismiss: () -> Unit, subtitle: String? = null,
    save: (() -> Unit)? = null, content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()
            .navigationBarsPadding().imePadding().padding(horizontal = 12.dp)) {
            AgendaBar("", stringResource(Res.string.ios_agenda_back), dismiss) {
                if (save != null) AgendaIconButton(Res.drawable.agenda_checkmark,
                    stringResource(Res.string.ios_agenda_save), save, background = colors.primary, tint = colors.onPrimary)
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)) {
                Column(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp)).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val badge = if (icon == Res.drawable.agenda_sparkles) {
                        Brush.linearGradient(listOf(Color(0xFF1688F7), Color(0xFF9859F2), Color(0xFFFF638F)))
                    } else Brush.linearGradient(listOf(Color(0xFF647990), Color(0xFF526378)))
                    Icon(painterResource(icon), null, Modifier.size(48.dp).background(badge, CircleShape).padding(8.dp),
                        tint = Color.White)
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    if (subtitle != null) Text(subtitle, color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
                content()
            }
        }
    }
}

@Composable
private fun AgendaSettingField(label: String, value: String, secret: Boolean = false, url: Boolean = false, change: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.padding(start = 12.dp), color = colors.onSurfaceVariant, fontSize = 13.sp)
        BasicTextField(value, change, Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp))
            .semantics { contentDescription = label }.padding(horizontal = 12.dp, vertical = 14.dp),
            singleLine = secret, maxLines = if (secret) 1 else 3,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = when {
                    secret -> androidx.compose.ui.text.input.KeyboardType.Password
                    url -> androidx.compose.ui.text.input.KeyboardType.Uri
                    else -> androidx.compose.ui.text.input.KeyboardType.Text
                },
                imeAction = androidx.compose.ui.text.input.ImeAction.Done
            ),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            cursorBrush = SolidColor(colors.primary), textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp))
    }
}

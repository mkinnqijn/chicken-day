package com.xingheyuzhuan.shiguangschedule.agenda

import shiguangschedule.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.RadioButton
import androidx.compose.ui.Alignment
import com.xingheyuzhuan.shiguangschedule.cloud.AgendaBackupPreview
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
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
                notice = "导入失败，请选择有效的待办 JSON 备份。"
            } finally {
                busy = false
            }
        }
    }))
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = colors.surface)) {
        Column(Modifier.padding(8.dp)) {
            Text(stringResource(Res.string.ios_agenda_agenda_settings), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            AgendaSettingToggle("完成待办事项时播放提示音", preference.completionSound, cloud.agendaPreferences::setCompletionSound)
            AgendaSettingToggle("到期标记", preference.markToday, cloud.agendaPreferences::setMarkToday)
            AgendaSettingToggle("逾期标记", preference.markOverdue, cloud.agendaPreferences::setMarkOverdue)
            AgendaSettingToggle("自动添加到系统日历", automatic) { enabled ->
                scope.launch {
                    if (cloud.agendaCalendar.setAutomatic(enabled)) {
                        automatic = enabled
                        if (enabled) cloud.afterTodoEdit()
                    } else notice = "请在系统设置中允许访问日历。"
                }
            }
            AgendaSettingToggle("小组件显示逾期任务", widget.showOverdue) { enabled ->
                widget = widget.copy(showOverdue = enabled)
                cloud.todoWidget.setWidgetPreferences(widget)
                scope.launch { cloud.todoWidget.export(cloud.todos.snapshot.value.visibleTodos()) }
            }
            ListItem(
                headlineContent = { Text("小组件逾期待办数量", color = if (widget.showOverdue) colors.onSurface else colors.onSurfaceVariant) },
                trailingContent = {
                    Box {
                        Text("${widget.overdueLimit} 项", color = colors.onSurfaceVariant)
                        DropdownMenu(widgetOptions, { widgetOptions = false }) {
                            for (count in 1..8) {
                                DropdownMenuItem(text = { Text(if (count == widget.overdueLimit) "✓  $count 项" else "$count 项") },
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
                Text("${preview.todoCount} 项待办 · ${preview.childCount} 项子待办 · ${preview.groupCount} 个分组 · ${preview.ruleCount} 条重复规则")
                if (preview.duplicateCount > 0) Text("发现 ${preview.duplicateCount} 项重复待办")
                preview.titles.forEach { Text(it, maxLines = 1) }
                if (preview.todoCount > preview.titles.size) Text("另有 ${preview.todoCount - preview.titles.size} 项")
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
                        notice = if (count == 0) "文件中的待办已存在。" else "已导入 $count 项待办。"
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        notice = "导入失败，待办未写入。"
                    } finally {
                        pendingImport = null
                        busy = false
                    }
                }
            }) { Text(stringResource(Res.string.ios_agenda_import)) }
        }, dismissButton = { TextButton(dismiss, enabled = !busy) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    }
    if (aiOptions) AgendaAiSettingsDialog { aiOptions = false }
    if (backupOptions) AlertDialog(
        onDismissRequest = { backupOptions = false },
        title = { Text(stringResource(Res.string.ios_agenda_agenda_backup)) },
        text = {
            Column {
                TextButton(enabled = !busy, onClick = { files.importFile(listOf("json")) }) { Text(stringResource(Res.string.ios_agenda_import_backup)) }
                TextButton(enabled = !busy, onClick = { scope.launch {
                    busy = true
                    try {
                        files.exportFile("chicken-day-todos.json", cloud.agendaBackup.export())
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        notice = "导出待办备份失败。"
                    } finally {
                        busy = false
                    }
                } }) { Text(stringResource(Res.string.ios_agenda_export_backup)) }
            }
        },
        confirmButton = { TextButton({ backupOptions = false }) { Text("完成") } }
    )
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
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(Res.string.ios_agenda_ai_settings)) }, text = {
        Column {
            Text("识别时，选择的图片或输入的文字会发送到此接口。")
            OutlinedTextField(settings.address, { settings = settings.copy(address = it) },
                label = { Text(stringResource(Res.string.ios_agenda_ai_endpoint)) }, singleLine = true)
            OutlinedTextField(settings.textModel, { settings = settings.copy(textModel = it) },
                label = { Text(stringResource(Res.string.ios_agenda_ai_text_model)) }, singleLine = true)
            OutlinedTextField(settings.imageModel, { settings = settings.copy(imageModel = it) },
                label = { Text(stringResource(Res.string.ios_agenda_ai_image_model)) }, singleLine = true)
            OutlinedTextField(key, { key = it }, label = { Text(if (keyExists) "更换 API Key" else "API Key") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            if (keyExists) TextButton(onClick = {
                runCatching { IosAgendaAiPreferences.save(IosAgendaAiPreferences.settings(), "") }
                    .onSuccess { keyExists = false; key = "" }
                    .onFailure { failure = "无法删除钥匙串中的 API Key。" }
            }) { Text("清除已保存的 API Key") }
            failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        TextButton(onClick = {
            if (settings.address.isNotBlank() && settings.endpoint() == null) {
                failure = "请输入有效的 HTTPS 接口地址。"
            } else runCatching { IosAgendaAiPreferences.save(settings, key.takeIf(String::isNotBlank)) }
                .onSuccess { key = ""; dismiss() }
                .onFailure { failure = "无法保存 API Key，请检查钥匙串权限。" }
        }) { Text(stringResource(Res.string.ios_agenda_save)) }
    }, dismissButton = { TextButton(dismiss) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
}

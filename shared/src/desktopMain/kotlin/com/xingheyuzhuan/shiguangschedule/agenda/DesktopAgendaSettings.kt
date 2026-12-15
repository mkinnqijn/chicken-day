package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopBackupDateException
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopBackupPreview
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
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopCloudSync
import com.xingheyuzhuan.shiguangschedule.tool.FileManagerCallbacks
import com.xingheyuzhuan.shiguangschedule.tool.rememberFileManager
import com.xingheyuzhuan.shiguangschedule.ui.theme.ChickenDaySettingsToggle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DesktopAgendaSettings(cloud: DesktopCloudSync) {
    val scope = rememberCoroutineScope()
    val preference by cloud.agendaPreferences.state.collectAsState()
    val calendarWarning by cloud.agendaCalendarWarning.collectAsState()
    val colors = MaterialTheme.colorScheme
    val rowColors = ListItemDefaults.colors(containerColor = colors.surface)
    var recognition by remember { mutableStateOf(false) }
    var pendingBackup by remember { mutableStateOf<ByteArray?>(null) }
    var widgetOptions by remember { mutableStateOf(false) }
    var backupOptions by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var automatic by remember(cloud) { mutableStateOf(cloud.agendaCalendar.automatic) }
    var widget by remember(cloud) { mutableStateOf(cloud.todoWidget.widgetPreferences()) }
    var busy by remember { mutableStateOf(false) }
    val files = rememberFileManager(FileManagerCallbacks(onFileImported = { bytes, _ ->
        if (bytes != null) {
            backupOptions = false
            pendingBackup = bytes
        }
    }))
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = colors.surface)) {
        Column(Modifier.padding(8.dp)) {
            Text("日程设置", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            AgendaSettingToggle("完成待办事项时播放提示音", preference.completionSound, cloud.agendaPreferences::setCompletionSound)
            AgendaSettingToggle("到期标记", preference.markToday, cloud.agendaPreferences::setMarkToday)
            AgendaSettingToggle("逾期标记", preference.markOverdue, cloud.agendaPreferences::setMarkOverdue)
            AgendaSettingToggle("自动更新 ICS 日历文件", automatic) { enabled ->
                scope.launch {
                    try {
                        cloud.exclusive {
                            cloud.agendaCalendar.setAutomatic(enabled)
                            automatic = enabled
                            cloud.afterTodoEdit()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        notice = "无法保存自动日历设置。"
                    }
                }
            }
            Text("生成的 ICS 由日历应用确认导入。", Modifier.padding(start = 16.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            calendarWarning?.takeIf { automatic }?.let { warning ->
                Text(warning, Modifier.padding(horizontal = 16.dp), color = colors.error,
                    style = MaterialTheme.typography.bodySmall)
                TextButton({ scope.launch { cloud.afterTodoEdit() } }) { Text("重试更新日历") }
            }
            AgendaSettingToggle("小组件显示逾期待办", widget.showOverdue) { enabled ->
                widget = widget.copy(showOverdue = enabled)
                cloud.todoWidget.setWidgetPreferences(widget)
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
                                    })
                            }
                        }
                    }
                },
                colors = rowColors,
                modifier = Modifier.clickable(enabled = widget.showOverdue) { widgetOptions = true }
            )
            ListItem(
                headlineContent = { Text("待办识别 API") },
                supportingContent = { Text("配置文本识别与图片识别的服务和模型") },
                colors = rowColors,
                modifier = Modifier.clickable { recognition = true }
            )
            ListItem(
                headlineContent = { Text("待办数据") },
                colors = rowColors,
                modifier = Modifier.clickable { backupOptions = true }
            )
            notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp)) }
        }
    }
    if (recognition) DesktopRecognitionSettings { recognition = false }
    pendingBackup?.let { bytes ->
        DesktopAgendaBackupReview(cloud, bytes) { result ->
            notice = result
            pendingBackup = null
        }
    }
    if (backupOptions) AlertDialog(
        onDismissRequest = { backupOptions = false },
        title = { Text("待办数据") },
        text = {
            Column {
                TextButton(enabled = !busy, onClick = { files.importFile(listOf("json")) }) { Text("导入待办备份") }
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
                } }) { Text("导出待办备份") }
            }
        },
        confirmButton = { TextButton({ backupOptions = false }) { Text("完成") } }
    )
}

@Composable
internal fun DesktopAgendaBackupReview(cloud: DesktopCloudSync, bytes: ByteArray, close: (String?) -> Unit) {
    var preview by remember(bytes) { mutableStateOf<DesktopBackupPreview?>(null) }
    var skipDuplicates by remember(bytes) { mutableStateOf(true) }
    var importing by remember(bytes) { mutableStateOf(false) }
    var failure by remember(bytes) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(bytes) {
        try {
            preview = cloud.agendaBackup.preview(bytes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (invalid: DesktopBackupDateException) {
            failure = invalid.message
        } catch (_: Exception) {
            failure = "无法读取待办备份，请选择有效的 JSON 文件。"
        }
    }
    AlertDialog(
        onDismissRequest = { if (!importing) close(null) },
        title = { Text("待办导入预览") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                val content = preview
                if (failure != null) Text(requireNotNull(failure), color = MaterialTheme.colorScheme.error)
                else if (content == null) Text("正在读取备份…")
                if (content != null) {
                    Text("${content.total} 项待办 · ${content.duplicates} 项重复 · ${content.groups} 个分组")
                    Text("${content.children} 项子待办 · ${content.rules} 条重复规则")
                    content.titles.forEach { Text(it, maxLines = 1) }
                    if (content.total > content.titles.size) Text("另有 ${content.total - content.titles.size} 项")
                    Column(Modifier.selectableGroup()) {
                        Row(Modifier.fillMaxWidth().testTag("backup-skip")
                            .selectable(skipDuplicates, enabled = !importing, role = Role.RadioButton) { skipDuplicates = true }
                            .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(skipDuplicates, null, enabled = !importing)
                            Text("跳过重复", Modifier.padding(start = 10.dp))
                        }
                        Row(Modifier.fillMaxWidth().testTag("backup-all")
                            .selectable(!skipDuplicates, enabled = !importing, role = Role.RadioButton) { skipDuplicates = false }
                            .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(!skipDuplicates, null, enabled = !importing)
                            Text("全部导入", Modifier.padding(start = 10.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !importing && (preview?.total ?: 0) > 0, onClick = {
                importing = true
                scope.launch {
                    try {
                        val (count, refreshed) = cloud.exclusive {
                            val imported = cloud.agendaBackup.restore(bytes, skipDuplicates)
                            imported to cloud.afterTodoEdit()
                        }
                        val result = if (count == 0) "文件中的待办已存在。" else "已导入 $count 项待办。"
                        close(if (refreshed) result else "$result 日历导出失败。")
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failure = "导入失败，请检查备份后重试。"
                    } finally {
                        importing = false
                    }
                }
            }) { Text("导入") }
        },
        dismissButton = { TextButton({ close(null) }, enabled = !importing) { Text("取消") } }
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

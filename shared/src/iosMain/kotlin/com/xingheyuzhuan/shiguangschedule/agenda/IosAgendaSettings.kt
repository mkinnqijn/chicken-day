package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.clickable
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
    var widgetOptions by remember { mutableStateOf(false) }
    var backupOptions by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var automatic by remember(cloud) { mutableStateOf(cloud.agendaCalendar.automatic) }
    var widget by remember(cloud) { mutableStateOf(cloud.todoWidget.widgetPreferences()) }
    var busy by remember { mutableStateOf(false) }
    val files = rememberFileManager(FileManagerCallbacks(onFileImported = { bytes, _ ->
        if (bytes != null) scope.launch {
            busy = true
            try {
                val count = cloud.agendaBackup.restore(bytes)
                cloud.afterTodoEdit()
                notice = if (count == 0) "文件中的待办已存在。" else "已导入 $count 项待办。"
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
            Text("日程设置", style = MaterialTheme.typography.titleMedium,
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
                headlineContent = { Text("待办数据") },
                colors = rowColors,
                modifier = Modifier.clickable { backupOptions = true }
            )
            notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp)) }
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
private fun AgendaSettingToggle(label: String, checked: Boolean, toggle: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = { ChickenDaySettingsToggle(checked, toggle) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
    )
}

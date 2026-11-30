package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosCloudSync
import com.xingheyuzhuan.shiguangschedule.tool.FileManagerCallbacks
import com.xingheyuzhuan.shiguangschedule.tool.rememberFileManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun IosAgendaSettings(cloud: IosCloudSync) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var automatic by remember(cloud) { mutableStateOf(cloud.agendaCalendar.automatic) }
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("日程与待办", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("自动同步未完成待办到系统日历", Modifier.weight(1f))
            Switch(checked = automatic, onCheckedChange = { enabled ->
                scope.launch {
                    if (cloud.agendaCalendar.setAutomatic(enabled)) {
                        automatic = enabled
                        if (enabled) cloud.afterTodoEdit()
                    } else notice = "请在系统设置中允许访问日历。"
                }
            })
        }
        Row {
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
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

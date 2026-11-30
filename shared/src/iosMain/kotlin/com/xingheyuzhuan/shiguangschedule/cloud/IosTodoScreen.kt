package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

@Composable
internal fun IosTodoScreen(cloud: IosCloudSync, overview: Boolean = false, onBack: (() -> Unit)? = null) {
    val store = cloud.todos
    val rows by store.todos.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<IosTodo?>(null) }
    var askingDelete by remember { mutableStateOf<IosTodo?>(null) }
    var showTrash by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    val displayed = rows.filter { if (overview) !it.deleted && it.dueDate?.let { date ->
        today in date..(it.endDate ?: date)
    } == true else it.deleted == showTrash }

    fun edit(update: suspend () -> Unit) {
        scope.launch {
            try {
                update()
                cloud.afterTodoEdit()
                error = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (overview) "今日日程" else if (showTrash) "最近删除" else "待办", style = MaterialTheme.typography.headlineSmall)
            when {
                onBack != null -> TextButton(onClick = onBack) { Text("返回") }
                showTrash -> TextButton(onClick = { showTrash = false }) { Text("返回待办") }
                else -> Button(onClick = { selected = null; editing = true }) { Text("添加待办") }
            }
        }
        if (!overview && !showTrash) TextButton(onClick = { showTrash = true }) { Text("最近删除") }
        if (error) Text("操作失败，请重试。", color = MaterialTheme.colorScheme.error)
        if (displayed.isEmpty()) Text(if (showTrash) "没有已删除的待办" else "暂无待办")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(displayed, key = { it.id }) { item ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!item.deleted) Checkbox(item.completed, onCheckedChange = { checked ->
                                edit { store.complete(item.id, checked) }
                            })
                            Column(Modifier.weight(1f).clickable(enabled = !item.deleted) { selected = item; editing = true }) {
                                Text(item.title, style = MaterialTheme.typography.bodyLarge)
                                val date = listOfNotNull(item.dueDate, item.startTime, item.location.takeIf(String::isNotBlank))
                                if (date.isNotEmpty()) Text(date.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                item.group?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                            }
                            if (item.deleted) TextButton(onClick = { edit { store.restore(item.id) } }) { Text("恢复") }
                            TextButton(onClick = { askingDelete = item }) { Text(if (item.deleted) "彻底删除" else "删除") }
                        }
                        for (child in item.children.filter { !item.deleted }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(child.completed, onCheckedChange = { checked ->
                                    edit { store.completeChild(child.id, checked) }
                                })
                                Text(child.description)
                            }
                        }
                    }
                }
            }
        }
    }

    val deleting = askingDelete
    if (deleting != null) AlertDialog(onDismissRequest = { askingDelete = null },
        title = { Text(if (deleting.deleted) "彻底删除待办" else "删除待办") }, text = { Text(deleting.title) },
        confirmButton = { TextButton(onClick = {
            askingDelete = null
            edit { store.delete(deleting.id, deleting.deleted) }
        }) { Text("删除") } }, dismissButton = { TextButton(onClick = { askingDelete = null }) { Text("取消") } })

    if (editing) {
        val item = selected
        var title by remember(item) { mutableStateOf(item?.title.orEmpty()) }
        var date by remember(item) { mutableStateOf(item?.dueDate.orEmpty()) }
        var location by remember(item) { mutableStateOf(item?.location.orEmpty()) }
        var notes by remember(item) { mutableStateOf(item?.notes.orEmpty()) }
        val validDate = date.isBlank() || runCatching { LocalDate.parse(date.trim()).toString() == date.trim() }.getOrDefault(false)
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(if (item == null) "添加待办" else "编辑待办") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("标题") }, singleLine = true)
                OutlinedTextField(date, { date = it }, label = { Text("日期（YYYY-MM-DD）") }, singleLine = true, isError = !validDate)
                OutlinedTextField(location, { location = it }, label = { Text("地点") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("备注") }, maxLines = 4)
            } }, confirmButton = { TextButton(enabled = title.isNotBlank() && validDate, onClick = {
                editing = false
                edit { store.edit(item?.id, title.trim(), date.trim().takeIf(String::isNotEmpty), location, notes) }
            }) { Text("保存") } }, dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } })
    }
}

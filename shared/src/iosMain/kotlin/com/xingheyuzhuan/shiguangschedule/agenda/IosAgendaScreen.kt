package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.IosCloudSync
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.service.requestCourseNotificationPermission
import com.xingheyuzhuan.shiguangschedule.tool.FileManagerCallbacks
import com.xingheyuzhuan.shiguangschedule.tool.rememberFileManager
import com.xingheyuzhuan.shiguangschedule.ui.formatCourseNameForDisplay
import com.xingheyuzhuan.shiguangschedule.ui.today.CalendarCoursesViewModel
import com.xingheyuzhuan.shiguangschedule.ui.today.CourseDisplayModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Clock

private data class AgendaEdit(val item: IosTodo?, val draft: IosTodoDraft)

private enum class AgendaSort(val label: String) {
    Due("按截止时间"), Created("按创建时间"), Title("按标题")
}

internal data class IosOverviewActions(val onCourse: (String) -> Unit, val onBack: () -> Unit)

@Composable
internal fun IosAgendaScreen(
    cloud: IosCloudSync,
    onSelectionModeChanged: (Boolean) -> Unit,
    overview: IosOverviewActions? = null,
    requestedTodoId: Long? = null,
    onRequestedTodoOpened: () -> Unit = {}
) {
    val store = cloud.todos
    val data by store.snapshot.collectAsState()
    val scope = rememberCoroutineScope()
    var editRequest by remember { mutableStateOf<AgendaEdit?>(null) }
    var askingDelete by remember { mutableStateOf<List<IosTodo>>(emptyList()) }
    var showTrash by rememberSaveable { mutableStateOf(false) }
    var groupId by rememberSaveable { mutableStateOf<Long?>(null) }
    var filterUngrouped by rememberSaveable { mutableStateOf(false) }
    var editingGroups by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<Long>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(AgendaSort.Due.name) }
    var descending by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showCompleted by rememberSaveable { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var inputText by remember { mutableStateOf<String?>(null) }
    var mergeTitle by remember { mutableStateOf<String?>(null) }
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val photoPicker = rememberFileManager(FileManagerCallbacks(onImagePicked = { image ->
        if (image != null) scope.launch {
            try {
                val text = recognizeAgendaImage(image)
                if (text.isBlank()) error = "没有识别到文字。"
                else inputText = text
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "图片识别失败，请换一张图片重试。"
            }
        }
    }))
    var dayKey by rememberSaveable { mutableStateOf(today.toString()) }
    val day = LocalDate.parse(dayKey)
    val notifySelection by rememberUpdatedState(onSelectionModeChanged)
    LaunchedEffect(selected != null) { notifySelection(selected != null) }
    DisposableEffect(Unit) { onDispose { notifySelection(false) } }
    LaunchedEffect(data.groups) {
        if (groupId != null && data.groups.none { it.id == groupId }) groupId = null
    }
    LaunchedEffect(requestedTodoId, data.todos) {
        val item = data.todos.firstOrNull { it.id == requestedTodoId && !it.deleted }
        if (item != null) {
            showTrash = false
            selected = null
            editRequest = AgendaEdit(item, item.draft)
            onRequestedTodoOpened()
        }
    }

    suspend fun changeAndRefresh(update: suspend () -> Unit) {
        try {
            error = null
            update()
            cloud.afterTodoEdit()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "操作失败，请检查输入后重试。"
        }
    }
    fun change(update: suspend () -> Unit) { scope.launch { changeAndRefresh(update) } }
    fun sendCalendar(todos: List<IosTodo>) {
        scope.launch {
            try {
                val count = cloud.agendaCalendar.send(todos)
                notice = when (count) {
                    null -> "请在系统设置中允许访问日历。"
                    0 -> "请选择有日期的待办。"
                    else -> "已同步 $count 项至系统日历。"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "系统日历同步失败。"
            }
        }
    }

    val visible = remember(data) { data.visibleTodos() }
    val displayed = remember(data, visible, showTrash, groupId, filterUngrouped, overview, day, sort, descending, query, showCompleted) {
        val rows = if (showTrash) data.todos.filter(IosTodo::deleted) else visible
        val filtered = rows.filter { row ->
            if (overview != null) row.covers(dayKey) else {
                val matchesGroup = if (filterUngrouped) row.draft.groupId == null else groupId == null || row.draft.groupId == groupId
                (showTrash || matchesGroup && (showCompleted || !row.completed)) &&
                    (query.isBlank() || listOf(row.title, row.location, row.notes, row.group.orEmpty()).any {
                        it.contains(query.trim(), ignoreCase = true)
                    } || row.children.any { it.description.contains(query.trim(), ignoreCase = true) })
            }
        }
        val order = when (AgendaSort.valueOf(sort)) {
            AgendaSort.Due -> compareBy<IosTodo> { it.dueDate == null }.thenBy { it.dueDate }.thenBy { it.startTime }
            AgendaSort.Created -> compareBy { it.createdAt }
            AgendaSort.Title -> compareBy { it.title.lowercase() }
        }
        val withinSection = if (descending) order.reversed() else order
        filtered.sortedWith(compareByDescending<IosTodo> { it.draft.pinned }.thenBy { it.completed }
            .thenComparator(withinSection::compare).thenByDescending { it.id })
    }
    var courses: List<CourseDisplayModel> = emptyList()
    if (overview != null) {
        val courseViewModel: CalendarCoursesViewModel = koinViewModel()
        val dayCourses by remember(courseViewModel, day) { courseViewModel.observeCourses(day) }.collectAsState(emptyList())
        courses = dayCourses
        LaunchedEffect(day) {
            if (store.prepareCalendar(day)) cloud.afterTodoEdit()
        }
    }

    val selectedRows = displayed.filter { it.id in selected.orEmpty() }
    val byTime = remember(overview, courses, displayed, dayKey) {
        if (overview == null) emptyList() else (
            displayed.map { AgendaTimelineRow.Task(it, dayKey) } + courses.map { AgendaTimelineRow.Course(it) }
        ).sortedWith(compareBy<AgendaTimelineRow> { it.time != null }.thenBy { it.time })
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                selected != null -> "已选 ${selectedRows.size} 项"
                showTrash -> "最近删除"
                overview != null -> "总览"
                else -> "日程"
            }, style = MaterialTheme.typography.headlineSmall)
            if (selected != null) TextButton({ selected = null }) { Text("取消选择") }
            else if (showTrash) TextButton({ showTrash = false }) { Text("返回日程") }
            else Button({ editRequest = AgendaEdit(null, IosTodoDraft(dueDate = dayKey.takeIf { overview != null })) }) {
                Text("添加待办")
            }
        }
        if (overview != null) {
            AgendaCalendar(day, today, visible, { dayKey = it.toString() }, overview.onBack)
        } else if (selected == null) {
            if (!showTrash) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("搜索待办") })
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box {
                    TextButton({ showMenu = true }) { Text("更多") }
                    DropdownMenu(showMenu, { showMenu = false }) {
                        AgendaSort.entries.forEach { order ->
                            DropdownMenuItem(text = { Text(order.label) }, onClick = {
                                sort = order.name
                                showMenu = false
                            })
                        }
                        DropdownMenuItem(text = { Text(if (descending) "改为升序" else "改为降序") }, onClick = {
                            descending = !descending
                            showMenu = false
                        })
                        if (!showTrash) {
                            DropdownMenuItem(text = { Text(if (showCompleted) "隐藏已完成" else "显示已完成") }, onClick = {
                                showCompleted = !showCompleted
                                showMenu = false
                            })
                            DropdownMenuItem(text = { Text("管理分组") }, onClick = {
                                editingGroups = true
                                showMenu = false
                            })
                            DropdownMenuItem(text = { Text("文字识别") }, onClick = {
                                showMenu = false
                                inputText = ""
                            })
                            DropdownMenuItem(text = { Text("图片识别") }, onClick = {
                                showMenu = false
                                photoPicker.pickImage()
                            })
                            DropdownMenuItem(text = { Text("最近删除") }, onClick = {
                                showTrash = true
                                query = ""
                                showMenu = false
                            })
                        }
                    }
                }
                TextButton({ selected = emptySet() }, enabled = displayed.isNotEmpty()) { Text("选择") }
            }
            if (!showTrash && data.groups.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(groupId == null && !filterUngrouped, {
                        groupId = null
                        filterUngrouped = false
                    }, { Text("全部") })
                    FilterChip(filterUngrouped, {
                        groupId = null
                        filterUngrouped = true
                    }, { Text("未分组") })
                    data.groups.forEach { group ->
                        FilterChip(groupId == group.id, {
                            groupId = group.id
                            filterUngrouped = false
                        }, { Text(group.name) })
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton({ selected = displayed.map(IosTodo::id).toSet() }) { Text("全选") }
                if (showTrash) TextButton(enabled = selectedRows.isNotEmpty(), onClick = {
                    change { selectedRows.forEach { store.restore(it.id) } }
                    selected = null
                }) { Text("恢复") }
                else {
                    TextButton(enabled = selectedRows.isNotEmpty(), onClick = {
                        change { selectedRows.forEach { store.complete(it.id, true) } }
                        selected = null
                    }) { Text("完成") }
                    TextButton(enabled = selectedRows.isNotEmpty(), onClick = {
                        change { selectedRows.forEach { store.complete(it.id, false) } }
                        selected = null
                    }) { Text("取消完成") }
                    TextButton(enabled = selectedRows.any { it.dueDate != null }, onClick = {
                        sendCalendar(selectedRows)
                    }) { Text("系统日历") }
                    TextButton(enabled = selectedRows.isNotEmpty(), onClick = {
                        change { store.duplicate(selectedRows.map(IosTodo::id)) }
                        selected = null
                    }) { Text("复制") }
                    TextButton(enabled = selectedRows.size > 1, onClick = { mergeTitle = "" }) { Text("合并") }
                }
                TextButton(enabled = selectedRows.isNotEmpty(), onClick = { askingDelete = selectedRows }) {
                    Text(if (showTrash) "彻底删除" else "删除")
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (displayed.isEmpty() && courses.isEmpty()) {
            Text(if (showTrash) "没有已删除的待办" else if (overview != null) "当天没有课程或待办" else "暂无待办")
        }
        val onRow: (IosTodo) -> Unit = { row ->
            val active = selected
            if (active != null) selected = if (row.id in active) active - row.id else active + row.id
            else if (!row.deleted) editRequest = AgendaEdit(row, row.draft)
        }
        val taskCard: @Composable (IosTodo) -> Unit = { row ->
            AgendaTaskCard(row, selected?.contains(row.id), { onRow(row) },
                { state -> change { store.complete(row.id, state) } },
                { id, state -> change { store.completeChild(id, state) } },
                { change { store.restore(row.id) } }, { askingDelete = listOf(row) })
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 104.dp)) {
            if (overview == null) items(displayed, key = { it.id }) { taskCard(it) }
            else items(byTime, key = { it.key }) { entry ->
                when (entry) {
                    is AgendaTimelineRow.Task -> taskCard(entry.item)
                    is AgendaTimelineRow.Course -> AgendaCourseCard(entry.model, overview.onCourse)
                }
            }
        }
    }

    editRequest?.let { request ->
        IosAgendaEditor(request.item, request.draft, data.groups, today,
            onDismiss = { editRequest = null },
            onSendCalendar = request.item?.takeIf { it.dueDate != null }?.let { row -> { sendCalendar(listOf(row)) } },
            onSave = { draft, children ->
                editRequest = null
                change {
                    store.save(request.item?.id, draft, children)
                    if (draft.reminder != null && !requestCourseNotificationPermission()) {
                        error = "请在系统设置中允许通知。"
                    }
                }
            })
    }
    inputText?.let { recognized ->
        AlertDialog(onDismissRequest = { inputText = null }, title = { Text("识别日程文字") }, text = {
            OutlinedTextField(recognized, { inputText = it }, label = { Text("粘贴文字或核对图片识别结果") }, maxLines = 8)
        }, confirmButton = {
            TextButton(enabled = recognized.isNotBlank(), onClick = {
                editRequest = AgendaEdit(null, agendaDraftFromText(recognized, today))
                inputText = null
            }) { Text("生成待办") }
        }, dismissButton = { TextButton({ inputText = null }) { Text("取消") } })
    }
    mergeTitle?.let { title ->
        AlertDialog(onDismissRequest = { mergeTitle = null }, title = { Text("合并为子待办") }, text = {
            Column {
                OutlinedTextField(title, { mergeTitle = it }, label = { Text("新待办标题") }, singleLine = true)
                Text("原待办会移到最近删除，仍可恢复。")
            }
        }, confirmButton = {
            TextButton(enabled = title.isNotBlank() && selectedRows.size > 1, onClick = {
                change { store.merge(selectedRows.map(IosTodo::id), title) }
                mergeTitle = null
                selected = null
            }) { Text("合并") }
        }, dismissButton = { TextButton({ mergeTitle = null }) { Text("取消") } })
    }
    if (askingDelete.isNotEmpty()) {
        val rows = askingDelete
        val repeating = rows.singleOrNull()?.takeIf { !it.deleted && it.seriesId != null }
        AlertDialog(onDismissRequest = { askingDelete = emptyList() },
            title = { Text(if (rows.all(IosTodo::deleted)) "彻底删除待办" else "删除待办") },
            text = {
                Column {
                    Text(if (rows.size == 1) rows.single().title else "删除已选择的 ${rows.size} 项待办？")
                    if (repeating != null) TextButton({
                        askingDelete = emptyList()
                        selected = null
                        change { store.deleteSeries(repeating.id) }
                    }) { Text("删除整个重复系列") }
                }
            },
            confirmButton = { TextButton({
                askingDelete = emptyList()
                selected = null
                change { rows.forEach { store.delete(it.id, it.deleted) } }
            }) { Text("删除") } }, dismissButton = { TextButton({ askingDelete = emptyList() }) { Text("取消") } })
    }
    if (editingGroups) AgendaGroupEditor(data.groups, { editingGroups = false },
        { group, name -> change { store.saveGroup(group?.id, name, group?.color ?: 0L) } },
        { id -> change { store.deleteGroup(id) } },
        { id, step -> change { store.moveGroup(id, step) } })
}

@Composable
private fun AgendaTaskCard(
    item: IosTodo,
    selected: Boolean?,
    onOpen: () -> Unit,
    onComplete: (Boolean) -> Unit,
    onChild: (Long, Boolean) -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selected != null) Checkbox(selected, { onOpen() })
                else if (!item.deleted) Checkbox(item.completed, onComplete)
                Column(Modifier.weight(1f).clickable(enabled = selected != null || !item.deleted) { onOpen() }) {
                    Text(item.title, style = MaterialTheme.typography.bodyLarge)
                    val date = listOfNotNull(item.dueDate, item.endDate, item.startTime, item.endTime,
                        item.location.takeIf(String::isNotBlank)).joinToString(" · ")
                    if (date.isNotEmpty()) Text(date, style = MaterialTheme.typography.bodySmall)
                    val tags = listOfNotNull(item.group, item.rule?.frequency?.label, "置顶".takeIf { item.draft.pinned })
                    if (tags.isNotEmpty()) Text(tags.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                }
                if (selected == null) {
                    if (item.deleted) TextButton(onRestore) { Text("恢复") }
                    TextButton(onDelete) { Text(if (item.deleted) "彻底删除" else "删除") }
                }
            }
            if (!item.deleted && selected == null) for (child in item.children) {
                Row(Modifier.padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(child.completed, { onChild(child.id, it) })
                    Text(child.description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private sealed interface AgendaTimelineRow {
    val key: String
    val time: String?
    data class Task(val item: IosTodo, val day: String) : AgendaTimelineRow {
        override val key get() = "todo/${item.id}"
        override val time get() = item.startTime.takeIf { item.dueDate == day } ?: item.endTime.takeIf { item.endDate == day }
    }
    data class Course(val model: CourseDisplayModel) : AgendaTimelineRow {
        override val key get() = "course/${model.course.id}"
        override val time get() = model.startTime
    }
}

@Composable
private fun AgendaCourseCard(model: CourseDisplayModel, open: (String) -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { open(model.course.id) }) {
        Column(Modifier.padding(14.dp)) {
            Text(formatCourseNameForDisplay(model.course.name), style = MaterialTheme.typography.titleMedium)
            val time = listOfNotNull(model.startTime, model.endTime).joinToString("–")
            val details = listOf(time, model.course.position, model.course.teacher).filter(String::isNotBlank)
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AgendaCalendar(selected: LocalDate, today: LocalDate, todos: List<IosTodo>,
                           onSelect: (LocalDate) -> Unit, onBack: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val first = LocalDate(selected.year, selected.monthNumber, 1)
    val start = if (expanded) first.plus(1 - first.dayOfWeek.isoDayNumber, DateTimeUnit.DAY)
    else selected.plus(1 - selected.dayOfWeek.isoDayNumber, DateTimeUnit.DAY)
    val dates = remember(start, expanded) { List(if (expanded) 42 else 7) { start.plus(it, DateTimeUnit.DAY) } }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        TextButton({ onSelect(selected.plus(-1, if (expanded) DateTimeUnit.MONTH else DateTimeUnit.WEEK)) }) { Text("上一页") }
        TextButton({ expanded = !expanded }) { Text("${selected.year}年${selected.monthNumber}月") }
        TextButton({ onSelect(selected.plus(1, if (expanded) DateTimeUnit.MONTH else DateTimeUnit.WEEK)) }) { Text("下一页") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        "一二三四五六日".forEach { Text(it.toString(), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
    }
    for (week in dates.chunked(7)) Row(Modifier.fillMaxWidth()) {
        week.forEach { date ->
            val hasTasks = todos.any { it.covers(date.toString()) }
            val color = if (date == selected) MaterialTheme.colorScheme.primary
            else if (date.month != selected.month) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
            TextButton(onClick = { onSelect(date) }, modifier = Modifier.weight(1f)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(date.dayOfMonth.toString(), color = color)
                    if (hasTasks) Text("•", color = color, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(onBack) { Text("日程首页") }
        Text(selected.toString(), style = MaterialTheme.typography.labelLarge)
        TextButton({ onSelect(today) }) { Text("今天") }
    }
}

@Composable
private fun AgendaGroupEditor(groups: List<IosAgendaGroup>, dismiss: () -> Unit,
                              save: (IosAgendaGroup?, String) -> Unit, delete: (Long) -> Unit,
                              move: (Long, Int) -> Unit) {
    var group by remember { mutableStateOf<IosAgendaGroup?>(null) }
    var name by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text("管理分组") }, text = {
        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            for ((index, entry) in groups.withIndex()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton({
                    group = entry
                    name = entry.name
                }, Modifier.weight(1f)) { Text(entry.name) }
                TextButton(enabled = index > 0, onClick = { move(entry.id, -1) }) { Text("上移") }
                TextButton(enabled = index + 1 < groups.size, onClick = { move(entry.id, 1) }) { Text("下移") }
                TextButton({ delete(entry.id) }) { Text("删除") }
            }
            OutlinedTextField(name, { name = it }, label = { Text(if (group == null) "新分组名称" else "修改名称") },
                singleLine = true)
            TextButton(enabled = name.isNotBlank() && groups.none { it.id != group?.id && it.name == name.trim() },
                onClick = {
                    save(group, name)
                    group = null
                    name = ""
                }) { Text("保存分组") }
        }
    }, confirmButton = { TextButton(dismiss) { Text("完成") } })
}

package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.nevoit.cresto.feature.recognition.AiTodoExtractor
import com.nevoit.cresto.data.utils.EventItem
import com.nevoit.cresto.feature.settings.util.SettingsManager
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopCloudSync
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft
import com.xingheyuzhuan.shiguangschedule.service.requestCourseNotificationPermission
import com.xingheyuzhuan.shiguangschedule.tool.selectFile
import com.xingheyuzhuan.shiguangschedule.ui.theme.LocalIsDarkTheme
import org.jetbrains.compose.resources.getString
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import shiguangschedule.shared.generated.resources.*

private data class AgendaEdit(val item: DesktopTodo?, val draft: DesktopTodoDraft, val recognized: AgendaReviewItem<DesktopTodoDraft>? = null)

internal data class DesktopOverviewActions(
    val day: java.time.LocalDate,
    val setDay: (java.time.LocalDate) -> Unit,
    val search: String,
    val open: (String) -> Unit,
    val add: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DesktopAgendaScreen(
    cloud: DesktopCloudSync,
    onSelectionModeChanged: (Boolean) -> Unit,
    overview: DesktopOverviewActions? = null,
    requestedTodoId: Long? = null,
    onRequestedTodoOpened: () -> Unit = {},
    addRequested: Boolean = false,
    requestedDate: String? = null,
    searchRequested: Long = 0L,
    onSearchOpened: () -> Unit = {},
    onAddOpened: () -> Unit = {},
    chooseRecognitionImage: () -> File? = { selectFile(false, extensions = listOf("png", "jpg", "jpeg", "webp", "gif")) }
) {
    val store = cloud.todos
    val data by store.snapshot.collectAsState()
    val calendarWarning by cloud.agendaCalendarWarning.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val editor = remember { AgendaEditorState<AgendaEdit>() }
    var askingDelete by remember { mutableStateOf<List<DesktopTodo>>(emptyList()) }
    var showTrash by rememberSaveable { mutableStateOf(false) }
    var groupId by rememberSaveable { mutableStateOf<Long?>(null) }
    var filterUngrouped by rememberSaveable { mutableStateOf(false) }
    var editingGroups by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<Long>?>(null) }
    val agendaPrefs by cloud.agendaPreferences.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(searchRequested) {
        if (searchRequested != 0L) {
            showTrash = false
            selected = null
            searching = true
            onSearchOpened()
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val sort = agendaPrefs.sort
    val descending = agendaPrefs.descending
    var showMenu by remember { mutableStateOf(false) }
    var openSwipe by remember { mutableStateOf<Long?>(null) }
    var showPinned by rememberSaveable { mutableStateOf(true) }
    var showCompleted by rememberSaveable { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var extracted by remember { mutableStateOf<List<AgendaReviewItem<DesktopTodoDraft>>>(emptyList()) }
    var extractionJob by remember { mutableStateOf<Job?>(null) }
    var extractionNotice by remember { mutableStateOf<String?>(null) }
    var recognizedImageText by remember { mutableStateOf<String?>(null) }
    var reviewSaving by remember { mutableStateOf(false) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    var mergeTitle by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())) }
    val today = now.date
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        }
    }
    val dayKey = overview?.day?.toString() ?: today.toString()
    val filter = DesktopAgendaFilter(groupId, filterUngrouped, if (searching) query.trim() else "")
    LaunchedEffect(overview?.day, filter, showTrash) {
        selected = null
        openSwipe = null
    }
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
            editor.request = AgendaEdit(item, item.draft)
            onRequestedTodoOpened()
        }
    }

    suspend fun changeAndRefresh(update: suspend () -> Unit): Boolean {
        return try {
            error = null
            cloud.exclusive { update(); cloud.afterTodoEdit() }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "操作失败，请检查输入后重试。"
            false
        }
    }
    fun change(update: suspend () -> Unit) { scope.launch { changeAndRefresh(update) } }
    fun sendCalendar(todos: List<DesktopTodo>) {
        scope.launch {
            try {
                val export = withContext(Dispatchers.IO) { cloud.agendaCalendar.send(todos) }
                notice = when {
                    export == null -> "请选择有日期的待办。"
                    export.opened -> "已生成 ${export.count} 项日历事件，请在日历应用中确认导入。"
                    else -> "已生成 ICS。请在日历应用中选择并导入 ${export.file}。"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "无法生成 ICS 日历文件。"
            }
        }
    }

    val visible = remember(data) { data.visibleTodos() }
    val displayed = remember(data, visible, showTrash, filter, overview?.day, overview?.search, sort, descending) {
        when {
            showTrash -> sortAgendaRows(data.todos.filter(DesktopTodo::deleted), sort, descending)
            overview != null -> visible.filter { it.matchesOverview(dayKey, overview.search) }
            else -> sortAgendaRows(visible.filter(filter::includes), sort, descending)
        }
    }
    val selectedRows = displayed.filter { it.id in selected.orEmpty() }
    val color = MaterialTheme.colorScheme
    val actionBackground = color.onBackground.copy(alpha = if (LocalIsDarkTheme.current) .1f else .05f)
        .compositeOver(color.background)
    fun openNew() {
        editor.request = AgendaEdit(null, filter.newDraft(dayKey))
    }
    LaunchedEffect(addRequested) {
        if (addRequested) {
            showTrash = false
            selected = null
            editor.request = AgendaEdit(null, filter.newDraft(requestedDate ?: dayKey))
            onAddOpened()
        }
    }
    fun toggleRow(item: DesktopTodo) {
        selected = selected.orEmpty().let { if (item.id in it) it - item.id else it + item.id }
    }
    val homeCard: @Composable (DesktopTodo) -> Unit = { row ->
        AgendaHomeCard(
            row, selected?.contains(row.id), today, now.time, overview == null && agendaPrefs.markToday, agendaPrefs.markOverdue,
            openSwipe, { openSwipe = it },
            onOpen = {
                when {
                    selected != null -> toggleRow(row)
                    overview != null -> overview.open("t-${row.id}")
                    else -> editor.request = AgendaEdit(row, row.draft)
                }
            },
            onLongClick = { openSwipe = null; toggleRow(row) },
            onComplete = { state ->
                change {
                    store.complete(row.id, state)
                    if (state && agendaPrefs.completionSound) {
                        playCompletionSound()
                    }
                }
            },
            onDelete = {
                openSwipe = null
                scope.launch {
                    if (changeAndRefresh { store.delete(row.id, hard = false) } &&
                        snackbar.showSnackbar("已移到最近删除", actionLabel = "撤销", withDismissAction = true) ==
                            SnackbarResult.ActionPerformed
                    ) {
                        changeAndRefresh { store.restore(row.id) }
                    }
                }
            },
            onDeleteSeries = if (row.seriesId != null) ({ askingDelete = listOf(row) }) else null,
            onPin = {
                openSwipe = null
                change { store.setPinned(row.id, !row.draft.pinned) }
            },
            showDate = overview == null || row.startTime != null && row.dueDate == dayKey ||
                row.endTime != null && (row.endDate ?: row.dueDate) == dayKey
        )
    }
    Column(Modifier.fillMaxSize().background(color.background).statusBarsPadding()) {
        if (overview == null || selected != null) Row(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            when {
                selected != null -> {
                    AgendaIconButton(Res.drawable.agenda_cross, "退出选择模式", { selected = null }, background = actionBackground)
                    Text("已选 ${selectedRows.size} 项", color = color.onSurface)
                    AgendaIconButton(Res.drawable.agenda_square_dashed, "全选", {
                        selected = if (selectedRows.size == displayed.size) emptySet() else displayed.map(DesktopTodo::id).toSet()
                    }, background = actionBackground)
                }
                showTrash -> {
                    AgendaIconButton(Res.drawable.agenda_cross, "返回日程", { showTrash = false }, background = actionBackground)
                    Text("最近删除", color = color.onSurface, style = MaterialTheme.typography.titleLarge)
                    AgendaIconButton(Res.drawable.agenda_square_dashed, "选择待办", { selected = emptySet() }, background = actionBackground)
                }
                else -> {
                    Box {
                        Row(Modifier.background(actionBackground, CircleShape)) {
                            AgendaIconButton(Res.drawable.agenda_magnifying_glass, "搜索当前列表", {
                                openSwipe = null
                                searching = true
                            })
                            AgendaIconButton(Res.drawable.agenda_sort, "排序", { showMenu = true })
                        }
                        if (showMenu) AgendaSortPopup(sort, descending,
                            { cloud.agendaPreferences.setSort(it) }, { cloud.agendaPreferences.setDescending(it) },
                            { showMenu = false })
                    }
                    Box {
                        AgendaIconButton(Res.drawable.agenda_add_large, "添加新待办事项", ::openNew, background = actionBackground)
                    }
                }
            }
        }
        AnimatedVisibility(searching && overview == null && !showTrash && selected == null) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                AgendaSearch(query, { query = it }, {
                    searching = false
                    query = ""
                    keyboard?.hide()
                })
            }
        }
        if (selected != null) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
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
                    Box {
                        var flags by remember { mutableStateOf(false) }
                        TextButton(enabled = selectedRows.isNotEmpty(), onClick = { flags = true }) { Text("标记") }
                        DropdownMenu(expanded = flags, onDismissRequest = { flags = false }) {
                            desktopFlagLabels.forEachIndexed { index, label ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    flags = false
                                    val ids = selectedRows.map(DesktopTodo::id)
                                    if (ids.isNotEmpty()) change { store.flagSelected(ids, index.toLong()) }
                                    selected = null
                                })
                            }
                        }
                    }
                    TextButton(enabled = selectedRows.any { it.dueDate != null }, onClick = {
                        sendCalendar(selectedRows)
                    }) { Text("生成 ICS") }
                    TextButton(enabled = selectedRows.isNotEmpty(), onClick = {
                        change { store.duplicate(selectedRows.map(DesktopTodo::id)) }
                        selected = null
                    }) { Text("复制") }
                    TextButton(enabled = selectedRows.size > 1, onClick = { mergeTitle = "" }) { Text("合并") }
                }
                TextButton(enabled = selectedRows.isNotEmpty(), onClick = { askingDelete = selectedRows }) {
                    Text(if (showTrash) "彻底删除" else "删除")
                }
            }
        }
        error?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = color.error) }
        notice?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall) }
        calendarWarning?.let {
            Text(it, color = color.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (overview != null) {
            Box(Modifier.weight(1f)) {
                com.xingheyuzhuan.shiguangschedule.windows.DayOverviewContent(
                    cloud, overview.day, overview.setDay, overview.search, overview.open, overview.add, homeCard
                )
            }
        } else LazyColumn(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 104.dp)
        ) {
            when {
                showTrash -> items(displayed, key = { it.id }) { row ->
                    Box(Modifier.padding(horizontal = 12.dp)) {
                        AgendaTaskCard(row, selected?.contains(row.id), { if (selected != null) toggleRow(row) },
                            {}, { _, _ -> }, { change { store.restore(row.id) } }, { askingDelete = listOf(row) })
                    }
                }
                else -> {
                    item("filters") {
                        AgendaGroupBar(data.groups, if (filterUngrouped) 0L else groupId, { filter ->
                            groupId = filter?.takeUnless { it == 0L }
                            filterUngrouped = filter == 0L
                            openSwipe = null
                        }, {
                            keyboard?.hide()
                            editingGroups = true
                        })
                    }
                    val pinned = displayed.filter { it.draft.pinned }
                    val incomplete = displayed.filter { !it.draft.pinned && !it.completed }
                    val completed = displayed.filter { !it.draft.pinned && it.completed }
                    if (pinned.isNotEmpty()) {
                        item("pinned") { AgendaSectionHeader("置顶", showPinned) { showPinned = !showPinned } }
                        if (showPinned) items(pinned, key = { it.id }) { homeCard(it) }
                    }
                    if (incomplete.isNotEmpty()) item("incomplete") { AgendaSectionHeader("未完成") }
                    items(incomplete, key = { it.id }) { homeCard(it) }
                    if (completed.isNotEmpty()) {
                        item("completed") { AgendaSectionHeader("已完成", showCompleted) { showCompleted = !showCompleted } }
                        if (showCompleted) items(completed, key = { it.id }) { homeCard(it) }
                    }
                }
            }
        }
        SnackbarHost(snackbar)
    }

    fun extract(action: suspend () -> List<EventItem>) {
        if (extractionJob != null) return
        if (SettingsManager.aiApiKey.isBlank()) {
            extractionNotice = "请先在「设置 → 日程设置 → 待办识别 API」填写 API Key，并核对识别服务和模型。"
            return
        }
        extractionNotice = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val results = action()
                if (results.isEmpty()) extractionNotice = "没有识别到可用的待办。"
                else {
                    editor.request = null
                    recognizedImageText = null
                    reviewError = null
                    extracted = results.map { AgendaReviewItem(it.toDraft(data.groups), it.subTasks, it.isCompleted) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                extractionNotice = "识别失败，请检查网络、接口地址或模型是否支持此输入。"
            } finally {
                if (extractionJob == coroutineContext.job) extractionJob = null
            }
        }
        extractionJob = job
        job.start()
    }
    fun readImageLocally() {
        if (extractionJob != null) return
        val file = chooseRecognitionImage() ?: return
        extractionNotice = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                recognizedImageText = recognizeAgendaImage(file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                extractionNotice = "系统文字识别失败，请检查 Windows 语言包。"
            } finally {
                if (extractionJob == coroutineContext.job) extractionJob = null
            }
        }
        extractionJob = job
        job.start()
    }

    editor.request?.let { request ->
        LaunchedEffect(request) { notice = null }
        val item = request.item?.let { old -> data.todos.firstOrNull { it.id == old.id } ?: old }
        DesktopAgendaEditor(item, request.draft, data.groups, today,
            prefilledChildren = request.recognized?.children.orEmpty(),
            saving = editor.saving, saveError = error.takeIf { editor.failed },
            onExtractText = { text ->
                extract { AiTodoExtractor().extractFromText(text, data.groups.map { it.name }).items }
            },
            onExtractImage = {
                chooseRecognitionImage()?.let { file ->
                    extract {
                        AiTodoExtractor().extractFromImage(asDataUrl(file), availableGroups = data.groups.map { it.name }).items
                    }
                }
            },
            showRecognition = request.item == null && request.recognized == null,
            recognizedImageText = recognizedImageText,
            extracting = extractionJob != null,
            onCancelExtraction = { extractionJob?.cancel(); extractionJob = null },
            extractionNotice = extractionNotice,
            onReadImageLocally = ::readImageLocally,
            onDraftFromLocalText = { text ->
                recognizedImageText = null
                editor.request = AgendaEdit(null, agendaDraftFromText(text, today))
            },
            onDismiss = {
                if (!editor.saving) {
                    extractionJob?.cancel()
                    extractionJob = null
                    extractionNotice = null
                    recognizedImageText = null
                    editor.request = null
                }
            },
            onSendCalendar = item?.takeUnless { it.deleted }?.let { row ->
                { draft, edits -> sendCalendar(listOf(row.forCalendar(draft, edits))) }
            },
            calendarNotice = notice,
            onSave = { draft, children, repeatScope ->
                extractionJob?.cancel()
                extractionJob = null
                extractionNotice = null
                recognizedImageText = null
                editor.save(scope, request, onFailure = {
                    error = if (editor.request === request) "保存失败，内容已保留，请检查后重试。" else "待办已保存，后续刷新失败。"
                }) { committed ->
                    error = null
                    cloud.exclusive {
                        store.saveEditor(request.item?.id, draft, children, repeatScope, request.recognized?.completed == true) {
                            committed()
                            request.recognized?.let { original -> extracted = extracted.filterNot { it === original } }
                        }
                        cloud.afterTodoEdit()
                    }
                    if (draft.reminder != null && !requestCourseNotificationPermission()) error = "请在系统设置中允许通知。"
                }
            })
    }
    if (extracted.isNotEmpty() && editor.request == null && !editor.saving) {
        AgendaReviewDialog(extracted, reviewSaving, reviewError,
            label = { draft ->
                listOfNotNull(draft.title, draft.dueDate, draft.startTime, draft.endTime,
                    draft.location.takeIf(String::isNotBlank), data.groups.firstOrNull { it.id == draft.groupId }?.name)
                    .joinToString(" · ")
            },
            update = { if (!reviewSaving) { extracted = it; reviewError = null } },
            open = { if (!reviewSaving) editor.request = AgendaEdit(null, it.draft, it) },
            confirm = {
                if (reviewSaving || extracted.isEmpty()) return@AgendaReviewDialog
                val batch = extracted
                reviewSaving = true
                reviewError = null
                scope.launch {
                    try {
                        cloud.exclusive {
                            store.saveReviewed(batch) { extracted = emptyList() }
                            cloud.afterTodoEdit()
                        }
                        if (batch.any { it.draft.reminder != null } && !requestCourseNotificationPermission()) {
                            error = "请在系统设置中允许通知。"
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (extracted.isNotEmpty()) reviewError = getString(Res.string.agenda_review_save_failed)
                        else error = getString(Res.string.agenda_review_refresh_failed)
                    } finally {
                        reviewSaving = false
                    }
                }
            })
    }
    mergeTitle?.let { title ->
        AlertDialog(onDismissRequest = { mergeTitle = null }, title = { Text("合并为子待办") }, text = {
            Column {
                OutlinedTextField(title, { mergeTitle = it }, label = { Text("新待办标题") }, singleLine = true)
                Text("原待办会移到最近删除，仍可恢复。")
            }
        }, confirmButton = {
            TextButton(enabled = title.isNotBlank() && selectedRows.size > 1, onClick = {
                change { store.merge(selectedRows.map(DesktopTodo::id), title) }
                mergeTitle = null
                selected = null
            }) { Text("合并") }
        }, dismissButton = { TextButton({ mergeTitle = null }) { Text("取消") } })
    }
    if (askingDelete.isNotEmpty()) {
        val rows = askingDelete
        val repeating = rows.singleOrNull()?.takeIf { !it.deleted && it.seriesId != null }
        AlertDialog(onDismissRequest = { askingDelete = emptyList() },
            title = { Text(if (rows.all(DesktopTodo::deleted)) "彻底删除待办" else "删除待办") },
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
    if (editingGroups) AgendaGroupEditor(
        data.groups, visible, data.todos.count(DesktopTodo::deleted),
        if (filterUngrouped) 0L else groupId, { editingGroups = false },

        onFilter = { filter ->
            groupId = filter?.takeUnless { it == 0L }
            filterUngrouped = filter == 0L
            editingGroups = false
        },
        onTrash = { editingGroups = false; showTrash = true },
        save = { group, name -> change { store.saveGroup(group?.id, name, group?.color ?: 0L) } },
        delete = { id -> change { store.deleteGroup(id) } },
        move = { id, step -> change { store.moveGroup(id, step) } })
}

@Composable
private fun AgendaTaskCard(
    item: DesktopTodo,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgendaGroupEditor(
    groups: List<DesktopAgendaGroup>,
    todos: List<DesktopTodo>,
    deletedCount: Int,
    currentFilter: Long?,
    dismiss: () -> Unit,
    onFilter: (Long?) -> Unit,
    onTrash: () -> Unit,
    save: (DesktopAgendaGroup?, String) -> Unit,
    delete: (Long) -> Unit,
    move: (Long, Int) -> Unit
) {
    val color = MaterialTheme.colorScheme
    var editing by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf<DesktopAgendaGroup?>(null) }
    var name by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<DesktopAgendaGroup?>(null) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragDistance by remember { mutableStateOf(0f) }
    val latestGroups by rememberUpdatedState(groups)
    val latestMove by rememberUpdatedState(move)
    val rowStride = with(LocalDensity.current) { 56.dp.toPx() }
    val origin = groups.indexOfFirst { it.id == draggingId }
    val dropIndex = (origin + (dragDistance / rowStride).roundToInt()).coerceIn(0, groups.lastIndex.coerceAtLeast(0))
    val counts = remember(todos) { todos.groupingBy { it.draft.groupId }.eachCount() }

    ModalBottomSheet(onDismissRequest = dismiss, containerColor = color.background) {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                AgendaIconButton(Res.drawable.agenda_cross, "关闭分组", dismiss, background = color.surface)
                Text("待办分组", style = MaterialTheme.typography.titleLarge)
                AgendaIconButton(Res.drawable.agenda_folder_plus, "新建分组", {
                    group = null
                    name = ""
                    editing = true
                }, background = color.surface)
            }
            Card(colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = color.surface)) {
                AgendaMenuRow("全部       ${todos.size}", Res.drawable.agenda_folder, currentFilter == null) { onFilter(null) }
                AgendaMenuRow("未分组       ${counts[null] ?: 0}", Res.drawable.agenda_folder, currentFilter == 0L) { onFilter(0L) }
            }
            for ((index, entry) in groups.withIndex()) androidx.compose.runtime.key(entry.id) {
                val moving = draggingId == entry.id
                val target = draggingId != null && dropIndex == index
                Card(Modifier.zIndex(if (moving) 1f else 0f).graphicsLayer {
                    if (moving) translationY = dragDistance
                }, colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = if (target) color.secondaryContainer else color.surface
                )) {
                    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            AgendaMenuRow("${entry.name}       ${counts[entry.id] ?: 0}", Res.drawable.agenda_folder,
                                currentFilter == entry.id) { onFilter(entry.id) }
                        }
                        Box(Modifier.size(42.dp, 48.dp)
                            .semantics { contentDescription = "拖动排序 ${entry.name}，也可用 Alt 加方向键" }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown || !event.isAltPressed) false
                                else when (event.key) {
                                    Key.DirectionUp -> { move(entry.id, -1); true }
                                    Key.DirectionDown -> { move(entry.id, 1); true }
                                    else -> false
                                }
                            }.focusable()
                            .pointerInput(entry.id, rowStride) {
                                var original = emptyList<DesktopAgendaGroup>()
                                detectDragGestures(
                                    onDragStart = {
                                        original = latestGroups
                                        draggingId = entry.id
                                        dragDistance = 0f
                                    },
                                    onDragCancel = { draggingId = null; dragDistance = 0f },
                                    onDragEnd = {
                                        val from = original.indexOfFirst { it.id == entry.id }
                                        if (from >= 0 && latestGroups == original) {
                                            val to = (from + (dragDistance / rowStride).roundToInt()).coerceIn(original.indices)
                                            if (to != from) latestMove(entry.id, to - from)
                                        }
                                        draggingId = null
                                        dragDistance = 0f
                                    }
                                ) { change, offset ->
                                    change.consume()
                                    dragDistance += offset.y
                                }
                            }, contentAlignment = Alignment.Center) { Text("≡", color = color.onSurfaceVariant) }
                        Box {
                            AgendaIconButton(Res.drawable.agenda_ellipsis, "管理 ${entry.name}", { actionsFor = entry.id })
                            DropdownMenu(actionsFor == entry.id, { actionsFor = null }) {
                                DropdownMenuItem(text = { Text("重命名") }, onClick = {
                                    actionsFor = null
                                    group = entry
                                    name = entry.name
                                    editing = true
                                })
                                DropdownMenuItem(text = { Text("上移") }, enabled = index > 0, onClick = {
                                    actionsFor = null
                                    move(entry.id, -1)
                                })
                                DropdownMenuItem(text = { Text("下移") }, enabled = index < groups.lastIndex, onClick = {
                                    actionsFor = null
                                    move(entry.id, 1)
                                })
                                DropdownMenuItem(text = { Text("删除") }, onClick = {
                                    actionsFor = null
                                    deleting = entry
                                })
                            }
                        }
                    }
                }
            }
            Card(colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = color.surface)) {
                AgendaMenuRow("最近删除       $deletedCount", Res.drawable.agenda_trash, onClick = onTrash)
            }
        }
    }
    if (editing) AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(if (group == null) "新建分组" else "重命名") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("分组名称") }) },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { save(group, name.trim()); editing = false }
            ) { Text("保存") }
        },
        dismissButton = { TextButton({ editing = false }) { Text("取消") } }
    )
    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除分组") },
            text = { Text(entry.name) },
            confirmButton = { TextButton({ delete(entry.id); deleting = null }) { Text("删除") } },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } }
        )
    }
}

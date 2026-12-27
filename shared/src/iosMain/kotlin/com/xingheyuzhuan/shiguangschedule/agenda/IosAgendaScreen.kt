package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlin.time.TimeSource
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.foundation.layout.navigationBarsPadding
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaSnapshot
import com.xingheyuzhuan.shiguangschedule.cloud.markedAgendaDays
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.IosCloudSync
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.service.requestCourseNotificationPermission
import com.xingheyuzhuan.shiguangschedule.tool.FileManagerCallbacks
import com.xingheyuzhuan.shiguangschedule.tool.rememberFileManager
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.ui.today.CalendarCourseCard
import com.xingheyuzhuan.shiguangschedule.ui.theme.LocalIsDarkTheme
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.stringArrayResource
import com.xingheyuzhuan.shiguangschedule.ui.today.CalendarCoursesViewModel
import com.xingheyuzhuan.shiguangschedule.ui.today.CourseDisplayModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.viewmodel.koinViewModel
import platform.Foundation.NSNotificationCenter
import kotlin.time.Clock
import shiguangschedule.shared.generated.resources.*

// A form belongs to a particular edit, not to the values of its initial draft.
private class AgendaEdit(
    val item: IosTodo?,
    val draft: IosTodoDraft,
    val recognition: RecognizedAgendaTodo? = null,
    val fromWidgetAdd: Boolean = false
)

private data class AgendaWidgetSwitch(val incoming: IosAgendaWidgetOpen, val current: AgendaEdit)

internal data class IosOverviewActions(val onCourse: (String) -> Unit, val onBack: () -> Unit)

@Composable
internal fun IosAgendaScreen(
    cloud: IosCloudSync,
    onSelectionModeChanged: (Boolean) -> Unit,
    overview: IosOverviewActions? = null,
    widgetOpen: IosAgendaWidgetOpen? = null,
    onWidgetOpenHandled: (IosAgendaWidgetOpen) -> Boolean = { true }
) {
    val store = cloud.todos
    val data by store.snapshot.collectAsState()
    val scope = rememberCoroutineScope()
    val editor = remember { AgendaEditorState<AgendaEdit>() }
    var widgetSwitch by remember { mutableStateOf<AgendaWidgetSwitch?>(null) }
    var approvedSwitch by remember { mutableStateOf<AgendaWidgetSwitch?>(null) }
    var askingDelete by remember { mutableStateOf<List<IosTodo>>(emptyList()) }
    var showTrash by rememberSaveable { mutableStateOf(false) }
    var groupId by rememberSaveable { mutableStateOf<Long?>(null) }
    var filterUngrouped by rememberSaveable { mutableStateOf(false) }
    var editingGroups by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<Long>?>(null) }
    val agendaPrefs by cloud.agendaPreferences.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val sort = agendaPrefs.sort
    val descending = agendaPrefs.descending
    var showMenu by remember { mutableStateOf(false) }
    var openSwipe by remember { mutableStateOf<Long?>(null) }
    var showPinned by rememberSaveable { mutableStateOf(true) }
    var showCompleted by rememberSaveable { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var inputText by remember { mutableStateOf<String?>(null) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    var aiFailure by remember { mutableStateOf<String?>(null) }
    var aiResults by remember { mutableStateOf(emptyList<RecognizedAgendaTodo>()) }
    var reviewSaving by remember { mutableStateOf(false) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    var mergeTitle by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())) }
    val today = now.date
    LaunchedEffect(Unit) {
        while (true) {
            val sleepMs = ((60 - now.second).coerceIn(1, 60)) * 1_000L
            delay(sleepMs)
            now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        }
    }
    fun extractAgenda(text: String? = null, image: androidx.compose.ui.graphics.ImageBitmap? = null) {
        if (aiJob != null) return
        aiFailure = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val recognized = agendaAiClient.extract(IosAgendaAiPreferences.settings(), IosAgendaAiPreferences.key(),
                    text, image?.let { agendaImageDataUrl(it) }, now, data.groups)
                editor.request = null
                reviewError = null
                aiResults = recognized
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: AgendaAiError) {
                aiFailure = failure.status?.let { getString(failure.explanation, it) } ?: getString(failure.explanation)
            } catch (_: Exception) {
                aiFailure = getString(Res.string.ios_agenda_ai_retry)
            } finally {
                aiJob = null
            }
        }
        aiJob = job
        job.start()
    }
    val photoPicker = rememberFileManager(FileManagerCallbacks(onImagePicked = { image ->
        if (image != null) extractAgenda(image = image)
    }))
    var dayKey by rememberSaveable { mutableStateOf(today.toString()) }
    val day = remember(dayKey) { LocalDate.parse(dayKey) }
    var monthKey by rememberSaveable { mutableStateOf(LocalDate(today.year, today.monthNumber, 1).toString()) }
    val month = remember(monthKey) { LocalDate.parse(monthKey) }
    var calendarReset by rememberSaveable { mutableStateOf(0) }
    val monthNames = stringArrayResource(Res.array.ios_agenda_month_names)
    val notifySelection by rememberUpdatedState(onSelectionModeChanged)
    LaunchedEffect(selected != null, showTrash) { notifySelection(selected != null || showTrash) }
    DisposableEffect(Unit) { onDispose { notifySelection(false) } }
    LaunchedEffect(data.groups) {
        if (groupId != null && data.groups.none { it.id == groupId }) groupId = null
    }
    LaunchedEffect(widgetOpen, editor.request, editor.saving, approvedSwitch) {
        if (widgetOpen == null) {
            widgetSwitch = null
            approvedSwitch = null
            return@LaunchedEffect
        }
        val incoming = widgetOpen
        // Do not let an external route interrupt a save. A failed save leaves the editor active.
        if (editor.saving) return@LaunchedEffect
        val original = editor.request
        if (incoming is IosAgendaWidgetOpen.Todo && original?.item?.id == incoming.id) {
            onWidgetOpenHandled(incoming)
            return@LaunchedEffect
        }

        if (approvedSwitch?.incoming === incoming && approvedSwitch?.current === original) {
            // Let the confirmation leave the accessibility hierarchy before we
            // swap the underlying editor. A newer route or save cancels this effect.
            androidx.compose.runtime.withFrameNanos { }
            if (editor.request !== original || editor.saving) return@LaunchedEffect
        }
        val target = when (incoming) {
            is IosAgendaWidgetOpen.Add -> AgendaEdit(
                null, IosTodoDraft(dueDate = today.toString()), fromWidgetAdd = true
            )
            is IosAgendaWidgetOpen.Todo -> {
                val item = try {
                    store.refresh()
                    store.snapshot.value.todos.firstOrNull { it.id == incoming.id && !it.deleted }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                item?.let { AgendaEdit(it, it.draft) }
            }
        }
        // Lookup can suspend. Recheck the exact editor that was open before it.
        if (editor.request !== original || editor.saving) return@LaunchedEffect
        if (target == null) {
            onWidgetOpenHandled(incoming)
            return@LaunchedEffect
        }
        val transition = original?.let { AgendaWidgetSwitch(incoming, it) }
        if (transition != null && transition != approvedSwitch) {
            widgetSwitch = transition
            return@LaunchedEffect
        }
        if (!onWidgetOpenHandled(incoming)) return@LaunchedEffect
        widgetSwitch = null
        approvedSwitch = null
        showTrash = false
        selected = null
        editor.request = target
    }

    suspend fun changeAndRefresh(update: suspend () -> Unit) {
        try {
            error = null
            update()
            cloud.afterTodoEdit()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = getString(Res.string.ios_agenda_operation_failed)
        }
    }
    fun change(update: suspend () -> Unit) { scope.launch { changeAndRefresh(update) } }
    fun sendCalendar(todos: List<IosTodo>) {
        scope.launch {
            try {
                val count = cloud.agendaCalendar.send(todos)
                notice = when (count) {
                    null -> getString(Res.string.ios_agenda_calendar_permission)
                    0 -> getString(Res.string.ios_agenda_calendar_need_dates)
                    else -> getString(Res.string.ios_agenda_calendar_exported, count)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = getString(Res.string.ios_agenda_calendar_failed)
            }
        }
    }

    val visible = remember(data) { data.visibleTodos() }
    val listFilter = IosAgendaListFilter(groupId, filterUngrouped, query)
    val displayed = remember(data, visible, showTrash, listFilter, overview, day, sort, descending) {
        val rows = if (showTrash) data.todos.filter(IosTodo::deleted) else visible
        val filtered = rows.filter { row ->
            when {
                showTrash -> true
                overview != null -> row.covers(dayKey)
                else -> listFilter.includes(row.draft)
            }
        }
        if (overview != null && !showTrash) {
            filtered.sortedWith(compareBy<IosTodo> { it.startTime?.agendaClock() }.thenBy { it.createdAt }.thenBy { it.id })
        } else sortAgendaRows(filtered, sort, descending)
    }
    var courses: List<CourseDisplayModel> = emptyList()
    var courseStyle = ScheduleGridStyle()
    if (overview != null) {
        val courseViewModel: CalendarCoursesViewModel = koinViewModel()
        val dayCourses by key(courseViewModel, day) {
            remember { courseViewModel.observeCourses(day) }.collectAsState(emptyList())
        }
        val gridStyle by courseViewModel.gridStyle.collectAsState()
        courses = dayCourses
        courseStyle = gridStyle
        LaunchedEffect(day) {
            if (store.prepareCalendar(day)) cloud.afterTodoEdit()
        }
    }

    val selectedRows = remember(displayed, selected) {
        val ids = selected.orEmpty()
        if (ids.isEmpty()) emptyList() else displayed.filter { it.id in ids }
    }
    val showingTrash = showTrash
    val sections = remember(displayed, showingTrash, overview == null) {
        if (showingTrash || overview != null) null else {
            val (pinned, regular) = displayed.partition { it.draft.pinned }
            val (completed, incomplete) = regular.partition { it.completed }
            AgendaSections(pinned, incomplete, completed)
        }
    }
    val deletedGroups = remember(showTrash, displayed) {
        if (!showTrash) emptyMap() else displayed.sortedByDescending { it.deletedAt }.groupBy { row ->
            row.deletedAt?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        }
    }
    val byTime = remember(overview, courses, displayed, dayKey) {
        if (overview == null) emptyList() else (
            displayed.map { AgendaTimelineRow.Task(it, dayKey) } + courses.map { AgendaTimelineRow.Course(it) }
        ).sortedWith(compareBy<AgendaTimelineRow> { it.time })
    }
    val color = MaterialTheme.colorScheme
    val actionBackground = color.onBackground.copy(alpha = if (LocalIsDarkTheme.current) .1f else .05f)
        .compositeOver(color.background)
    fun openNew() {
        editor.request = AgendaEdit(null, IosTodoDraft(
            dueDate = if (overview != null) dayKey else today.toString(),
            groupId = groupId.takeIf { overview == null && !filterUngrouped }
        ))
    }
    fun toggleRow(item: IosTodo) {
        selected = selected.orEmpty().let { if (item.id in it) it - item.id else it + item.id }
    }
    val list = rememberLazyListState()
    var burst by remember { mutableStateOf<AgendaBurst?>(null) }
    var lastSound by remember { mutableStateOf<kotlin.time.TimeMark?>(null) }
    val incompleteCount = remember(displayed) { displayed.count { !it.completed } }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { if (it) openSwipe = null }
    }
    val retryFailed = stringResource(Res.string.ios_agenda_retry_failed)
    val homeCard: @Composable LazyItemScope.(IosTodo) -> Unit = { row ->
        val preview = cloud.completion.previewCheckmarks[row.id]
        val rendered = if (preview == null || preview == row.completed) row else row.copy(completed = preview)
        Box(Modifier.animateItem(placementSpec = agendaSpring(300, .1f))) {
            AgendaHomeCard(
                rendered, selected?.contains(row.id), today, now.time, overview == null && !row.deleted && agendaPrefs.markToday, !row.deleted && agendaPrefs.markOverdue,
                openSwipe, { openSwipe = it },
                onOpen = { if (selected != null) toggleRow(row) else if (!row.deleted) editor.request = AgendaEdit(row, row.draft) },
                onLongClick = { openSwipe = null; toggleRow(row) },
                onComplete = { state, center ->
                    if (state && overview == null) {
                        if (agendaPrefs.completionSound && (lastSound?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE) >= 200) {
                            lastSound = TimeSource.Monotonic.markNow()
                            NSNotificationCenter.defaultCenter.postNotificationName("ChickenDayAgendaCompletionSound", `object` = null)
                        }
                        if (incompleteCount == 1 && center.isSpecified) burst = AgendaBurst(center)
                    }
                    cloud.completion.update(row.id, state, delayed = overview == null && !row.completed) {
                        error = retryFailed
                    }
                },
                onDelete = {
                    openSwipe = null
                    if (row.deleted) askingDelete = listOf(row) else change { store.delete(row.id, false) }
                },
                onPin = {
                    openSwipe = null
                    change { if (row.deleted) store.restore(row.id) else store.setPinned(row.id, !row.draft.pinned) }
                },
                allowPin = overview == null,
                showDate = overview == null || AgendaTimelineRow.Task(row, dayKey).time != null
            )
        }
    }
    var calendarExpansion by rememberSaveable { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var calendarLimit by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val calendarScroll = remember {
        object : NestedScrollConnection {
            fun move(delta: Float): Offset {
                val before = calendarExpansion
                calendarExpansion = (before + delta).coerceIn(0f, calendarLimit)
                return Offset(0f, calendarExpansion - before)
            }
            override fun onPreScroll(available: Offset, source: NestedScrollSource) =
                if (available.y < 0f) move(available.y) else Offset.Zero
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
                if (available.y > 0f) move(available.y) else Offset.Zero
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(color.background).statusBarsPadding()) {
            val searchIconWidth by animateFloatAsState(if (searching) 0f else 1f,
                if (searching) tween(300) else spring(.8f, 400f))
            AnimatedContent(selected != null, transitionSpec = {
                (fadeIn(tween(300)) togetherWith fadeOut(tween(300))).using(SizeTransform(clip = false))
            }, label = "Selection toolbar") { selecting ->
                val visibility by transition.animateFloat(label = "Toolbar blur", transitionSpec = { tween(300) }) {
                    if (it == androidx.compose.animation.EnterExitState.Visible) 1f else 0f
                }
                Row(
                    Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp).graphicsLayer {
                        val radius = (1f - visibility) * 16.dp.toPx()
                        renderEffect = if (radius > 0f) BlurEffect(radius, radius, TileMode.Decal) else null
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    when {
                        selecting -> {
                            AgendaIconButton(Res.drawable.agenda_cross, stringResource(Res.string.ios_agenda_select_exit), { selected = null }, background = actionBackground)
                            Text(stringResource(Res.string.ios_agenda_selected_count, selectedRows.size), color = color.onSurface)
                            AgendaIconButton(Res.drawable.agenda_square_dashed, stringResource(Res.string.ios_agenda_select_all), {
                                selected = if (selectedRows.size == displayed.size) emptySet() else displayed.map(IosTodo::id).toSet()
                            }, background = actionBackground)
                        }
                        showTrash -> {
                            AgendaBack(stringResource(Res.string.ios_agenda_back_to_agenda)) { showTrash = false }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(Res.string.ios_agenda_recently_deleted), fontWeight = FontWeight.SemiBold)
                                Text(stringResource(Res.string.ios_agenda_total, displayed.size), color = color.onSurfaceVariant, fontSize = 12.sp)
                            }
                            if (displayed.isEmpty()) Spacer(Modifier.size(48.dp))
                            else AgendaIconButton(Res.drawable.agenda_square_dashed, stringResource(Res.string.ios_agenda_select_todos),
                                { selected = emptySet() }, background = actionBackground)
                        }
                        overview != null -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AgendaIconButton(Res.drawable.agenda_back, stringResource(Res.string.ios_agenda_back), overview.onBack,
                                    modifier = Modifier.rotate(180f), background = actionBackground)
                                val todayLabel = stringResource(Res.string.agenda_overview_today)
                                Text(monthNames[month.monthNumber - 1], Modifier.clickable(role = Role.Button) {
                                    dayKey = today.toString()
                                    calendarReset += 1
                                }.semantics { contentDescription = todayLabel }
                                    .padding(horizontal = 12.dp), color = color.onSurface,
                                    fontSize = 20.sp, fontWeight = FontWeight.Medium)
                            }
                            AgendaIconButton(Res.drawable.agenda_add_large, stringResource(Res.string.ios_agenda_add_todo), ::openNew, background = actionBackground)
                        }
                        else -> {
                            Box {
                                Row(Modifier.background(actionBackground, CircleShape)) {
                                    Box(Modifier.width(48.dp * searchIconWidth.coerceAtLeast(0f)).clipToBounds()
                                        .wrapContentWidth(Alignment.End, unbounded = true).graphicsLayer { alpha = searchIconWidth }) {
                                        AgendaIconButton(Res.drawable.agenda_magnifying_glass, stringResource(Res.string.ios_agenda_search), {
                                            openSwipe = null
                                            searching = true
                                        })
                                    }
                                    AgendaIconButton(Res.drawable.agenda_sort, stringResource(Res.string.ios_agenda_sort), { showMenu = true })
                                }
                                AgendaSortPopup(showMenu, sort, descending,
                                    { cloud.agendaPreferences.setSort(it) }, { cloud.agendaPreferences.setDescending(it) },
                                    { showMenu = false })
                            }
                            Box {
                                AgendaIconButton(Res.drawable.agenda_add_large, stringResource(Res.string.ios_agenda_add_todo), ::openNew, background = actionBackground)
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(searching && overview == null && !showTrash && selected == null,
                enter = fadeIn(tween(300)) + expandVertically(tween(300), expandFrom = Alignment.Top),
                exit = fadeOut(tween(300)) + shrinkVertically(tween(300), shrinkTowards = Alignment.Top)) {
                val searchVisibility by transition.animateFloat(label = "Search blur", transitionSpec = { tween(300) }) {
                    if (it == androidx.compose.animation.EnterExitState.Visible) 1f else 0f
                }
                Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).graphicsLayer {
                    val radius = (1f - searchVisibility) * 16.dp.toPx()
                    renderEffect = if (radius > 0f) BlurEffect(radius, radius, TileMode.Decal) else null
                }) {
                    AgendaSearch(query, { query = it }, {
                        keyboard?.hide()
                        if (query.isNotEmpty()) query = "" else searching = false
                    })
                }
            }
            error?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = color.error) }
            notice?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall) }
            if (overview != null && !showTrash) {
                AgendaCalendar(day, today, month, calendarReset, data, {
                    dayKey = it.toString()
                }, { monthKey = it.toString() }, calendarExpansion, { calendarLimit = it; calendarExpansion = calendarExpansion.coerceAtMost(it) },
                    { calendarExpansion = (calendarExpansion + it).coerceIn(0f, calendarLimit) })
            }
            LazyColumn(
                Modifier.weight(1f).then(if (overview != null && !showTrash) Modifier.nestedScroll(calendarScroll) else Modifier),
                state = list,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = if (overview != null) 8.dp else 12.dp, bottom = 104.dp)
            ) {
                when {
                    showingTrash -> {
                        if (displayed.isEmpty()) item("trash-empty") {
                            Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Image(painterResource(Res.drawable.agenda_no_recently_deleted), null, Modifier.size(115.dp),
                                    colorFilter = ColorFilter.tint(color.primary))
                                Text(stringResource(Res.string.ios_agenda_trash_empty))
                            }
                        }
                        deletedGroups.forEach { (deletedOn, rows) ->
                            item("trash-date/$deletedOn") { AgendaSectionHeader(deletedOn?.let { stringResource(Res.string.ios_agenda_deleted_on, it) } ?: stringResource(Res.string.ios_agenda_recently_deleted)) }
                            items(rows, key = { it.id }, contentType = { "task" }) { homeCard(it) }
                        }
                    }
                    overview != null -> {
                        if (byTime.isEmpty()) item("empty") {
                            Column(Modifier.animateItem(placementSpec = agendaSpring(300, .1f)).fillMaxWidth().padding(top = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Image(painterResource(Res.drawable.agenda_no_task_artwork), null,
                                    Modifier.size(115.dp), colorFilter = ColorFilter.tint(color.primary))
                                Text(stringResource(Res.string.ios_agenda_empty_day), fontWeight = FontWeight.Medium, fontSize = 16.sp)
                            }
                        }
                        items(byTime, key = { it.key }, contentType = { if (it is AgendaTimelineRow.Task) "task" else "course" }) { entry ->
                            when (entry) {
                                is AgendaTimelineRow.Task -> homeCard(entry.item)
                                is AgendaTimelineRow.Course -> Box(Modifier.animateItem(placementSpec = agendaSpring(300, .1f)).padding(horizontal = 12.dp)) {
                                    CalendarCourseCard(entry.model, courseStyle) { overview.onCourse(entry.model.course.id) }
                                }
                            }
                        }
                    }
                    else -> {
                        item("filters", contentType = "filters") {
                            AgendaGroupBar(data.groups, if (filterUngrouped) 0L else groupId, { filter ->
                                groupId = filter?.takeUnless { it == 0L }
                                filterUngrouped = filter == 0L
                                openSwipe = null
                            }, {
                                keyboard?.hide()
                                editingGroups = true
                            })
                        }
                        val (pinned, incomplete, completed) = requireNotNull(sections)
                        if (pinned.isNotEmpty()) {
                            item("pinned") {
                                Box(Modifier.animateItem(placementSpec = agendaSpring(300, .1f))) {
                                    AgendaSectionHeader(stringResource(Res.string.ios_agenda_pinned), showPinned) { showPinned = !showPinned
                                }
                            } }
                            if (showPinned) items(pinned, key = { it.id }, contentType = { "task" }) { homeCard(it) }
                        }
                        if (pinned.isNotEmpty() && incomplete.isNotEmpty()) item("incomplete") {
                            Box(Modifier.animateItem(placementSpec = agendaSpring(300, .1f))) { AgendaSectionHeader(stringResource(Res.string.ios_agenda_uncompleted)) }
                        }
                        items(incomplete, key = { it.id }, contentType = { "task" }) { homeCard(it) }
                        if (completed.isNotEmpty()) {
                            item("completed") {
                                Box(Modifier.animateItem(placementSpec = agendaSpring(300, .1f))) {
                                    AgendaSectionHeader(stringResource(Res.string.ios_agenda_completed), showCompleted) { showCompleted = !showCompleted
                                }
                            } }
                            if (showCompleted) items(completed, key = { it.id }, contentType = { "task" }) { homeCard(it) }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(visible = selected != null, modifier = Modifier.align(Alignment.BottomCenter)
            .navigationBarsPadding().padding(horizontal = 12.dp, vertical = 12.dp),
            enter = fadeIn(tween(300)), exit = fadeOut(tween(300))) {
            AgendaSelectionBar(
                trash = showTrash, rows = selectedRows, background = actionBackground,
                duplicate = { change { store.duplicate(selectedRows.map(IosTodo::id)) }; selected = null },
                merge = { mergeTitle = "" },
                flag = { value -> change { store.flagSelected(selectedRows.map(IosTodo::id), value) }; selected = null },
                calendar = { sendCalendar(selectedRows) },
                complete = {
                    val checked = selectedRows.any { !it.completed }
                    change { selectedRows.forEach { store.complete(it.id, checked) } }
                    selected = null
                },
                restore = { change { selectedRows.forEach { store.restore(it.id) } }; selected = null },
                delete = { askingDelete = selectedRows }
            )
        }
        burst?.let { current -> AgendaConfetti(current) { if (burst === current) burst = null } }
    }

    editor.request?.let { request ->
        val dismiss: () -> Unit = {
            if (!editor.saving && editor.request === request) editor.request = null
        }
        IosAgendaEditorHost(request, detail = request.item != null, onDismiss = dismiss) {
            LaunchedEffect(request) { notice = null }
            val item = request.item?.let { old -> data.todos.firstOrNull { it.id == old.id } ?: old }
            val check = item?.let { cloud.completion.previewCheckmarks[it.id] }
            val visibleItem = if (item != null && check != null) item.copy(completed = check) else item
            IosAgendaEditor(visibleItem, request.draft, data.groups, today, initialChildren = request.recognition?.children.orEmpty(),
                showRecognition = request.item == null && request.recognition == null,
                calendarNotice = notice,
                onExtractText = { inputText = "" },
                onExtractImage = { photoPicker.pickImage() },
                onDismiss = dismiss,
                saving = editor.saving, saveError = error.takeIf { editor.failed },
                onSendCalendar = item?.takeUnless { it.deleted }?.let { row ->
                    { draft, edits -> sendCalendar(listOf(row.forCalendar(draft, edits))) }
                },
                onComplete = { state ->
                    if (item != null) cloud.completion.update(item.id, state, delayed = false) { error = retryFailed }
                },
                onDelete = {
                    if (item != null && !editor.saving) {
                        askingDelete = listOf(item)
                    }
                },
                onSave = { draft, children, editScope ->
                    editor.save(scope, request, onFailure = {
                        error = getString(if (editor.request === request) Res.string.ios_agenda_operation_failed
                            else Res.string.agenda_review_refresh_failed)
                    }) { committed ->
                        error = null
                        store.saveEditor(request.item?.id, draft, children, editScope, request.recognition?.completed == true) {
                            if (request.fromWidgetAdd) {
                                val filters = IosAgendaListFilter(groupId, filterUngrouped, query).revealing(draft)
                                groupId = filters.groupId
                                filterUngrouped = filters.onlyUngrouped
                                if (query != filters.query) searching = false
                                query = filters.query
                            }
                            committed()
                            request.recognition?.let { original -> aiResults = aiResults.filterNot { it === original } }
                        }
                        cloud.afterTodoEdit()
                        if (draft.reminder != null && !requestCourseNotificationPermission()) {
                            error = getString(Res.string.ios_agenda_notification_permission)
                        }
                    }
                })
        }
    }
    widgetSwitch?.takeIf {
        it.incoming === widgetOpen && it.current === editor.request && !editor.saving && it != approvedSwitch
    }?.let { transition ->
        val keepEditing = {
            onWidgetOpenHandled(transition.incoming)
            widgetSwitch = null
            approvedSwitch = null
        }
        AlertDialog(
            onDismissRequest = keepEditing,
            title = { Text(stringResource(Res.string.ios_agenda_widget_switch_title)) },
            text = { Text(stringResource(Res.string.ios_agenda_widget_switch_message)) },
            confirmButton = {
                TextButton({ approvedSwitch = transition }) {
                    Text(stringResource(Res.string.ios_agenda_widget_switch_open))
                }
            },
            dismissButton = {
                TextButton(keepEditing) { Text(stringResource(Res.string.common_action_continue_editing)) }
            }
        )
    }
    inputText?.let { text ->
        AlertDialog(onDismissRequest = { inputText = null }, title = { Text(stringResource(Res.string.ios_agenda_extract_text)) }, text = {
            OutlinedTextField(text, { inputText = it }, label = { Text(stringResource(Res.string.ios_agenda_paste_text)) }, maxLines = 8)
        }, confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                inputText = null
                extractAgenda(text = text)
            }) { Text(stringResource(Res.string.ios_agenda_extract)) }
        }, dismissButton = { TextButton({ inputText = null }) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    }
    aiJob?.let { job ->
        AlertDialog(onDismissRequest = { job.cancel() }, title = { Text(stringResource(Res.string.ios_agenda_extracting)) },
            text = { Text(stringResource(Res.string.ios_agenda_await_ai)) },
            confirmButton = { TextButton({ job.cancel() }) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    }
    aiFailure?.let { failure ->
        AlertDialog(onDismissRequest = { aiFailure = null },
            title = { Text(stringResource(Res.string.ios_agenda_ai_failure)) },
            text = { Text(failure) },
            confirmButton = { TextButton({ aiFailure = null }) { Text(stringResource(Res.string.ios_agenda_confirm)) } })
    }
    if (aiResults.isNotEmpty() && editor.request == null && !editor.saving) {
        AgendaReviewDialog(aiResults, reviewSaving, reviewError,
            label = { draft ->
                listOfNotNull(draft.title, draft.dueDate, draft.startTime, draft.endTime,
                    draft.location.takeIf(String::isNotBlank), data.groups.firstOrNull { it.id == draft.groupId }?.name)
                    .joinToString(" · ")
            },
            update = { if (!reviewSaving) { aiResults = it; reviewError = null } },
            open = { if (!reviewSaving) editor.request = AgendaEdit(null, it.draft, it) },
            confirm = {
                if (reviewSaving || aiResults.isEmpty()) return@AgendaReviewDialog
                val batch = aiResults
                reviewSaving = true
                reviewError = null
                scope.launch {
                    try {
                        store.saveReviewed(batch) { aiResults = emptyList() }
                        cloud.afterTodoEdit()
                        if (batch.any { it.draft.reminder != null } && !requestCourseNotificationPermission()) {
                            error = getString(Res.string.ios_agenda_notification_permission)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (aiResults.isNotEmpty()) reviewError = getString(Res.string.agenda_review_save_failed)
                        else error = getString(Res.string.agenda_review_refresh_failed)
                    } finally {
                        reviewSaving = false
                    }
                }
            })
    }
    mergeTitle?.let { title ->
        AlertDialog(onDismissRequest = { mergeTitle = null }, title = { Text(stringResource(Res.string.ios_agenda_merge_todos)) }, text = {
            Column {
                OutlinedTextField(title, { mergeTitle = it }, label = { Text(stringResource(Res.string.ios_agenda_merge_title)) }, singleLine = true)
                Text(stringResource(Res.string.ios_agenda_merge_recoverable))
            }
        }, confirmButton = {
            TextButton(enabled = title.isNotBlank() && selectedRows.size > 1, onClick = {
                change { store.merge(selectedRows.map(IosTodo::id), title) }
                mergeTitle = null
                selected = null
            }) { Text(stringResource(Res.string.ios_agenda_merge)) }
        }, dismissButton = { TextButton({ mergeTitle = null }) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    }
    if (askingDelete.isNotEmpty()) {
        val rows = askingDelete
        val repeating = rows.singleOrNull()?.takeIf { !it.deleted && it.ruleId != null }
        AlertDialog(onDismissRequest = { askingDelete = emptyList() },
            title = { Text(if (rows.all(IosTodo::deleted)) stringResource(Res.string.ios_agenda_delete_permanently) else stringResource(Res.string.ios_agenda_delete_todos)) },
            text = {
                Column {
                    Text(if (rows.size == 1) rows.single().title else stringResource(Res.string.ios_agenda_delete_selected, rows.size))
                    if (repeating != null) TextButton({
                        askingDelete = emptyList()
                        selected = null
                        if (editor.request?.item?.id == repeating.id) editor.request = null
                        change { store.deleteSeries(repeating.id) }
                    }) { Text(stringResource(Res.string.ios_agenda_delete_series)) }
                }
            },
            confirmButton = { TextButton({
                askingDelete = emptyList()
                selected = null
                if (rows.any { it.id == editor.request?.item?.id }) editor.request = null
                change { rows.forEach { store.delete(it.id, it.deleted) } }
            }) { Text(stringResource(Res.string.ios_agenda_remove)) } }, dismissButton = { TextButton({ askingDelete = emptyList() }) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    }
    if (editingGroups) AgendaGroupEditor(
        data.groups, visible, data.todos.count(IosTodo::deleted),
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

private sealed interface AgendaTimelineRow {
    val key: String
    val time: LocalTime?
    data class Task(val item: IosTodo, val day: String) : AgendaTimelineRow {
        override val key get() = "todo/${item.id}"
        override val time get() = (item.startTime.takeIf { item.dueDate == day }
            ?: item.endTime.takeIf { (item.endDate ?: item.dueDate) == day })?.agendaClock()
    }
    data class Course(val model: CourseDisplayModel) : AgendaTimelineRow {
        override val key get() = "course/${model.course.id}"
        override val time get() = model.startTime?.agendaClock()
    }
}

private fun String.agendaClock() = runCatching { LocalTime.parse(this) }.getOrNull()

@Composable
private fun AgendaCalendar(
    selected: LocalDate,
    today: LocalDate,
    displayedMonth: LocalDate,
    reset: Int,
    snapshot: IosAgendaSnapshot,
    onSelect: (LocalDate) -> Unit,
    onMonthChange: (LocalDate) -> Unit,
    drag: Float,
    onLimit: (Float) -> Unit,
    onDrag: (Float) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val days = stringArrayResource(Res.array.week_days_short_names)
    val initialMonth = remember { LocalDate(today.year, today.monthNumber, 1) }
    val initialPage = 500
    fun pageFor(day: LocalDate) =
        initialPage + (day.year - initialMonth.year) * 12 + day.monthNumber - initialMonth.monthNumber
    val pager = rememberPagerState(initialPage = pageFor(displayedMonth).coerceIn(0, 999)) { 1000 }
    val reportMonth by rememberUpdatedState(onMonthChange)
    val selection = "$selected/$reset"
    var appliedSelection by rememberSaveable { mutableStateOf(selection) }
    LaunchedEffect(selection) {
        val target = pageFor(selected)
        if (selection != appliedSelection && target in 0 until pager.pageCount && pager.currentPage != target) {
            pager.animateScrollToPage(target, animationSpec = agendaSpring(300))
        }
        appliedSelection = selection
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect { page ->
            reportMonth(initialMonth.plus(page - initialPage, DateTimeUnit.MONTH))
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            days.forEach { day ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(day, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.onSurface.copy(alpha = .5f))
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val singleRow = (maxWidth - 24.dp - 48.dp) / 7
            val density = LocalDensity.current
            val rowOffset = with(density) { (singleRow + 8.dp).toPx() }
            val limit = rowOffset * 5
            LaunchedEffect(limit) { onLimit(limit) }
            val change = rememberDraggableState(onDrag)
            val expandedHeight = with(density) { drag.toDp() }
            HorizontalPager(
                state = pager,
                contentPadding = PaddingValues(horizontal = 12.dp),
                pageSpacing = 24.dp,
                flingBehavior = PagerDefaults.flingBehavior(pager, snapPositionalThreshold = 0.23f),
                beyondViewportPageCount = 1,
                modifier = Modifier.height(singleRow + expandedHeight).clipToBounds()
                    .draggable(change, Orientation.Vertical),
                verticalAlignment = Alignment.Top
            ) { page ->
                val month = initialMonth.plus(page - initialPage, DateTimeUnit.MONTH)
                val first = month.plus(1 - month.dayOfWeek.isoDayNumber, DateTimeUnit.DAY)
                val dates = remember(first) { List(42) { first.plus(it, DateTimeUnit.DAY) } }
                val selectedRow = (dates.indexOf(selected).coerceAtLeast(0) / 7)
                val weeks = remember(dates) { dates.chunked(7) }
                val datesWithTodo = remember(dates, snapshot) { snapshot.markedAgendaDays(dates) }
                val collapsed = drag == 0f
                val visibleWeeks = if (collapsed) weeks.subList(selectedRow, selectedRow + 1) else weeks
                // Adjacent months share dates, but only the active page should expose controls.
                val pageSemantics = if (page == pager.currentPage) Modifier else Modifier.clearAndSetSemantics { }
                Column(
                    pageSemantics.clipToBounds().layout { measurable, constraints ->
                        // Keep full row heights as the viewport collapses so hidden text isn't squeezed into it.
                        val monthGrid = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                        val height = constraints.constrainHeight(monthGrid.height)
                        val offset = if (collapsed) 0 else {
                            (selectedRow * rowOffset * (1f - drag / limit)).toInt()
                        }
                        layout(monthGrid.width, height) { monthGrid.placeRelative(0, -offset) }
                    },
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (week in visibleWeeks) {
                        Row(
                            Modifier.fillMaxWidth().height(singleRow),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (date in week) {
                                val picked = date == selected
                                val background = when {
                                    picked -> colors.primary
                                    date == today -> colors.onSurface.copy(alpha = .05f).compositeOver(colors.background)
                                    else -> Color.Transparent
                                }
                                Box(Modifier.weight(1f).fillMaxHeight().padding(2.dp).clip(CircleShape)
                                    .background(background).clickable(role = Role.Button) { onSelect(date) }.semantics {
                                        contentDescription = date.toString()
                                        this.selected = picked
                                    }, contentAlignment = Alignment.Center
                                ) {
                                    Text(date.dayOfMonth.toString(), fontSize = 15.sp, color = when {
                                        picked -> colors.onPrimary
                                        date.month == month.month -> colors.onSurface
                                        else -> colors.onSurface.copy(alpha = .5f)
                                    })
                                    if (!picked && date in datesWithTodo) {
                                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.dp)
                                            .background(colors.primary, CircleShape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgendaGroupEditor(
    groups: List<IosAgendaGroup>,
    todos: List<IosTodo>,
    deletedCount: Int,
    currentFilter: Long?,
    dismiss: () -> Unit,
    onFilter: (Long?) -> Unit,
    onTrash: () -> Unit,
    save: (IosAgendaGroup?, String) -> Unit,
    delete: (Long) -> Unit,
    move: (Long, Int) -> Unit
) {
    val color = MaterialTheme.colorScheme
    var editing by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf<IosAgendaGroup?>(null) }
    var name by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<IosAgendaGroup?>(null) }
    val counts = remember(todos) { todos.groupingBy { it.draft.groupId }.eachCount() }

    var dragId by remember { mutableStateOf<Long?>(null) }
    var originalOrder by remember { mutableStateOf(emptyList<IosAgendaGroup>()) }
    var travel by remember { mutableFloatStateOf(0f) }
    val scroll = rememberScrollState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rowStride = with(density) { 56.dp.toPx() }
    val edge = with(density) { 48.dp.toPx() }
    var top by remember { mutableFloatStateOf(0f) }
    var bottom by remember { mutableFloatStateOf(0f) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    val from = originalOrder.indexOfFirst { it.id == dragId }
    val to = if (from >= 0) (from + (travel / rowStride).roundToInt()).coerceIn(originalOrder.indices) else -1
    val ordered = remember(groups, dragId, originalOrder, to) {
        if (dragId == null || from < 0 || originalOrder != groups) groups
        else originalOrder.toMutableList().apply { add(to, removeAt(from)) }
    }
    val latestGroups by rememberUpdatedState(groups)
    val latestMove by rememberUpdatedState(move)
    val edgeSpeed = if (dragId == null) 0f else when {
        fingerY < top + edge -> -((top + edge - fingerY) / edge).coerceIn(0f, 1f)
        fingerY > bottom - edge -> ((fingerY - bottom + edge) / edge).coerceIn(0f, 1f)
        else -> 0f
    }
    val speed by rememberUpdatedState(edgeSpeed)
    LaunchedEffect(dragId, edgeSpeed != 0f) {
        if (dragId != null && edgeSpeed != 0f) {
            var previous = androidx.compose.runtime.withFrameMillis { it }
            while (true) {
                val frame = androidx.compose.runtime.withFrameMillis { it }
                val delta = speed * rowStride * 6 * (frame - previous).coerceAtMost(32) / 1000f
                val consumed = scroll.scrollBy(delta)
                travel += consumed
                if (consumed == 0f && delta != 0f) break
                previous = frame
            }
        }
    }
    AgendaSheet(groups = true, dismiss = dismiss) { close ->
        Column(Modifier.fillMaxSize().onGloballyPositioned {
            top = it.positionInRoot().y
            bottom = top + it.size.height
        }.verticalScroll(scroll).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AgendaBar(stringResource(Res.string.ios_agenda_groups), stringResource(Res.string.ios_agenda_group_close),
                back = { close(dismiss) })
            AgendaFolderRow(stringResource(Res.string.ios_agenda_all_groups), Res.drawable.agenda_list_bullet,
                todos.size, currentFilter == null) { close { onFilter(null) } }
            AgendaFolderRow(stringResource(Res.string.ios_agenda_ungrouped), Res.drawable.agenda_folder_questionmark,
                counts[null] ?: 0, currentFilter == 0L) { close { onFilter(0L) } }
            AgendaFolderRow(stringResource(Res.string.ios_agenda_recently_deleted), Res.drawable.agenda_trash,
                deletedCount, false) { close(onTrash) }
            AgendaDivider()
            for ((index, entry) in ordered.withIndex()) key(entry.id) {
                val dragging = dragId == entry.id
                Card(Modifier.zIndex(if (dragging) 1f else 0f).graphicsLayer {
                    translationY = if (dragging) travel - (to - from) * rowStride else 0f
                }, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = if (dragging || currentFilter == entry.id) color.surface else Color.Transparent)) {
                    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            AgendaFolderRow(entry.name, Res.drawable.agenda_folder, counts[entry.id] ?: 0,
                                currentFilter == entry.id) { close { onFilter(entry.id) } }
                        }
                        var handleTop by remember { mutableFloatStateOf(0f) }
                        val dragLabel = stringResource(Res.string.ios_agenda_group_drag, entry.name)
                        Box(Modifier.size(40.dp, 48.dp).onGloballyPositioned { handleTop = it.positionInRoot().y }
                            .semantics { contentDescription = dragLabel }
                            .pointerInput(entry.id, rowStride) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { point ->
                                        originalOrder = latestGroups
                                        travel = 0f
                                        fingerY = handleTop + point.y
                                        dragId = entry.id
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDragCancel = { dragId = null },
                                    onDragEnd = {
                                        val start = originalOrder.indexOfFirst { it.id == entry.id }
                                        if (start >= 0 && latestGroups == originalOrder) {
                                            val target = (start + (travel / rowStride).roundToInt()).coerceIn(originalOrder.indices)
                                            if (target != start) latestMove(entry.id, target - start)
                                        }
                                        dragId = null
                                    }
                                ) { change, distance ->
                                    change.consume()
                                    fingerY += distance.y
                                    travel += distance.y
                                }
                            }, contentAlignment = Alignment.Center) { Text("≡", color = color.onSurfaceVariant, fontSize = 24.sp) }
                        Box {
                            AgendaIconButton(Res.drawable.agenda_ellipsis, stringResource(Res.string.ios_agenda_group_manage, entry.name), { actionsFor = entry.id })
                            DropdownMenu(actionsFor == entry.id, { actionsFor = null }) {
                                DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_rename)) }, onClick = {
                                    actionsFor = null
                                    group = entry
                                    name = entry.name
                                    editing = true
                                })
                                DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_move_up)) }, enabled = index > 0, onClick = {
                                    actionsFor = null
                                    move(entry.id, -1)
                                })
                                DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_move_down)) }, enabled = index < groups.lastIndex, onClick = {
                                    actionsFor = null
                                    move(entry.id, 1)
                                })
                                DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_remove)) }, onClick = {
                                    actionsFor = null
                                    deleting = entry
                                })
                            }
                        }
                    }
                }
            }
            AgendaFolderRow(stringResource(Res.string.ios_agenda_group_add), Res.drawable.agenda_folder_plus, null, false) {
                group = null
                name = ""
                editing = true
            }
        }
    }
    if (editing) AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(if (group == null) stringResource(Res.string.ios_agenda_group_add) else stringResource(Res.string.ios_agenda_rename)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(Res.string.ios_agenda_group_name)) }) },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { save(group, name.trim()); editing = false }
            ) { Text(stringResource(Res.string.ios_agenda_save)) }
        },
        dismissButton = { TextButton({ editing = false }) { Text(stringResource(Res.string.ios_agenda_cancel)) } }
    )
    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(Res.string.ios_agenda_group_delete)) },
            text = { Text(entry.name) },
            confirmButton = { TextButton({ delete(entry.id); deleting = null }) { Text(stringResource(Res.string.ios_agenda_remove)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(Res.string.ios_agenda_cancel)) } }
        )
    }
}

private data class AgendaSections(
    val pinned: List<IosTodo>,
    val incomplete: List<IosTodo>,
    val completed: List<IosTodo>
)

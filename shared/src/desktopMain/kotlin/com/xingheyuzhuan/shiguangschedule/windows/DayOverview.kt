package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import shiguangschedule.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.ui.today.*
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaScreen
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopOverviewActions
import com.xingheyuzhuan.shiguangschedule.agenda.matchesOverview
import org.koin.compose.viewmodel.koinViewModel
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class DayRow(
    val key: String, val title: String, val time: String?, val detail: String,
    val todo: DesktopTodo? = null, val widgetMetadata: WidgetTaskMetadata? = null
)
internal fun dayRows(day: String, tasks: List<DesktopTodo>, courses: List<CourseDisplayModel>): List<DayRow> {
    val todos = tasks.filter { it.covers(day) }.map {
        DayRow("t-${it.id}",it.title,it.startTime.takeIf { _ -> it.dueDate == day } ?: it.endTime.takeIf { _ -> (it.endDate ?: it.dueDate) == day },
            listOfNotNull(it.location.takeIf(String::isNotBlank),it.group).joinToString(" · "),it)
    }
    return (todos + courses.map {
        DayRow("c-${it.course.id}",it.course.name,it.startTime,listOf(it.course.position,it.course.teacher).filter(String::isNotBlank).joinToString(" · "))
    }).sortedWith(compareBy<DayRow> { it.time != null }.thenBy { it.time })
}

@Composable internal fun DayOverview(cloud: DesktopCloudSync, day: LocalDate,
    setDay: (LocalDate)->Unit, search: String, open: (String)->Unit, add: ()->Unit) {
    DesktopAgendaScreen(cloud, {}, overview = DesktopOverviewActions(day, setDay, search, open, add))
}

@Composable internal fun DayOverviewContent(cloud: DesktopCloudSync, day: LocalDate,
    setDay: (LocalDate)->Unit, search: String, open: (String)->Unit, add: ()->Unit,
    agendaCard: @Composable (DesktopTodo) -> Unit) {
    val store by cloud.todos.snapshot.collectAsState()
    val courseVm: CalendarCoursesViewModel = koinViewModel()
    val courses by key(courseVm, day) {
        remember { courseVm.observeCourses(kotlinx.datetime.LocalDate.parse(day.toString())) }.collectAsState(emptyList())
    }
    val gridStyle by courseVm.gridStyle.collectAsState()
    val coursesByKey = remember(courses) { courses.associateBy { "c-${it.course.id}" } }
    LaunchedEffect(day) {
        cloud.exclusive {
            if (cloud.todos.prepareCalendar(kotlinx.datetime.LocalDate.parse(day.toString()))) {
                cloud.afterTodoEdit()
            }
        }
    }
    val active = remember(store) { store.visibleTodos() }
    val rows = remember(day, active, courses, search) {
        dayRows(day.toString(), active, courses).filter {
            it.todo?.matchesOverview(day.toString(), search) ?: (it.title.contains(search, true) || it.detail.contains(search, true))
        }
    }
    var expansion by rememberSaveable { mutableStateOf(0f) }
    val gridTravel = with(LocalDensity.current) { (overviewWeekHeight * 5).toPx() }
    val nestedScroll = remember(gridTravel) {
        object : NestedScrollConnection {
            fun move(delta: Float): Offset {
                val before = expansion
                expansion = (before + delta / gridTravel).coerceIn(0f, 1f)
                return Offset(0f, (expansion - before) * gridTravel)
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource) =
                if (available.y < 0) move(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
                if (available.y > 0) move(available.y) else Offset.Zero
        }
    }
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    Column(Modifier.fillMaxSize().nestedScroll(nestedScroll)) {
        OverviewMonthCalendar(day, store, expansion, { expansion = it }, setDay)
        LazyColumn(Modifier.weight(1f).testTag("overview-agenda").pointerInput(listState) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type != PointerEventType.Scroll) continue
                    val wheel = event.changes.firstOrNull() ?: continue
                    val direction = wheel.scrollDelta.y
                    if ((direction > 0f && expansion > 0f) ||
                        (direction < 0f && !listState.canScrollBackward && expansion < 1f)) {
                        expansion = (expansion - direction * .2f).coerceIn(0f, 1f)
                        wheel.consume()
                    }
                }
            }
        }, state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            item {
                Text(day.format(DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)),
                    modifier = Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.titleMedium)
            }
            items(rows, key = DayRow::key) { row ->
                val course = coursesByKey[row.key]
                if (course != null) {
                    CalendarCourseCard(course, gridStyle) { open(row.key) }
                } else {
                    agendaCard(requireNotNull(row.todo))
                }
            }
            if (rows.isEmpty()) item {
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surface) {
                    Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (search.isBlank()) "这一天还没有课程或待办。" else "没有匹配的安排。", Modifier.weight(1f))
                        TextButton(add) { Text("新增事项") }
                    }
                }
            }
        }
    }
}

@Composable internal fun DayItem(
    row: DayRow, compact: Boolean, open: () -> Unit,
    hideCompleted: ((DesktopTodo) -> Unit)? = null, complete: (DesktopTodo) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), color = colors.surface, shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.padding(horizontal = if (compact) 8.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val task = row.todo
            if (task != null && row.widgetMetadata != null) WidgetCompletion(task, complete)
            Row(Modifier.weight(1f).clickable(onClick = open).padding(vertical = if (compact) 6.dp else 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (row.widgetMetadata == null) {
                    Text(row.time ?: "全天", Modifier.width(if (compact) 58.dp else 83.dp),
                        fontWeight = FontWeight.Medium, color = colors.onSurfaceVariant, maxLines = 1)
                    Box(Modifier.width(3.dp).height(if (compact) 23.dp else 30.dp)
                        .background(if (task?.completed == true) colors.outlineVariant else colors.primary, RoundedCornerShape(3.dp)))
                }
                Column(Modifier.weight(1f).padding(horizontal = if (row.widgetMetadata == null) 10.dp else 4.dp)) {
                    Text(row.title, fontWeight = FontWeight.SemiBold,
                        color = if (task?.completed == true) colors.onSurfaceVariant else colors.onSurface,
                        textDecoration = if (task?.completed == true && row.widgetMetadata != null) TextDecoration.LineThrough else null,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                row.widgetMetadata?.let { metadata ->
                    val lines = listOfNotNull(
                        metadata.range?.let { Res.drawable.agenda_calendar to it },
                        metadata.time?.let { Res.drawable.schedule_24px to it },
                        metadata.location?.let { Res.drawable.agenda_location to it },
                    )
                    if (lines.isNotEmpty()) Column(Modifier.widthIn(max = 119.dp).padding(start = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        for ((icon, value) in lines) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(painterResource(icon), null, Modifier.size(13.dp), tint = colors.onSurfaceVariant)
                                Text(value, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            task?.let { todo ->
                if (row.widgetMetadata == null) WidgetCompletion(todo, complete)
                if (todo.completed && hideCompleted != null) {
                    Box(Modifier.size(48.dp)
                        .clickable(role = Role.Button) { hideCompleted(todo) }
                        .semantics { contentDescription = "从小组件隐藏已完成待办" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(Res.drawable.agenda_trash), null,
                            Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetCompletion(todo: DesktopTodo, complete: (DesktopTodo) -> Unit) {
    Checkbox(todo.completed, { complete(todo) }, modifier = Modifier.semantics {
        contentDescription = if (todo.completed) "撤销完成" else "完成待办"
    })
}

@Composable internal fun MonthPanel(
    selected: LocalDate, yearControls: Boolean = false, setDay: (LocalDate) -> Unit
) {
    var month by remember(selected) { mutableStateOf(YearMonth.from(selected)) }
    val c=MaterialTheme.colorScheme
    Surface(Modifier.width(if (yearControls) 318.dp else 265.dp),shape=RoundedCornerShape(16.dp),color=c.surface) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("${month.year}年${month.monthValue}月",Modifier.weight(1f),fontWeight=FontWeight.Bold)
                if (yearControls) TextButton({ month = month.minusYears(1) },
                    modifier = Modifier.width(32.dp).semantics { contentDescription = "上一年" },
                    contentPadding = PaddingValues(1.dp)) { Text("«") }
                TextButton({month=month.minusMonths(1)},contentPadding=PaddingValues(1.dp),modifier=Modifier.width(32.dp)) { Text("‹") }
                TextButton({month=month.plusMonths(1)},contentPadding=PaddingValues(1.dp),modifier=Modifier.width(32.dp)) { Text("›") }
                if (yearControls) TextButton({ month = month.plusYears(1) },
                    modifier = Modifier.width(32.dp).semantics { contentDescription = "下一年" },
                    contentPadding = PaddingValues(1.dp)) { Text("»") }
            }
            Row { "一二三四五六日".forEach { Box(Modifier.weight(1f),contentAlignment=Alignment.Center) { Text(it.toString(),color=c.onSurfaceVariant,fontSize=12.sp) } } }
            val start=month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value-1).toLong())
            repeat(6) { week -> Row { repeat(7) { i ->
                val date=start.plusDays((week*7+i).toLong())
                Surface(Modifier.weight(1f).height(31.dp).clickable { setDay(date) }.semantics { contentDescription = date.toString() },shape=RoundedCornerShape(9.dp),
                    color=if(date==selected)c.primary else c.surface) {
                    Box(contentAlignment=Alignment.Center) { Text(date.dayOfMonth.toString(),fontSize=13.sp,color=when {
                        date==selected -> c.onPrimary; date.month==month.month -> c.onSurface; else -> c.onSurfaceVariant.copy(alpha=.5f)
                    }) }
                }
            } } }
        }
    }
}

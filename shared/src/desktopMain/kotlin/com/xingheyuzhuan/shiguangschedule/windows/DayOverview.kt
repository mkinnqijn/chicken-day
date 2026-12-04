package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.agenda_trash
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.ui.today.*
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class DayRow(val key: String,val title: String,val time: String?,val detail: String,val todo: DesktopTodo? = null)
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
    val store by cloud.todos.snapshot.collectAsState()
    val courseVm: CalendarCoursesViewModel = koinViewModel()
    val courses by remember(day) { courseVm.observeCourses(kotlinx.datetime.LocalDate.parse(day.toString())) }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    LaunchedEffect(day) { if (cloud.todos.prepareCalendar(kotlinx.datetime.LocalDate.parse(day.toString()))) cloud.afterTodoEdit() }
    val active = remember(store) { store.visibleTodos() }
    val rows = dayRows(day.toString(), active, courses).filter { it.title.contains(search,true) || it.detail.contains(search,true) }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().padding(20.dp)) {
        val showCalendar = maxWidth >= 760.dp
        var calendarExpanded by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(day.format(DateTimeFormatter.ofPattern("M月d日  EEEE",Locale.CHINA)),fontSize=28.sp,fontWeight=FontWeight.Bold)
                        Text(if(rows.isEmpty()) "当天没有安排" else "${rows.size} 项安排",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                    }
                    Row {
                        TextButton({setDay(day.minusDays(1))}) { Text("上一天") }
                        TextButton({setDay(LocalDate.now())}) { Text("今天") }
                        TextButton({setDay(day.plusDays(1))}) { Text("下一天") }
                    }
                }
                if (!showCalendar) {
                    TextButton({ calendarExpanded = !calendarExpanded }) {
                        Text(if (calendarExpanded) "收起月历" else "展开月历")
                    }
                    if (calendarExpanded) MonthPanel(day) { date -> setDay(date); calendarExpanded = false }
                }
                LazyColumn(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    items(rows, key=DayRow::key) { row -> DayItem(row,false,{open(row.key)}) { task ->
                        scope.launch { cloud.exclusive { cloud.todos.complete(task.id,!task.completed); cloud.afterTodoEdit() } }
                    } }
                    if (rows.isEmpty()) item {
                        Surface(shape=RoundedCornerShape(16.dp),color=colors.surface) {
                            Row(Modifier.fillMaxWidth().padding(20.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text(if (search.isBlank()) "这一天还没有课程或待办。" else "没有匹配的安排。",Modifier.weight(1f))
                                TextButton(add) { Text("新增事项") }
                            }
                        }
                    }
                }
            }
            if(showCalendar) MonthPanel(day, setDay = setDay)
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
            Row(Modifier.weight(1f).clickable(onClick = open).padding(vertical = if (compact) 6.dp else 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(row.time ?: "全天", Modifier.width(if (compact) 58.dp else 83.dp),
                    fontWeight = FontWeight.Medium, color = colors.onSurfaceVariant, maxLines = 1)
                Box(Modifier.width(3.dp).height(if (compact) 23.dp else 30.dp)
                    .background(if (row.todo?.completed == true) colors.outlineVariant else colors.primary, RoundedCornerShape(3.dp)))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(row.title, fontWeight = FontWeight.SemiBold,
                        color = if (row.todo?.completed == true) colors.onSurfaceVariant else colors.onSurface,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            row.todo?.let { todo ->
                Checkbox(todo.completed, { complete(todo) }, modifier = Modifier.semantics {
                    contentDescription = if (todo.completed) "撤销完成" else "完成待办"
                })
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

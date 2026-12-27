package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.data.db.widget.WidgetCourse
import com.xingheyuzhuan.shiguangschedule.data.repository.WidgetRepository
import com.xingheyuzhuan.shiguangschedule.ui.formatCourseNameForDisplay
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform
import org.jetbrains.compose.resources.painterResource
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.refresh_24px
import java.time.*
import java.time.format.DateTimeFormatter

internal fun widgetLocale(tag: String = WindowsPrefs.get("language", "")) = tag.takeIf { it.isNotBlank() }
    ?.let(java.util.Locale::forLanguageTag) ?: java.util.Locale.getDefault(java.util.Locale.Category.DISPLAY)

internal fun widgetLabel(key: String, locale: java.util.Locale = widgetLocale()): String {
    val bundle = java.util.ResourceBundle.getBundle("WidgetLabels", locale)
    return if (bundle.containsKey(key)) bundle.getString(key) else key
}

internal fun widgetSectionTitle(title: String, locale: java.util.Locale = widgetLocale()): String = when {
    title.startsWith("今日剩余 ") -> widgetLabel("今日剩余 %d 节", locale).format(title.substringAfter(' ').substringBefore(' ').toInt())
    title.startsWith("今天 ") || title.startsWith("明天 ") || title.startsWith("后天 ") -> widgetLabel(title.substringBefore(' '), locale) + " " + title.substringAfter(' ')
    else -> widgetLabel(title, locale)
}

internal enum class WidgetMode(val title:String) {
    Agenda("今日安排"), Tiny("下一节课"), Compact("紧凑课表"), Vertical("课程列表"), TwoDays("今明两天"), Tasks("待办列表")
}

internal fun DesktopTodo.widgetCompletionToken(): String? =
    completedAt?.takeIf { completed }?.let { "$id:$it" }

private const val widgetUndoMinutes = 3L
private val widgetClock = DateTimeFormatter.ofPattern("HH:mm")
private val widgetDate = DateTimeFormatter.ofPattern("M/d")

internal data class WidgetTaskMetadata(val range: String?, val time: String?, val location: String?)

private fun DesktopTodo.completionTime(): LocalDateTime? =
    completedAt?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

private fun DesktopTodo.completedWithinWidgetWindow(now: LocalDateTime): Boolean =
    completionTime()?.let { it <= now && it > now.minusMinutes(widgetUndoMinutes) } == true

private fun String?.widgetDate() = this?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

private fun String?.widgetTime() = this?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

private fun DesktopTodo.scheduleEnd(): LocalDate? = endDate.widgetDate() ?: dueDate.widgetDate()

private fun DesktopTodo.deadlineClock(): LocalTime? = endTime.widgetTime() ?: startTime.widgetTime()

private fun DesktopTodo.isWidgetExpired(day: LocalDate, time: LocalTime): Boolean =
    scheduleEnd()?.let { end -> end < day || (end == day && deadlineClock()?.let { time > it } == true) } == true

private fun DesktopTodo.widgetGroupDate(day: LocalDate): LocalDate =
    if (covers(day.toString())) day else LocalDate.parse(dueDate)

private fun widgetDayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "今天"
    today.plusDays(1) -> "明天 ${date.format(widgetDate)}"
    today.plusDays(2) -> "后天 ${date.format(widgetDate)}"
    else -> date.format(widgetDate)
}

internal fun widgetSections(mode:WidgetMode,day:LocalDate,time:LocalTime,courses:List<WidgetCourse>,
    tasks:List<DesktopTodo>,options:WidgetPreferences, hidden: Set<String> = emptySet()):List<Pair<String,List<DayRow>>> {
    val key=day.toString()
    val tomorrow=day.plusDays(1).toString()
    val active=courses.filterNot {it.isSkipped}.sortedBy {it.startTime}
    val today=active.filter {it.date==key}
    val remaining=today.filter {runCatching {LocalTime.parse(it.endTime)>time}.getOrDefault(true)}
    val next=active.filter {it.date==tomorrow}
    fun course(c:WidgetCourse):DayRow {
        val name=if(mode in setOf(WidgetMode.Tiny,WidgetMode.Compact)) c.widgetShortName?.takeIf(String::isNotBlank) ?: formatCourseNameForDisplay(c.name) else c.name
        return DayRow("c-"+c.id.removeSuffix("-"+c.date),name,c.startTime,listOf(c.position,c.teacher).filter(String::isNotBlank).joinToString(" · "))
    }
    fun task(todo: DesktopTodo): DayRow {
        val time = todo.startTime.widgetTime()?.format(widgetClock)?.let { start ->
            todo.endTime.widgetTime()?.let { "$start - ${it.format(widgetClock)}" } ?: start
        }
        val range = todo.endDate.widgetDate()?.let { "${todo.dueDate.widgetDate()?.format(widgetDate)} - ${it.format(widgetDate)}" }
        val metadata = WidgetTaskMetadata(range, time, todo.location.trim().takeIf(String::isNotEmpty))
        return DayRow("t-${todo.id}", todo.title, todo.startTime, "", todo, metadata)
    }
    val now = day.atTime(time)
    val visible = tasks.filter { todo ->
        todo.dueDate.widgetDate() != null && !todo.deleted &&
            (!todo.completed || (todo.completedWithinWidgetWindow(now) && todo.widgetCompletionToken() !in hidden))
    }
    val chronological = compareBy<DesktopTodo> { it.widgetGroupDate(day) }.thenBy { it.startTime }
        .thenBy { it.createdAt }.thenBy { it.id }
    val emptyLabel=if(today.isEmpty()) "今日无课" else "今日课程已结束"
    return when(mode) {
        WidgetMode.Tiny -> listOf((if(remaining.isEmpty())emptyLabel else "今日剩余 ${remaining.size} 节") to remaining.take(1).map(::course))
        WidgetMode.Compact -> if(remaining.isNotEmpty()) listOf("今日剩余 ${remaining.size} 节" to remaining.map(::course))
            else listOf((if(next.isEmpty())emptyLabel else "明日课程") to next.map(::course))
        WidgetMode.Vertical -> listOf((if(remaining.isEmpty())emptyLabel else "今日剩余课程") to remaining.map(::course))
        WidgetMode.TwoDays -> listOf("今天" to remaining.map(::course),"明天" to next.map(::course))
        WidgetMode.Tasks,WidgetMode.Agenda -> buildList {
            if (options.showOverdue) {
                val late = visible.filter { it.isWidgetExpired(day, time) }
                    .sortedWith(compareByDescending<DesktopTodo> {
                        val date = requireNotNull(it.scheduleEnd())
                        it.deadlineClock()?.let(date::atTime) ?: date.plusDays(1).atStartOfDay()
                    }.thenByDescending { it.createdAt }.thenByDescending { it.id })
                    .take(options.overdueLimit)
                if (late.isNotEmpty()) add("已逾期" to late.map(::task))
            }
            val upcoming = visible.filterNot { it.isWidgetExpired(day, time) }.sortedWith(chronological)
                .groupBy { it.widgetGroupDate(day) }
            val due = upcoming[day].orEmpty().map(::task)
            val events = if (mode == WidgetMode.Agenda) due + today.map(::course) else due
            add(widgetDayLabel(day, day) to events.sortedWith(compareBy<DayRow> { it.time != null }.thenBy { it.time }))
            upcoming.filterKeys { it > day }.forEach { (date, rows) ->
                add(widgetDayLabel(date, day) to rows.map(::task))
            }
        }
    }
}

@Composable internal fun WidgetView(cloud:DesktopCloudSync,day:LocalDate,open:(String)->Unit,add:()->Unit) {
    val repo=remember {KoinPlatform.getKoin().get<WidgetRepository>()}
    val courses by remember(day) {repo.getWidgetCoursesByDateRange(day.toString(),day.plusDays(1).toString())}.collectAsState(emptyList())
    val week by remember(day) {repo.getCurrentWeekFlow()}.collectAsState(null)
    val todos by cloud.todos.snapshot.collectAsState()
    val rev by WindowsPrefs.changes.collectAsState()
    val mode=remember(rev){WidgetMode.entries.firstOrNull {it.name==WindowsPrefs.get("widget.mode","Agenda")} ?: WidgetMode.Agenda}
    var time by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(day, todos, courses) {
        while (true) {
            val now = LocalDateTime.now()
            time = now.toLocalTime()
            val todoTransitions = todos.visibleTodos().asSequence().mapNotNull { todo ->
                if (todo.completed) todo.completionTime()?.plusMinutes(widgetUndoMinutes)
                else todo.scheduleEnd()?.takeIf { it == day }?.let { date ->
                    todo.deadlineClock()?.let(date::atTime)?.plusNanos(1)
                }
            }
            val courseTransitions = courses.asSequence().filter { !it.isSkipped }.flatMap { course ->
                val courseDate = runCatching { LocalDate.parse(course.date) }.getOrNull() ?: return@flatMap emptySequence()
                if (courseDate != day) return@flatMap emptySequence()
                sequenceOf(course.startTime, course.endTime).mapNotNull { clock ->
                    runCatching { courseDate.atTime(LocalTime.parse(clock)).plusNanos(1) }.getOrNull()
                }
            }
            val transition = (todoTransitions + courseTransitions).filter { it > now }.minOrNull()
            val wait = transition?.let { Duration.between(now, it).toMillis() + 1 } ?: 60_000L
            delay(wait.coerceIn(1L, 60_000L))
        }
    }
    val hidden = remember(rev) { WindowsPrefs.get("widget.hidden-completions", "").lineSequence().toSet() }
    val sections = remember(mode, day, time, courses, todos, rev) {
        widgetSections(mode, day, time, courses, todos.visibleTodos(), WidgetOptions.widgetPreferences(), hidden)
    }
    var menu by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(day.format(java.time.format.DateTimeFormatter.ofPattern(if (widgetLocale().language == "en") "MMM d" else "M月d日", widgetLocale())),style=MaterialTheme.typography.titleLarge)
                week?.let {Text(widgetLabel("第 %d 周").format(it),style=MaterialTheme.typography.labelSmall)}
            }
            Box {
                TextButton({menu=true}){Text(widgetLabel(mode.title)+" ▾")}
                DropdownMenu(menu,{menu=false}) { WidgetMode.entries.forEach { it->
                    DropdownMenuItem(text={Text(widgetLabel(it.title))},onClick={WindowsPrefs.put("widget.mode",it.name);menu=false})
                } }
            }
            IconButton(onClick = cloud::requestSync, modifier = Modifier.size(32.dp)) {
                Icon(painterResource(Res.drawable.refresh_24px), contentDescription = widgetLabel("云端同步"),
                    modifier = Modifier.size(20.dp))
            }
            TextButton(add,contentPadding=PaddingValues(3.dp)){Text(widgetLabel("＋ 新增"))}
        }
        LazyColumn(verticalArrangement=Arrangement.spacedBy(4.dp)) {
            sections.forEach {(title,rows)->
                item {
                    Text(widgetSectionTitle(title), style = MaterialTheme.typography.labelMedium,
                        color = if (title == "已逾期") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp))
                }
                if(rows.isEmpty() && !title.contains("无课") && !title.contains("结束")) item {Text(widgetLabel("没有安排"),style=MaterialTheme.typography.bodySmall)}
                items(rows, key = { row -> "$title/${row.key}" }) { row ->
                    DayItem(row, true, { open(row.key) }, hideCompleted = { todo ->
                        todo.widgetCompletionToken()?.let { token ->
                            val now = LocalDateTime.now()
                            val live = todos.visibleTodos().filter { it.completedWithinWidgetWindow(now) }
                                .mapNotNull(DesktopTodo::widgetCompletionToken).toSet()
                            if (token in live) {
                                WindowsPrefs.put("widget.hidden-completions", ((hidden intersect live) + token).joinToString("\n"))
                            }
                        }
                    }) { todo ->
                        scope.launch {
                            cloud.exclusive {
                                cloud.todos.complete(todo.id, !todo.completed, todo.widgetCompletionToken())
                                cloud.afterTodoEdit()
                            }
                        }
                    }
                }
            }
        }
    }
}

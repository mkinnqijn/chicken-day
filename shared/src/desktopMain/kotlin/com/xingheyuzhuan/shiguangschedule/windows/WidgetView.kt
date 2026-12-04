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
import java.time.*

internal enum class WidgetMode(val title:String) {
    Agenda("今日安排"), Tiny("下一节课"), Compact("紧凑课表"), Vertical("课程列表"), TwoDays("今明两天"), Tasks("待办列表")
}

internal fun DesktopTodo.widgetCompletionToken(): String? =
    completedAt?.takeIf { completed }?.let { "$id:$it" }

private fun DesktopTodo.completedWithinWidgetWindow(now: LocalDateTime): Boolean =
    completedAt?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }?.let {
        it <= now && it.isAfter(now.minusMinutes(3))
    } == true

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
    fun task(t:DesktopTodo) = DayRow("t-"+t.id,t.title,t.startTime ?: t.endTime,listOfNotNull(t.location.takeIf(String::isNotBlank),t.group).joinToString(" · "),t)
    val now = day.atTime(time)
    val visible = tasks.filter { todo ->
        !todo.deleted && (!todo.completed || (todo.completedWithinWidgetWindow(now) && todo.widgetCompletionToken() !in hidden))
    }
    fun deadline(todo: DesktopTodo): LocalDateTime? {
        val end = todo.endDate ?: todo.dueDate ?: return null
        val at = todo.endTime ?: todo.startTime
        return runCatching { LocalDate.parse(end).atTime(at?.let(LocalTime::parse) ?: LocalTime.MAX) }.getOrNull()
    }
    val chronological = compareBy<DesktopTodo> { it.dueDate }.thenBy { it.startTime }
        .thenBy { it.createdAt }.thenBy { it.id }
    val emptyLabel=if(today.isEmpty()) "今日无课" else "今日课程已结束"
    return when(mode) {
        WidgetMode.Tiny -> listOf((if(remaining.isEmpty())emptyLabel else "今日剩余 ${remaining.size} 节") to remaining.take(1).map(::course))
        WidgetMode.Compact -> if(remaining.isNotEmpty()) listOf("今日剩余 ${remaining.size} 节" to remaining.map(::course))
            else listOf((if(next.isEmpty())emptyLabel else "明日课程") to next.map(::course))
        WidgetMode.Vertical -> listOf((if(remaining.isEmpty())emptyLabel else "今日剩余课程") to remaining.map(::course))
        WidgetMode.TwoDays -> listOf("今天" to remaining.map(::course),"明天" to next.map(::course))
        WidgetMode.Tasks,WidgetMode.Agenda -> buildList {
            val due=visible.filter {it.covers(key) && deadline(it)?.isBefore(now) != true}.sortedWith(chronological).map(::task)
            val events=if(mode==WidgetMode.Agenda) due+today.map(::course) else due
            add("今天" to events.sortedWith(compareBy<DayRow>{ it.time!=null }.thenBy {it.time}))
            if(options.showOverdue) {
                val late=visible.filter { deadline(it)?.isBefore(now) == true }
                    .sortedWith(compareByDescending<DesktopTodo>(::deadline).thenByDescending { it.createdAt }.thenByDescending { it.id }).take(options.overdueLimit)
                if(late.isNotEmpty()) add("已逾期" to late.map {task(it).copy(time=it.endDate ?: it.dueDate)})
            }
            val upcoming=visible.filter { (it.dueDate ?: "")>key }.sortedWith(chronological)
            upcoming.groupBy {it.dueDate!!}.forEach { (date,rows)-> add(date to rows.map(::task)) }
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
    var time by remember {mutableStateOf(LocalTime.now())}
    LaunchedEffect(day){while(true){time=LocalTime.now();delay(30_000)}}
    val hidden = remember(rev) { WindowsPrefs.get("widget.hidden-completions", "").lineSequence().toSet() }
    val sections = remember(mode, day, time, courses, todos, rev) {
        widgetSections(mode, day, LocalTime.now(), courses, todos.visibleTodos(), WidgetOptions.widgetPreferences(), hidden)
    }
    var menu by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${day.monthValue}月${day.dayOfMonth}日",style=MaterialTheme.typography.titleLarge)
                week?.let {Text("第 ${it} 周",style=MaterialTheme.typography.labelSmall)}
            }
            Box {
                TextButton({menu=true}){Text(mode.title+" ▾")}
                DropdownMenu(menu,{menu=false}) { WidgetMode.entries.forEach { it->
                    DropdownMenuItem(text={Text(it.title)},onClick={WindowsPrefs.put("widget.mode",it.name);menu=false})
                } }
            }
            TextButton(add,contentPadding=PaddingValues(3.dp)){Text("＋ 新增")}
        }
        LazyColumn(verticalArrangement=Arrangement.spacedBy(4.dp)) {
            sections.forEach {(title,rows)->
                item { Text(title,style=MaterialTheme.typography.labelMedium,modifier=Modifier.padding(top=6.dp)) }
                if(rows.isEmpty() && !title.contains("无课") && !title.contains("结束")) item {Text("没有安排",style=MaterialTheme.typography.bodySmall)}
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

package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaSnapshot
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import kotlinx.coroutines.launch
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

internal val overviewWeekHeight = 39.dp

internal fun overviewMarkedDates(snapshot: DesktopAgendaSnapshot, first: LocalDate, last: LocalDate): Set<LocalDate> {
    val dates = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.toList()
    // Keep old malformed rows in the database so they can be edited, but don't plot them.
    val active = snapshot.visibleTodos().mapNotNull { row ->
        val start = row.dueDate?.agendaDate()?.toJavaLocalDate() ?: return@mapNotNull null
        val end = row.endDate?.let {
            it.agendaDate()?.toJavaLocalDate() ?: return@mapNotNull null
        } ?: start
        if (end < start) return@mapNotNull null
        row to (start..end)
    }
    val materialized = snapshot.todos.groupBy { it.seriesId }
    return buildSet {
        for (date in dates) if (active.any { (_, range) -> date in range }) add(date)
        val repeating = active.filter { (row, _) -> row.seriesId != null && row.rule != null }
        for ((series, todos) in repeating.groupBy { it.first.seriesId }) {
            val (template, range) = todos.minWith(compareBy({ it.first.occurrenceDate ?: it.first.dueDate }, { it.first.id }))
            val rule = requireNotNull(template.rule)
            if (rule.frequency == AgendaFrequency.Daily && rule.createsNextOnCompletion) continue
            val span = ChronoUnit.DAYS.between(range.start, range.endInclusive)
            val occupied = materialized[series].orEmpty().mapNotNull { it.occurrenceDate }.toSet()
            for (occurrence in rule.startsBetween(first.minusDays(span).toKotlinLocalDate(), last.toKotlinLocalDate())) {
                if (occurrence.toString() in occupied) continue
                val from = occurrence.toJavaLocalDate()
                val through = from.plusDays(span)
                addAll(dates.filter { it in from..through })
            }
        }
    }
}

@Composable
internal fun OverviewMonthCalendar(
    day: LocalDate,
    snapshot: DesktopAgendaSnapshot,
    expansion: Float,
    setExpansion: (Float) -> Unit,
    select: (LocalDate) -> Unit
) {
    val initial = rememberSaveable { YearMonth.from(day).toString() }.let(YearMonth::parse)
    val pageCount = 2400
    val centerPage = pageCount / 2
    val pager = rememberPagerState(initialPage = centerPage) { pageCount }
    val month = initial.plusMonths((pager.currentPage - centerPage).toLong())
    val today = LocalDate.now()
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val travelPx = with(LocalDensity.current) { (overviewWeekHeight * 5).toPx() }
    val currentExpansion by rememberUpdatedState(expansion)
    var lastSelection by rememberSaveable { mutableStateOf(day.toString()) }

    fun goTo(target: YearMonth) {
        val page = (centerPage + ChronoUnit.MONTHS.between(initial, target)).coerceIn(0, pageCount.toLong() - 1).toInt()
        if (pager.currentPage != page) scope.launch { pager.animateScrollToPage(page) }
    }
    fun adjust(delta: Float) = setExpansion((currentExpansion + delta / travelPx).coerceIn(0f, 1f))
    LaunchedEffect(day) {
        if (lastSelection != day.toString()) {
            lastSelection = day.toString()
            goTo(YearMonth.from(day))
        }
    }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp)
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.PageUp -> goTo(month.minusMonths(1))
                    Key.PageDown -> goTo(month.plusMonths(1))
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.focusable().testTag("overview-month-calendar")
            .pointerInput(month) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val change = event.changes.firstOrNull() ?: continue
                        val scroll = change.scrollDelta
                        if (event.keyboardModifiers.isShiftPressed || abs(scroll.x) > abs(scroll.y)) {
                            val delta = if (scroll.x != 0f) scroll.x else scroll.y
                            if (delta != 0f) goTo(month.plusMonths(if (delta > 0f) 1 else -1))
                            change.consume()
                        } else if (scroll.y != 0f) {
                            adjust(-scroll.y * travelPx)
                            change.consume()
                        }
                    }
                }
            }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${month.year}年${month.monthValue}月", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ goTo(month.minusMonths(1)) }, modifier = Modifier.semantics { contentDescription = "上一月" }) {
                    Text("‹")
                }
                TextButton({ goTo(YearMonth.from(today)); select(today) }) { Text("今天") }
                TextButton({ goTo(month.plusMonths(1)) }, modifier = Modifier.semantics { contentDescription = "下一月" }) {
                    Text("›")
                }
                TextButton({ setExpansion(if (expansion > .5f) 0f else 1f) },
                    modifier = Modifier.semantics { stateDescription = if (expansion > .5f) "月历" else "选中周" }) {
                    Text(if (expansion > .5f) "收起月历" else "展开月历")
                }
            }
            Row(Modifier.fillMaxWidth().height(24.dp)) {
                for (label in "一二三四五六日") {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(label.toString(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(overviewWeekHeight * (1 + expansion * 5)).clipToBounds()
                .draggable(rememberDraggableState(::adjust), Orientation.Vertical)
                .pointerInput(month) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.type != PointerType.Mouse) return@awaitEachGesture
                        var travel = 0f
                        val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                            travel = overSlop
                            change.consume()
                        } ?: return@awaitEachGesture
                        val released = horizontalDrag(start.id) { change ->
                            travel += change.positionChange().x
                            change.consume()
                        }
                        if (released && abs(travel) > 40.dp.toPx()) {
                            goTo(month.plusMonths(if (travel < 0f) 1 else -1))
                        }
                    }
                }.testTag("overview-month-grid")) {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth()) { page ->
                    val pageMonth = initial.plusMonths((page - centerPage).toLong())
                    val first = monthGridStart(pageMonth)
                    val dates = remember(first) { List(42) { first.plusDays(it.toLong()) } }
                    val markers = remember(snapshot, first) { overviewMarkedDates(snapshot, first, dates.last()) }
                    val selectedWeek = (dates.indexOf(day).coerceAtLeast(0) / 7)
                    Column(Modifier.fillMaxWidth()
                        .offset(y = -overviewWeekHeight * (selectedWeek * (1 - expansion)))
                        .wrapContentHeight(Alignment.Top, unbounded = true)) {
                        for (week in dates.chunked(7)) {
                            Row(Modifier.fillMaxWidth().height(overviewWeekHeight)) {
                                for (date in week) {
                                    val selected = date == day
                                    val marked = date in markers
                                    val highlight = when {
                                        selected -> colors.primary
                                        date == today -> colors.surfaceVariant
                                        else -> Color.Transparent
                                    }
                                    Box(Modifier.weight(1f).fillMaxHeight().clickable { select(date) }
                                        .semantics {
                                            contentDescription = date.toString()
                                            this.selected = selected
                                            if (marked) stateDescription = "有待办"
                                        }, contentAlignment = Alignment.Center) {
                                        Box(Modifier.size(34.dp).background(highlight, CircleShape),
                                            contentAlignment = Alignment.Center) {
                                            Text(date.dayOfMonth.toString(), color = when {
                                                selected -> colors.onPrimary
                                                date.month == pageMonth.month -> colors.onSurface
                                                else -> colors.onSurfaceVariant.copy(alpha = .6f)
                                            })
                                            if (marked && !selected) {
                                                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp)
                                                    .size(4.dp).background(colors.primary, CircleShape))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun monthGridStart(month: YearMonth): LocalDate {
    val first = month.atDay(1)
    return first.minusDays((first.dayOfWeek.value - 1).toLong())
}

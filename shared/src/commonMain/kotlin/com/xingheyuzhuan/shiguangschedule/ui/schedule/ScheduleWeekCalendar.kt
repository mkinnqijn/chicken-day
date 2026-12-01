package com.xingheyuzhuan.shiguangschedule.ui.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

internal const val SCHEDULE_PAGER_CENTER = Int.MAX_VALUE / 2

internal data class ScheduleWeekCalendar(
    val today: LocalDate,
    val firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
    val semesterStart: LocalDate? = null,
    val pagerAnchor: LocalDate = today.startOfScheduleWeek(firstDayOfWeek)
) {
    private val firstTeachingWeek = semesterStart?.startOfScheduleWeek(firstDayOfWeek)

    val currentWeekStart = today.startOfScheduleWeek(firstDayOfWeek)
    val currentWeekNumber = weekNumberAt(currentWeekStart)

    fun dateAtPage(page: Int): LocalDate =
        pagerAnchor.plus(page - SCHEDULE_PAGER_CENTER, DateTimeUnit.WEEK)

    fun weekNumberAt(weekStart: LocalDate): Int? =
        firstTeachingWeek?.let { it.daysUntil(weekStart) / 7 + 1 }

    fun pageForWeek(week: Int): Int? =
        weekNumberAt(pagerAnchor)?.let { SCHEDULE_PAGER_CENTER + (week - it) }
}

internal class ScheduleWeekBrowsing {
    private val _page = MutableStateFlow(SCHEDULE_PAGER_CENTER)
    val page = _page.asStateFlow()

    private var anchorDate: LocalDate? = null
    private var anchorWeekOffset: Int? = null
    private var anchoredTableId: String? = null

    fun browsePage(page: Int) {
        _page.value = page
    }

    fun calendar(
        today: LocalDate,
        firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
        semesterStart: LocalDate? = null,
        tableId: String? = null
    ): ScheduleWeekCalendar {
        if (tableId != null && tableId != anchoredTableId) {
            anchoredTableId = tableId
            anchorWeekOffset = null
        }

        val previousAnchor = (anchorDate ?: today).startOfScheduleWeek(firstDayOfWeek)
        val firstTeachingWeek = semesterStart?.startOfScheduleWeek(firstDayOfWeek)
        val anchor = if (firstTeachingWeek == null) {
            previousAnchor
        } else {
            // Keep page indices tied to the same teaching weeks when settings sync changes dates.
            val offset = anchorWeekOffset ?: (firstTeachingWeek.daysUntil(previousAnchor) / 7)
                .also { anchorWeekOffset = it }
            firstTeachingWeek.plus(offset, DateTimeUnit.WEEK)
        }
        anchorDate = anchor
        return ScheduleWeekCalendar(today, firstDayOfWeek, semesterStart, anchor)
    }
}

internal fun LocalDate.startOfScheduleWeek(firstDayOfWeek: DayOfWeek): LocalDate {
    val offset = (dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber + 7) % 7
    return minus(offset, DateTimeUnit.DAY)
}

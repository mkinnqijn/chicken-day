package com.xingheyuzhuan.shiguangschedule.ui.schedule

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScheduleWeekBrowsingTest {
    private val semesterStart = LocalDate(2026, 9, 2)
    private val sunday = LocalDate(2026, 9, 20)
    private val monday = LocalDate(2026, 9, 21)

    @Test
    fun coldStartStartsAtTheActualTeachingWeek() {
        val previous = ScheduleWeekBrowsing()
        previous.browsePage(SCHEDULE_PAGER_CENTER + 8)

        val reopened = ScheduleWeekBrowsing()
        val calendar = reopened.calendar(monday, semesterStart = semesterStart)

        assertEquals(SCHEDULE_PAGER_CENTER, reopened.page.value)
        assertEquals(4, calendar.currentWeekNumber)
        assertEquals(monday, calendar.dateAtPage(reopened.page.value))
    }

    @Test
    fun foregroundAfterWeekBoundaryUpdatesTheActualWeekAndKeepsTheBrowsingPage() {
        val browsing = ScheduleWeekBrowsing()
        val before = browsing.calendar(sunday, semesterStart = semesterStart)
        browsing.browsePage(checkNotNull(before.pageForWeek(2)))

        val after = browsing.calendar(monday, semesterStart = semesterStart)

        assertEquals(3, before.currentWeekNumber)
        assertEquals(4, after.currentWeekNumber)
        assertEquals(LocalDate(2026, 9, 7), after.dateAtPage(browsing.page.value))
        assertEquals(2, after.weekNumberAt(after.dateAtPage(browsing.page.value)))
    }

    @Test
    fun foregroundKeepsTheOriginalPageEvenWhenTheUserHadNotSwiped() {
        val browsing = ScheduleWeekBrowsing()
        val before = browsing.calendar(sunday, semesterStart = semesterStart)
        val after = browsing.calendar(monday, semesterStart = semesterStart)

        assertEquals(4, after.currentWeekNumber)
        assertEquals(before.currentWeekStart, after.dateAtPage(browsing.page.value))
    }

    @Test
    fun pageReentryAndCloudSemesterChangesKeepTheSelectedTeachingWeek() {
        val browsing = ScheduleWeekBrowsing()
        val before = browsing.calendar(sunday, semesterStart = semesterStart, tableId = "primary")
        val selectedPage = checkNotNull(before.pageForWeek(6))
        browsing.browsePage(selectedPage)

        val refreshed = browsing.calendar(sunday, semesterStart = semesterStart, tableId = "primary")
        assertEquals(selectedPage, browsing.page.value)
        assertEquals(before.dateAtPage(selectedPage), refreshed.dateAtPage(selectedPage))

        val synced = browsing.calendar(
            today = sunday,
            firstDayOfWeek = DayOfWeek.SUNDAY,
            semesterStart = LocalDate(2026, 9, 9),
            tableId = "primary"
        )
        assertEquals(3, synced.currentWeekNumber)
        assertEquals(selectedPage, synced.pageForWeek(6))
        assertEquals(6, synced.weekNumberAt(synced.dateAtPage(browsing.page.value)))
    }

    @Test
    fun sundayStartUsesSundayAsTheFirstDayOfTheCurrentPage() {
        val browsing = ScheduleWeekBrowsing()
        val calendar = browsing.calendar(sunday, DayOfWeek.SUNDAY, semesterStart)

        assertEquals(4, calendar.currentWeekNumber)
        assertEquals(sunday, calendar.dateAtPage(browsing.page.value))
    }

    @Test
    fun lateSemesterConfigurationKeepsTheDateBeingBrowsed() {
        val browsing = ScheduleWeekBrowsing()
        val before = browsing.calendar(sunday)
        browsing.browsePage(SCHEDULE_PAGER_CENTER + 2)

        val after = browsing.calendar(sunday, semesterStart = semesterStart)

        assertNull(before.currentWeekNumber)
        assertEquals(before.dateAtPage(browsing.page.value), after.dateAtPage(browsing.page.value))
        assertEquals(3, after.currentWeekNumber)
        assertEquals(5, after.weekNumberAt(after.dateAtPage(browsing.page.value)))
    }

    @Test
    fun switchingCourseTablesKeepsTheDisplayedCalendarWeek() {
        val browsing = ScheduleWeekBrowsing()
        val before = browsing.calendar(monday, semesterStart = semesterStart, tableId = "primary")
        browsing.browsePage(checkNotNull(before.pageForWeek(5)))

        val other = browsing.calendar(
            today = monday,
            semesterStart = LocalDate(2026, 9, 7),
            tableId = "other"
        )

        assertEquals(before.dateAtPage(browsing.page.value), other.dateAtPage(browsing.page.value))
        assertEquals(4, other.weekNumberAt(other.dateAtPage(browsing.page.value)))
    }
}

package com.xingheyuzhuan.shiguangschedule.ui.schedule

import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWeek
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWithWeeks
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableComboRule
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeSlotSelection
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WeeklyCourseLayoutTest {
    private val monday = LocalDate(2026, 12, 14)
    private val wednesday = LocalDate(2026, 12, 16)
    private val dates = scheduleWindowDates(monday, wednesday)
    private val base = listOf(
        TimeSlot("base", 1, "08:00", "08:45"),
        TimeSlot("base", 2, "09:00", "09:45")
    )
    private val alternate = listOf(
        TimeSlot("late", 1, "10:00", "10:45"),
        TimeSlot("late", 2, "11:00", "11:45")
    )
    private val rule = TimeTableComboRule("r", "combo", "late", "2026-12-16", "2026-12-17")
    private val selection = TimeSlotSelection.forDates("base", listOf(rule), dates)
    private val slots = selection.resolve(dates, base + alternate)
    private val layout = WeeklyCourseLayout(slots)

    private fun course(
        day: Int,
        week: Int = 1,
        id: String = "course-$day",
        end: Int = 1,
        custom: Pair<String, String>? = null
    ) = CourseWithWeeks(
        Course(
            id = id, courseTableId = "grid", name = id, teacher = "", position = "", day = day,
            startSection = 1, endSection = end, colorInt = 0,
            isCustomTime = custom != null, customStartTime = custom?.first, customEndTime = custom?.second
        ),
        listOf(CourseWeek(id, week))
    )

    @Test
    fun sharedSelectionKeepsBaseStructureAndAppliesInclusiveOverridesOnce() {
        assertEquals(listOf("base", "late"), selection.tableIds)
        assertEquals(base, slots[monday])
        assertEquals(alternate, slots[wednesday])
        assertSame(slots[wednesday], slots[LocalDate(2026, 12, 17)])
        assertSame(slots[monday], slots[LocalDate(2026, 12, 18)])
        assertEquals(base, selection.resolve(dates, base)[wednesday])
        val partial = selection.resolve(dates, base + alternate.last())
        assertEquals(listOf(base.first(), alternate.last()), partial[wednesday])
        assertEquals(alternate, selection.resolve(dates, alternate)[wednesday])
        assertEquals(listOf("base"), TimeSlotSelection.forDates("base", emptyList(), dates).tableIds)
    }

    @Test
    fun hourlyCoordinatesAndLabelsUseTheActualDayOnBothSidesOfRuleChange() {
        val courses = listOf(course(2), course(3, end = 2), course(5))
        val blocks = layout.mergeCourses(courses, monday, 1, true, false, emptySet()).associateBy { it.day }
        assertEquals(8f, blocks.getValue(2).startSection)
        assertEquals(8.75f, blocks.getValue(2).endSection)
        assertEquals(10f, blocks.getValue(3).startSection)
        assertEquals(11.75f, blocks.getValue(3).endSection)
        assertEquals(8f, blocks.getValue(5).startSection)
        val actual = blocks.getValue(3).courseTimes["course-3"]
        assertEquals("10:00 - 11:45", courseTimeLabel(courses[1].course, actual, base, true, false))
    }

    @Test
    fun sectionCardsRetainRowsButDiscloseDifferentStartOrEndTimes() {
        val courses = listOf(course(2), course(3, end = 2))
        val blocks = layout.mergeCourses(courses, monday, 1, false, false, emptySet()).associateBy { it.day }
        assertEquals(0f, blocks.getValue(3).startSection)
        assertEquals(2f, blocks.getValue(3).endSection)
        val clock = blocks.getValue(3).courseTimes.getValue("course-3")
        assertEquals("10:00 - 11:45", courseTimeLabel(courses[1].course, clock, base, false, false))
        assertEquals("10:00 - 11:45", courseTimeLabel(courses[1].course, clock, listOf(alternate[0], base[1]), false, true))
        assertNull(courseTimeLabel(courses[1].course, clock, alternate, false, false))
        assertEquals("10:00", courseTimeLabel(courses[1].course, clock, alternate, false, true))
    }

    @Test
    fun customTimesAreProjectedWithinThatDaysPeriodsAndConflictDetailsKeepBothClocks() {
        val courses = listOf(course(3), course(3, id = "custom", custom = "10:15" to "10:30"))
        val blocks = layout.mergeCourses(courses, monday, 1, false, false, emptySet())
        val custom = blocks.single { it.courses.single().course.id == "custom" }
        assertEquals(1f / 3, custom.startSection, 0.001f)
        assertEquals(2f / 3, custom.endSection, 0.001f)
        assertEquals(2, custom.clusterCourses.size)
        assertEquals("10:00 - 10:45", custom.courseTimes.getValue("course-3").range)
        assertEquals("10:15 - 10:30", custom.courseTimes.getValue("custom").range)
    }

    @Test
    fun nextWeekPreviewUsesItsOwnClockAndHolidayWithoutMutatingCurrentWeek() {
        val courses = listOf(course(3, week = 2))
        val skipped = setOf("2026-12-23")
        val preview = layout.mergeCourses(courses, monday, 1, true, true, skipped).single()
        assertTrue(preview.isVisualDemoted)
        assertTrue(preview.isHoliday)
        assertEquals(8f, preview.startSection)
        assertTrue(layout.mergeCourses(courses, monday, 1, true, false, skipped).isEmpty())
        val actual = layout.mergeCourses(courses, LocalDate(2026, 12, 21), 2, true, false, skipped).single()
        assertFalse(actual.isVisualDemoted)
        assertEquals(preview.startSection, actual.startSection)
        assertEquals(preview.isHoliday, actual.isHoliday)
    }

    @Test
    fun markersFollowTodayButEachCachedPageHasItsOwnReferenceAxis() {
        assertEquals(alternate, layout.axis(monday, wednesday))
        assertEquals(base, layout.axis(LocalDate(2026, 12, 21), wednesday))
        assertEquals(1, currentScheduleSection(slots.getValue(wednesday), LocalTime(10, 15)))
        assertEquals(-1, currentScheduleSection(slots.getValue(wednesday), LocalTime(10, 45)))
        assertEquals(-1, currentScheduleSection(slots.getValue(monday), LocalTime(10, 15)))
        val far = scheduleWindowDates(LocalDate(2027, 3, 1), wednesday)
        assertTrue(wednesday in far)
        assertTrue(LocalDate(2027, 3, 21) in far)
    }

    @Test
    fun sundayStartGridTapAndDragResolveSamePhysicalDateAsRendering() {
        val sunday = LocalDate(2026, 12, 13)
        val config = CourseTableConfig("grid", semesterStartDate = "2026-12-14", firstDayOfWeek = 7)
        assertEquals(sunday, config.courseDate(1, 7))
        assertEquals(wednesday, config.courseDate(1, 3))
        assertEquals(LocalDate(2026, 12, 23), config.courseDate(2, 3))
        assertNull(config.courseDate(1, 8))
        val blocks = layout.mergeCourses(listOf(course(7), course(3)), sunday, 1, true, false, emptySet())
        assertEquals(10f, blocks.single { it.day == 3 }.startSection)
        assertEquals(8f, blocks.single { it.day == 7 }.startSection)
        val target = slots.getValue(config.courseDate(1, 3)!!)
        assertEquals(1..2, sectionDropRange(target, 0f, 2f, floating = false))
        assertEquals(1..2, sectionDropRange(target, 1f, 2f, floating = true))
        assertNull(sectionDropRange(target.take(1), 1f, 2f, floating = true))
        assertNull(sectionDropRange(target, 2f, 3f, floating = false))
        assertEquals(LocalTime(23, 59), hourToGridTime(24f))
        assertEquals(LocalTime(8, 59), hourToGridTime(8f + 59f / 60f))
    }

    @Test
    fun corruptSlotDoesNotLoseOtherDaysOrValidCustomTimes() {
        val broken = WeeklyCourseLayout(slots + (wednesday to listOf(alternate[0].copy(startTime = ""))))
        val courses = listOf(course(2), course(3), course(3, id = "custom", custom = "09:20" to "09:50"))
        val blocks = broken.mergeCourses(courses, monday, 1, true, false, emptySet())
        assertEquals(setOf("course-2", "custom"), blocks.map { it.courses.single().course.id }.toSet())
        assertNull(sectionDropRange(listOf(alternate[0].copy(startTime = "")), 0f, 1f, false))
    }
}

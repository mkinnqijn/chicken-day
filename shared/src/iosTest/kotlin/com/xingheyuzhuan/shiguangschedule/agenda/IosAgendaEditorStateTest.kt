package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaReminder
import com.xingheyuzhuan.shiguangschedule.cloud.IosSubTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosAgendaEditorStateTest {
    private val today = LocalDate(2026, 12, 15)
    private val start = LocalTime(10, 0)
    private val blank = IosTodoDraft(title = "Lab")

    @Test
    fun untimedDraftStaysUndatedUntilAnActualTimeOrDayIsChosen() {
        val schedule = IosEditorSchedule(blank)
        assertTrue(schedule.validRange)
        assertTrue(schedule.allDay)
        assertFalse(schedule.range)
        assertFalse(schedule.multiDay)
        assertEquals(blank, schedule.applyTo(blank))
        val timed = schedule.allDay(false, today, start)
        assertEquals("10:00", timed.startTime)
        assertEquals(today, timed.date)
        assertNull(timed.endTime)
        assertEquals("11:00", timed.range(true, today, start).endTime)
    }

    @Test
    fun roundingAndNewRangesMatchAndroidNearMidnight() {
        assertEquals(LocalTime(9, 0), roundedEditorStart(LocalTime(9, 29)))
        assertEquals(start, roundedEditorStart(LocalTime(9, 30)))
        assertEquals(LocalTime(23, 0), roundedEditorStart(LocalTime(23, 59)))
        val range = IosEditorSchedule(blank).range(true, today, LocalTime(23, 0))
        assertEquals("23:59", range.endTime)
        assertTrue(range.validRange)
    }

    @Test
    fun disablingModesOmitsStaleValuesButTogglingBackPreservesPickerChoices() {
        val draft = blank.copy(dueDate = "2026-12-15", endDate = "2026-12-17",
            startTime = "09:20", endTime = "13:15",
            reminder = IosAgendaReminder("BeforeStart", 5, persistent = true, strong = true))
        val picked = IosEditorSchedule(draft)
        val single = picked.range(false, today, start).multiDay(false, today)
        assertEquals(draft.copy(endDate = null, endTime = null), single.applyTo(draft))
        assertEquals(draft, single.range(true, today, start).multiDay(true, today).applyTo(draft))
        val allDay = picked.allDay(true, today, start)
        assertTrue(allDay.allDay)
        assertFalse(allDay.range)
        assertEquals(draft.copy(startTime = null, endTime = null, reminder = null), allDay.applyTo(draft))
        assertEquals("09:20", allDay.shownStart(start))
        assertEquals("09:20", allDay.allDay(false, today, start).startTime)
        assertEquals("13:15", allDay.range(true, today, start).endTime)
        assertEquals(blank, picked.selectDate(null).applyTo(draft))
    }

    @Test
    fun overnightRangeWorksOnlyOnDifferentDatesAndMovingStartClampsEndDay() {
        val schedule = IosEditorSchedule(blank).multiDay(true, today)
            .selectStart("23:30", today).selectEnd("01:15", today)
        assertFalse(schedule.validRange)
        val next = schedule.selectLastDate(LocalDate(2026, 12, 16), today)
        assertTrue(next.validRange)
        assertFalse(next.multiDay(false, today).validRange)
        val later = next.selectDate(LocalDate(2026, 12, 18))
        assertEquals("2026-12-18", later.endDate)
        assertFalse(later.validRange)
        assertTrue(later.selectEnd("23:55", today).validRange)
        assertEquals(today.toString(), next.selectLastDate(LocalDate(2026, 12, 13), today).endDate)
    }

    @Test
    fun importedEndOnlyTaskSurvivesEditingIncludingRepeatAndDueReminder() {
        val draft = blank.copy(dueDate = today.toString(), endTime = "17:45",
            notes = "Notes", flag = 2, groupId = 13, pinned = true,
            rule = AgendaRecurrence(AgendaFrequency.Weekly, today, interval = 2,
                weekdays = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY), count = 5, createsNextOnCompletion = false),
            reminder = IosAgendaReminder("BeforeDueDate", dayOffset = 2, time = "07:32", strong = true))
        val schedule = IosEditorSchedule(draft)
        assertTrue(schedule.validRange)
        assertTrue(schedule.range)
        assertFalse(schedule.allDay)
        assertNull(schedule.startTime)
        assertTrue(schedule.reminder.validFor(schedule))
        assertFalse(schedule.reminder.beforeStart(5).validFor(schedule))
        assertEquals(draft.copy(title = "Presentation"), schedule.applyTo(draft.copy(title = "Presentation")))
        assertEquals(draft, schedule.selectStart("12:00", today).selectStart(null, today).applyTo(draft))
    }

    @Test
    fun presetsAndCustomRemindersKeepOffsetsIndependentAndValidateBounds() {
        val timed = IosEditorSchedule(blank).selectStart("11:00", today)
        val original = timed.reminder.copy(days = "7", time = "06:15", strong = true, persistent = true)
        for (minutes in listOf(1, 5, 30, 60, 120)) {
            val preset = original.beforeStart(minutes)
            assertTrue(preset.validFor(timed))
            assertEquals(IosAgendaReminder("BeforeStart", minutes.toLong(), strong = true, persistent = true),
                timed.withReminder(preset, today).applyTo(blank).reminder)
            assertEquals(IosAgendaReminder("BeforeDueDate", dayOffset = 7, time = "06:15", strong = true, persistent = true),
                preset.copy(mode = "BeforeDueDate").toReminder())
        }
        assertTrue(original.beforeStart(10_080).validFor(timed))
        assertFalse(original.beforeStart(10_081).validFor(timed))
        assertFalse(original.beforeStart(-1).validFor(timed))
        assertFalse(original.morning().copy(days = "").validFor(timed))
        assertFalse(original.morning().copy(days = "367").validFor(timed))
        assertFalse(original.morning().copy(time = "24:00").validFor(timed))
        val morning = IosEditorSchedule(blank).withReminder(original.morning(), today)
        assertTrue(morning.allDay)
        assertEquals(today, morning.date)
        assertTrue(morning.reminder.validFor(morning))
        assertEquals(IosAgendaReminder("BeforeDueDate", dayOffset = 0, time = "08:00", strong = true, persistent = true),
            morning.applyTo(blank).reminder)
    }

    @Test
    fun invalidImportedValuesDoNotSilentlyDisappearOnSaveOrCalendarExport() {
        for (bad in listOf(
            blank.copy(startTime = "10:00"),
            blank.copy(endTime = "11:00"),
            blank.copy(endDate = "2026-01-01"),
            blank.copy(dueDate = "not a date"),
            blank.copy(dueDate = today.toString(), endDate = "2026-12-10"),
            blank.copy(dueDate = today.toString(), startTime = "25:10")
        )) assertFalse(IosEditorSchedule(bad).validRange)
    }

    @Test
    fun changingParentDoesNotOverwriteUntouchedChildrenOnAnotherDevice() {
        val rows = listOf(IosSubTodo(3, "Old", false), IosSubTodo(4, "Keep", true))
        val children = IosEditorChildren(rows, emptyList())
        val payload = children.check(4, false, original = true).edits()
        assertFalse(3L in payload.text)
        assertFalse(4L in payload.text)
        val synced = rows.map { it.copy(description = "Remote " + it.id) }
        val preview = payload.preview(synced, IosSubTodo::id, IosSubTodo::description,
            IosSubTodo::completed, ::IosSubTodo)
        assertEquals(listOf("Remote 3", "Remote 4"), preview.map(IosSubTodo::description))
        assertFalse(preview.last().completed)
        assertEquals(listOf("Old"), children.promote(3).edits().text[3L])
    }

    @Test
    fun childChangesCanBeCancelledAndPromotionKeepsLatestTextAndCheckedState() {
        val original = listOf(IosSubTodo(1, "Before", false), IosSubTodo(2, "Extra", true))
        val initial = IosEditorChildren(original, listOf("  New ", "", "Other"))
        val edited = initial.copy(text = initial.text + (1L to "After"))
            .check(1, true, original = false).check(2, false, original = true)
        val staged = edited.promote(1).remove(2)
        assertEquals("Before", initial.text[1L])
        assertFalse(original[0].completed)
        assertTrue(initial.edits().checked.isEmpty())
        assertTrue(initial.edits().promoted.isEmpty())
        val payload = staged.edits()
        assertEquals(setOf(1L), payload.promoted)
        assertEquals(mapOf(1L to true), payload.checked)
        assertEquals(listOf("After"), payload.text[1L])
        assertTrue(payload.text[2L].isNullOrEmpty())
        assertEquals(listOf("New", "Other"), payload.additions)
        assertEquals(listOf("New", "Other"), payload.preview(original, IosSubTodo::id, IosSubTodo::description,
            IosSubTodo::completed, ::IosSubTodo).map(IosSubTodo::description))
        assertEquals(edited, staged.undo(1).undo(2))
        assertTrue(edited.check(1, false, original = false).check(2, true, original = true).edits().checked.isEmpty())
        assertTrue(edited.copy(text = mapOf(1L to "  ")).promote(1).edits().promoted.isEmpty())
    }
}

package com.nevoit.cresto.data.todo

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoItemDateSemanticsTest {
    private val today = LocalDate.of(2026, 10, 19)

    @Test
    fun deadlineReminderUsesRangeEndAndStartReminderUsesRangeStart() {
        val start = LocalDate.of(2026, 12, 5)
        val end = start.plusDays(2)
        val nine = LocalTime.of(9, 0)
        val item = TodoItem(title = "Range", dueDate = start, endDate = end,
            startTime = LocalTime.of(8, 30), reminderMode = TodoReminderMode.BeforeDueDate,
            reminderDayOffset = 0, reminderTime = nine)

        assertEquals(end.atTime(nine), item.reminderDateTime())
        assertEquals(end.atTime(8, 0), item.copy(reminderTime = null, reminderDayOffset = null).reminderDateTime())
        assertEquals(end.minusDays(1).atTime(nine), item.copy(reminderDayOffset = 1).reminderDateTime())
        assertEquals(start.atTime(nine), item.copy(endDate = null).reminderDateTime())
        assertEquals(start.atTime(8, 20), item.copy(reminderMode = TodoReminderMode.BeforeStart,
            reminderOffsetMinutes = 10).reminderDateTime())
    }

    @Test
    fun multiDayItemIsActiveAndNotOverdueBetweenStartAndEnd() {
        val item = TodoItem(
            title = "Range",
            dueDate = today,
            endDate = today.plusDays(5),
            startTime = LocalTime.of(9, 0)
        )

        assertTrue(item.isActiveOn(today))
        assertTrue(item.isActiveOn(today.plusDays(3)))
        assertFalse(item.isOverdueAt(today, LocalTime.of(20, 0)))
        assertFalse(item.isOverdueAt(today.plusDays(5), LocalTime.of(8, 59)))
        assertTrue(item.isOverdueAt(today.plusDays(5), LocalTime.of(9, 1)))
    }

    @Test
    fun normalTodoKeepsSingleDayDeadlineSemantics() {
        val item = TodoItem(
            title = "Single day",
            dueDate = today,
            startTime = LocalTime.of(9, 0)
        )

        assertTrue(item.isActiveOn(today))
        assertTrue(item.isOverdueAt(today, LocalTime.of(9, 1)))
    }
}

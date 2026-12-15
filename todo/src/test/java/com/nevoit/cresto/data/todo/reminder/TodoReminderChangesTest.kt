package com.nevoit.cresto.data.todo.reminder

import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoReminderMode
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoReminderChangesTest {
    private val day = LocalDate.of(2030, 1, 9)
    private val todo = TodoItem(
        id = 21, title = "Design report", dueDate = day, endDate = day.plusDays(1),
        reminderMode = TodoReminderMode.BeforeDueDate, reminderTime = LocalTime.of(16, 0)
    )
    private val base = day.plusDays(1).atTime(16, 0)

    @Test fun addedMovedAndRemovedRemindersAreDiffedByLocalId() {
        val moved = todo.copy(reminderTime = LocalTime.of(18, 0))
        val new = todo.copy(id = 404)
        assertEquals(
            listOf(TodoReminderChange(21, base, base.plusHours(2)), TodoReminderChange(404, null, base)),
            todoReminderChanges(listOf(todo), listOf(moved, new))
        )
        for (inactive in listOf(
            emptyList(),
            listOf(todo.copy(isCompleted = true)),
            listOf(todo.copy(deletedAt = base)),
            listOf(todo.copy(reminderMode = null))
        )) {
            assertEquals(listOf(TodoReminderChange(21, base, null)), todoReminderChanges(listOf(todo), inactive))
        }
    }

    @Test fun notesAndOtherNonTimingEditsLeaveASnoozedReminderAlone() {
        assertTrue(todoReminderChanges(listOf(todo), listOf(todo.copy(
            title = "New title", notes = "More detail", reminderPersistent = true, groupId = 9
        ))).isEmpty())
        assertTrue(todo.acceptsReminderDelivery(base.toString(), base.plusMinutes(10)))
    }

    @Test fun staleAlarmCannotDeliverForReplacedOrInactiveTodo() {
        assertFalse(todo.copy(reminderTime = LocalTime.of(18, 0)).acceptsReminderDelivery(base.toString(), base))
        assertFalse(todo.copy(isCompleted = true).acceptsReminderDelivery(base.toString(), base))
        assertFalse(todo.copy(deletedAt = base).acceptsReminderDelivery(base.toString(), base))
        assertFalse(todo.copy(reminderMode = null).acceptsReminderDelivery(base.toString(), base))
    }

    @Test fun legacyAlarmWithoutBaseTagNeverRingsBeforeCurrentReminder() {
        assertFalse(todo.acceptsReminderDelivery(null, base.minusMinutes(1)))
        assertTrue(todo.acceptsReminderDelivery(null, base.plusMinutes(1)))
    }
}

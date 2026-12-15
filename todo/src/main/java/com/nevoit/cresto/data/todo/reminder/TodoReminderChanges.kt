package com.nevoit.cresto.data.todo.reminder

import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.reminderDateTime
import java.time.LocalDateTime

data class TodoReminderChange(
    val id: Int,
    val previous: LocalDateTime?,
    val current: LocalDateTime?
)

fun TodoItem.activeReminderTime(): LocalDateTime? =
    if (id > 0 && !isCompleted && deletedAt == null) reminderDateTime() else null

fun todoReminderChanges(before: Iterable<TodoItem>, after: Iterable<TodoItem>): List<TodoReminderChange> {
    fun Iterable<TodoItem>.activeTimes(): Map<Int, LocalDateTime> =
        mapNotNull { todo -> todo.activeReminderTime()?.let { todo.id to it } }.toMap()

    val previous = before.activeTimes()
    val current = after.activeTimes()
    return (previous.keys + current.keys).mapNotNull { id ->
        val oldTime = previous[id]
        val newTime = current[id]
        if (oldTime == newTime) null else TodoReminderChange(id, oldTime, newTime)
    }
}

internal fun TodoItem.acceptsReminderDelivery(
    scheduledBase: String?,
    now: LocalDateTime
): Boolean {
    val currentBase = activeReminderTime() ?: return false
    // An alarm scheduled by an older app version has no base tag. It must not ring
    // ahead of the newly stored due time. New alarms (including snoozes) carry a tag.
    return if (scheduledBase == null) currentBase <= now else currentBase.toString() == scheduledBase
}

package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

internal data class DesktopAgendaSnapshot(
    val todos: List<DesktopTodo> = emptyList(),
    val groups: List<DesktopAgendaGroup> = emptyList(),
    val loaded: Boolean = false
) {
    fun visibleTodos(): List<DesktopTodo> {
        val active = todos.filterNot(DesktopTodo::deleted)
        val earliest = active.asSequence().filter {
            !it.completed && it.seriesId != null && it.occurrenceDate != null &&
                it.rule?.let { rule -> rule.frequency == AgendaFrequency.Daily && rule.createsNextOnCompletion } == true
        }.groupBy { it.seriesId to it.ruleId }.mapValues { (_, rows) ->
            rows.minOf { requireNotNull(it.occurrenceDate) }
        }
        return active.filter {
            val first = earliest[it.seriesId to it.ruleId]
            it.completed || first == null || it.occurrenceDate == null || it.occurrenceDate == first
        }
    }
}

internal data class DesktopAgendaGroup(val id: Long, val name: String, val color: Long, val sortOrder: Long)

internal data class DesktopTodo(
    val id: Long,
    val draft: DesktopTodoDraft,
    val completed: Boolean,
    val createdAt: String,
    val completedAt: String?,
    val deleted: Boolean,
    val group: String?,
    val children: List<DesktopSubTodo>,
    val ruleId: String?,
    val seriesId: String?,
    val occurrenceDate: String?
) {
    val title get() = draft.title
    val dueDate get() = draft.dueDate
    val endDate get() = draft.endDate
    val startTime get() = draft.startTime
    val endTime get() = draft.endTime
    val location get() = draft.location
    val notes get() = draft.notes
    val rule get() = draft.rule

    fun covers(date: String): Boolean = dueDate?.let { date in it..(endDate ?: it) } == true
}

internal data class DesktopSubTodo(val id: Long, val description: String, val completed: Boolean)

internal enum class DesktopRepeatScope { OnlyThis, EntireSeries }

internal data class DesktopTodoDraft(
    val title: String = "",
    val dueDate: String? = null,
    val endDate: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val location: String = "",
    val notes: String = "",
    val pinned: Boolean = false,
    val flag: Long = 0,
    val groupId: Long? = null,
    val rule: AgendaRecurrence? = null,
    val reminder: DesktopAgendaReminder? = null
)

internal data class DesktopAgendaReminder(
    val mode: String,
    val offsetMinutes: Long? = null,
    val dayOffset: Long? = null,
    val time: String? = null,
    val persistent: Boolean = false,
    val strong: Boolean = false
)

internal fun Map<String, Any?>.agendaRule(): AgendaRecurrence? {
    val frequency = AgendaFrequency.entries.find { it.name == this["frequency"] } ?: return null
    val anchor = (this["anchorDate"] as? String)?.agendaDate() ?: return null
    val days = (this["monthDays"] as? String).agendaInts(1..31)
        .ifEmpty { setOfNotNull((this["monthDay"] as? Long)?.toInt()?.takeIf { it in 1..31 }) }
    val weekdays = (this["weekdays"] as? String)?.split(',').orEmpty()
        .mapNotNull { name -> DayOfWeek.entries.find { it.name == name.trim() } }.toSet()
    return AgendaRecurrence(frequency, anchor, (this["interval"] as? Long)?.toInt() ?: 1,
        weekdays, days, (this["months"] as? String).agendaInts(1..12),
        (this["endDate"] as? String)?.agendaDate(), (this["maxOccurrences"] as? Long)?.toInt(),
        this["createNextOnCompletion"] == 1L)
}

internal fun String.agendaDate(): LocalDate? = runCatching { LocalDate.parse(this) }.getOrNull()

internal fun String?.agendaInts(range: IntRange): Set<Int> =
    this?.split(',').orEmpty().mapNotNull { it.trim().toIntOrNull()?.takeIf { n -> n in range } }.toSet()

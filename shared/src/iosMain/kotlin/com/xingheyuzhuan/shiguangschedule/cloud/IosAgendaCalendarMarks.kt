package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

internal fun IosAgendaSnapshot.markedAgendaDays(dates: List<LocalDate>): Set<LocalDate> {
    if (dates.isEmpty()) return emptySet()
    val visible = visibleTodos()
    val marked = dates.filterTo(mutableSetOf()) { day -> visible.any { it.covers(day.toString()) } }
    // A moved occurrence reserves its old date, just like an occurrence in Recently Deleted.
    val occupied = todos.mapNotNullTo(mutableSetOf()) { row ->
        row.occurrenceDate?.let { row.seriesId to it }
    }
    val templates = visible.filter { it.ruleId != null && it.seriesId != null }.groupBy { it.seriesId to it.ruleId }
    for (rows in templates.values) {
        val datedRows = rows.filter { it.dueDate?.agendaDate() != null }
        val template = datedRows.minWithOrNull(compareBy({ it.occurrenceDate ?: it.dueDate }, { it.id })) ?: continue
        val rule = template.rule ?: continue
        if (rule.frequency == AgendaFrequency.Daily && rule.createsNextOnCompletion) continue
        val start = template.dueDate?.agendaDate() ?: continue
        val span = start.daysUntil(template.endDate?.agendaDate() ?: start).coerceAtLeast(0)
        for (occurrence in rule.startsBetween(dates.first().plus(-span, DateTimeUnit.DAY), dates.last())) {
            if ((template.seriesId to occurrence.toString()) in occupied) continue
            val last = occurrence.plus(span, DateTimeUnit.DAY)
            marked.addAll(dates.filter { it in occurrence..last })
        }
    }
    return marked
}

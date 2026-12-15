package com.nevoit.cresto.data.todo

import java.time.LocalDate

/** Includes moved and trashed occurrences: neither can be materialized a second time. */
data class CalendarSlot(val seriesId: String?, val occurrenceDate: LocalDate?)

internal fun RepeatRule.unoccupiedStarts(
    start: LocalDate, end: LocalDate, occupied: Set<CalendarSlot>
) = occurrencesBetween(start, end).filterNot { CalendarSlot(seriesId, it) in occupied }

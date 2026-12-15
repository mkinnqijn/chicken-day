package com.nevoit.cresto.data.todo

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class CalendarSlotTest {
    @Test fun occupiedStartsAreReservedOnlyInTheirOwnSeries() {
        val monday = LocalDate.parse("2026-12-14")
        val rule = RepeatRule("rule", "math", RepeatFrequency.Daily, anchorDate = monday, createNextOnCompletion = false)
        val occupied = setOf(CalendarSlot("math", monday), CalendarSlot("math", monday.plusDays(1)),
            CalendarSlot("english", monday.plusDays(2)))
        assertEquals(listOf(monday.plusDays(2)), rule.unoccupiedStarts(monday, monday.plusDays(2), occupied))
    }
}

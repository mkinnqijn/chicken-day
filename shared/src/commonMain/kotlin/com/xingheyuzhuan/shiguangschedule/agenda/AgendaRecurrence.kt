package com.xingheyuzhuan.shiguangschedule.agenda

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus

internal enum class AgendaFrequency { Daily, Weekly, Monthly, Yearly }

internal data class AgendaRecurrence(
    val frequency: AgendaFrequency,
    val anchor: LocalDate,
    val interval: Int = 1,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val monthDays: Set<Int> = emptySet(),
    val months: Set<Int> = emptySet(),
    val end: LocalDate? = null,
    val count: Int? = null,
    val createsNextOnCompletion: Boolean = true
) {
    fun nextAfterCompletion(after: LocalDate, existingCount: Int): LocalDate? =
        if (createsNextOnCompletion) next(after, existingCount) else null

    fun startsBetween(from: LocalDate, through: LocalDate): Sequence<LocalDate> {
        if (count != null && count <= 0) return emptySequence()
        val first = firstOccurrence() ?: return emptySequence()
        return generateSequence(first to 1) { (previous, position) ->
            next(previous, position)?.let { it to (position + 1) }
        }.take(count?.coerceIn(0, 100_000) ?: 100_000)
            .map { it.first }
            .takeWhile { it <= through && (end == null || it <= end) }.filter { it >= from }
    }

    private fun firstOccurrence(): LocalDate? =
        if (matchesAnchor()) anchor.takeUnless { end != null && it > end }
        else next(anchor, 0)

    private fun matchesAnchor(): Boolean = when (frequency) {
        AgendaFrequency.Daily -> true
        AgendaFrequency.Weekly -> weekdays.isEmpty() || anchor.dayOfWeek in weekdays
        AgendaFrequency.Monthly -> {
            if (monthDays.isEmpty()) true
            else {
                val monthStart = LocalDate(anchor.year, anchor.monthNumber, 1)
                val last = monthStart.plus(1, DateTimeUnit.MONTH).plus(-1, DateTimeUnit.DAY).dayOfMonth
                monthDays.any { it.coerceIn(1, last) == anchor.dayOfMonth }
            }
        }
        AgendaFrequency.Yearly -> {
            val monthOk = months.isEmpty() || anchor.monthNumber in months
            if (!monthOk) false
            else if (monthDays.isEmpty()) true
            else {
                val monthStart = LocalDate(anchor.year, anchor.monthNumber, 1)
                val last = monthStart.plus(1, DateTimeUnit.MONTH).plus(-1, DateTimeUnit.DAY).dayOfMonth
                monthDays.any { it.coerceIn(1, last) == anchor.dayOfMonth }
            }
        }
    }

    private fun next(after: LocalDate, existingCount: Int): LocalDate? {
        if (count != null && existingCount >= count) return null
        val step = interval.coerceIn(1, 10_000)
        val candidate = when (frequency) {
            AgendaFrequency.Daily -> after.plus(step, DateTimeUnit.DAY)
            AgendaFrequency.Weekly -> weekly(after, step)
            AgendaFrequency.Monthly -> monthly(after, step)
            AgendaFrequency.Yearly -> yearly(after, step)
        }
        return candidate.takeUnless { end != null && it > end }
    }

    private fun startOfWeek(date: LocalDate): LocalDate =
        date.plus(-(date.dayOfWeek.isoDayNumber - 1), DateTimeUnit.DAY)

    private fun weekly(after: LocalDate, step: Int): LocalDate {
        if (weekdays.isEmpty()) return after.plus(step * 7, DateTimeUnit.DAY)
        val anchorWeekStart = startOfWeek(anchor)
        var candidate = after.plus(1, DateTimeUnit.DAY)
        repeat(step * 7 + 7) {
            val week = anchorWeekStart.daysUntil(startOfWeek(candidate)) / 7
            if (week >= 0 && week % step == 0 && candidate.dayOfWeek in weekdays) return candidate
            candidate = candidate.plus(1, DateTimeUnit.DAY)
        }
        return after.plus(step * 7, DateTimeUnit.DAY)
    }

    private fun monthly(after: LocalDate, step: Int): LocalDate {
        val anchorMonth = LocalDate(anchor.year, anchor.monthNumber, 1)
        val afterMonth = LocalDate(after.year, after.monthNumber, 1)
        val aligned = if (afterMonth < anchorMonth) {
            anchorMonth
        } else {
            val monthsSinceAnchor = (afterMonth.year - anchorMonth.year) * 12 +
                afterMonth.monthNumber - anchorMonth.monthNumber
            afterMonth.plus((step - monthsSinceAnchor.mod(step)).mod(step), DateTimeUnit.MONTH)
        }
        return firstSelectedDay(aligned, after) ?: firstSelectedDay(aligned.plus(step, DateTimeUnit.MONTH), after)
            ?: after.plus(step, DateTimeUnit.MONTH)
    }

    private fun yearly(after: LocalDate, step: Int): LocalDate {
        val selectedMonths = months.ifEmpty { setOf(anchor.monthNumber) }.sorted()
        val alignedYear = if (after.year < anchor.year) {
            anchor.year
        } else {
            after.year + (step - (after.year - anchor.year).mod(step)).mod(step)
        }
        for (year in listOf(alignedYear, alignedYear + step)) {
            for (month in selectedMonths) {
                firstSelectedDay(LocalDate(year, month, 1), after)?.let { return it }
            }
        }
        return after.plus(step, DateTimeUnit.YEAR)
    }

    private fun firstSelectedDay(month: LocalDate, after: LocalDate): LocalDate? {
        val last = month.plus(1, DateTimeUnit.MONTH).plus(-1, DateTimeUnit.DAY).dayOfMonth
        return monthDays.ifEmpty { setOf(anchor.dayOfMonth) }.sorted().firstNotNullOfOrNull { day ->
            val date = LocalDate(month.year, month.monthNumber, day.coerceIn(1, last))
            date.takeIf { it > after }
        }
    }
}

package com.xingheyuzhuan.shiguangschedule.service

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeParseException

internal fun courseAlarmTime(date: String, time: String): LocalDateTime? = try {
    LocalDate.parse(date).atTime(LocalTime.parse(time))
} catch (_: DateTimeParseException) {
    null
}

// Widget occurrences carry a date suffix, while the editor uses the original course ID.
internal fun courseIdFromAlarmRow(row: String): String {
    val separator = row.length - 11
    if (separator <= 0 || row[separator] != '-') return row
    return try {
        LocalDate.parse(row.takeLast(10))
        row.take(separator)
    } catch (_: DateTimeParseException) {
        row
    }
}

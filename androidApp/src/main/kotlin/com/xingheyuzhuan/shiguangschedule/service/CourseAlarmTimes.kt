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

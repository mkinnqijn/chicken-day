package com.xingheyuzhuan.shiguangschedule.service

import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal data class IosCourseReminder(
    val course: Course,
    val start: LocalDateTime,
    val fireAt: Instant
)

internal fun courseReminder(
    course: Course,
    start: LocalDateTime,
    minutesBefore: Int,
    now: Instant,
    timeZone: TimeZone
): IosCourseReminder? {
    val fireAt = start.toInstant(timeZone) - minutesBefore.coerceAtLeast(0).minutes
    return IosCourseReminder(course, start, fireAt).takeIf { fireAt > now }
}

internal fun takePendingCourseReminders(
    reminders: List<IosCourseReminder>,
    otherPendingCount: Int
): List<IosCourseReminder> {
    val available = (64 - otherPendingCount.coerceAtLeast(0)).coerceAtLeast(0)
    return reminders.sortedWith(
        compareBy<IosCourseReminder> { it.fireAt }.thenBy { it.course.id }
    ).take(available)
}

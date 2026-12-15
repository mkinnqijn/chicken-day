package com.xingheyuzhuan.shiguangschedule.service

import java.time.LocalDateTime

internal fun needsCourseCoverage(reminders: Boolean, widgets: Boolean) = reminders || widgets

internal fun canUseCourseMode(reminders: Boolean, autoMode: Boolean, policy: Boolean, exact: Boolean) =
    reminders && autoMode && policy && exact

internal data class CourseModePlan(
    val active: Boolean,
    val start: LocalDateTime?,
    val end: LocalDateTime?
)

internal fun courseModePlan(
    now: LocalDateTime,
    intervals: List<Pair<LocalDateTime, LocalDateTime>>
): CourseModePlan {
    val upcoming = intervals.filter { (start, end) -> end > start && end > now }
    return CourseModePlan(
        active = upcoming.any { (start, _) -> start <= now },
        start = upcoming.map { it.first }.filter { it > now }.minOrNull(),
        end = upcoming.minOfOrNull { it.second }
    )
}

/** Arm recovery before changing system state. On permission loss release only app-owned mode. */
internal fun applyCourseMode(
    plan: CourseModePlan?,
    schedule: (LocalDateTime, Boolean) -> Unit,
    cancel: () -> Unit,
    toggle: (Boolean) -> Unit
) {
    val end = plan?.end
    if (end == null) {
        toggle(false)
        cancel()
        return
    }
    try {
        schedule(end, false)
        plan.start?.let { schedule(it, true) }
        toggle(plan.active)
    } catch (error: RuntimeException) {
        toggle(false)
        cancel()
        throw error
    }
}

package com.xingheyuzhuan.shiguangschedule.ui.schedule

/** Course end times are same-day local times (00:00 through 23:59). */
internal fun courseTimesForHourSlot(slot: Int): Pair<String, String> {
    val hour = slot.coerceIn(0, 23)
    val start = hour.toString().padStart(2, '0') + ":00"
    val end = if (hour == 23) "23:59" else (hour + 1).toString().padStart(2, '0') + ":00"
    return start to end
}

package com.xingheyuzhuan.shiguangschedule.ui.schedule.components

/** A short course at either outer edge can leave no legal bounds for the requested handle. */
internal fun Float.clampDragCoordinate(min: Float, max: Float): Float? =
    if (min <= max) coerceIn(min, max) else null

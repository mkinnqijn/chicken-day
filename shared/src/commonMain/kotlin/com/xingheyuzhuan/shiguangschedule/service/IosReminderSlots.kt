package com.xingheyuzhuan.shiguangschedule.service

internal fun iosReminderSlots(otherPending: Int): Int = (64 - otherPending.coerceAtLeast(0)).coerceIn(0, 32)

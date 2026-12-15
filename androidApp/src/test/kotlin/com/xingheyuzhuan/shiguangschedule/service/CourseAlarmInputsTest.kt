package com.xingheyuzhuan.shiguangschedule.service

import android.content.Intent
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class CourseAlarmInputsTest {
    @Test fun clockEventsAndRestoreRebuildSchedules() {
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            android.app.NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED, CourseClockReceiver.RESTORED)) {
            assertTrue(action, CourseClockReceiver.shouldRefresh(action))
        }
        assertFalse(CourseClockReceiver.shouldRefresh(null))
    }

    @Test fun missingSlotDoesNotDiscardAdjacentCourses() {
        val date = "2026-12-06"
        val valid = listOf("08:00", "", "invalid", "13:30").mapNotNull { courseAlarmTime(date, it) }
        assertEquals(listOf(LocalDateTime.parse("2026-12-06T08:00"),
            LocalDateTime.parse("2026-12-06T13:30")), valid)
        assertNull(courseAlarmTime("invalid", "09:00"))
    }
}

package com.xingheyuzhuan.shiguangschedule.ui.schedule

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalTime

class NewCourseTimeRangeTest {
    @Test fun allGridSlotsOpenWithValidSameDayTime() {
        for (slot in 0..23) {
            val (start, end) = courseTimesForHourSlot(slot)
            assertTrue(LocalTime.parse(start) < LocalTime.parse(end), "$start to $end")
        }
        assertEquals("00:00" to "01:00", courseTimesForHourSlot(0))
        assertEquals("22:00" to "23:00", courseTimesForHourSlot(22))
        assertEquals("23:00" to "23:59", courseTimesForHourSlot(23))
    }
}

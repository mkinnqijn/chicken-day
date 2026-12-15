package com.xingheyuzhuan.shiguangschedule.service

import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class CourseModePlanTest {
    private val now = LocalDateTime.parse("2026-12-15T09:00")
    private val plan = courseModePlan(now, listOf(
        now.minusMinutes(30) to now.plusMinutes(15),
        now.plusMinutes(20) to now.plusMinutes(65)
    ))

    @Test fun remindersOpenTheCourseNotTheWidgetOccurrence() {
        val id = "4ff58362-d50b-407e-9542-f2b20e4f04d4"
        assertEquals(id, courseIdFromAlarmRow("$id-2026-12-15"))
        assertEquals(id, courseIdFromAlarmRow(id))
        assertEquals("foo-2026-13-30", courseIdFromAlarmRow("foo-2026-13-30"))
    }

    @Test fun allPermissionsAndBothSwitchesAreRequired() {
        assertTrue(canUseCourseMode(true, true, true, true))
        for (bit in 0..3) assertFalse(canUseCourseMode(bit != 0, bit != 1, bit != 2, bit != 3))
        assertTrue(needsCourseCoverage(true, false))
        assertTrue(needsCourseCoverage(false, true))
        assertFalse(needsCourseCoverage(false, false))
    }

    @Test fun armEndBeforeEnteringAndRestoreOnPermissionRace() {
        val updates = mutableListOf<String>()
        applyCourseMode(plan, { at, start -> updates += "$at:$start" }, { updates += "cancel" }) {
            updates += "active=$it"
        }
        assertEquals(listOf("2026-12-15T09:15:false", "2026-12-15T09:20:true", "active=true"), updates)
        updates.clear()
        assertThrows(SecurityException::class.java) {
            applyCourseMode(plan, { _, _ -> throw SecurityException() }, { updates += "cancel" }) {
                updates += "active=$it"
            }
        }
        assertEquals(listOf("active=false", "cancel"), updates)
    }

    @Test fun noScheduleReleasesOwnedModeAndDoesNotArmInvalidIntervals() {
        val blank = courseModePlan(now, listOf(now to now, now.minusHours(1) to now))
        for (off in listOf(null, blank)) {
            val calls = mutableListOf<String>()
            applyCourseMode(off, { _, _ -> fail() }, { calls += "cancel" }) { calls += "active=$it" }
            assertEquals(listOf("active=false", "cancel"), calls)
        }
    }
}

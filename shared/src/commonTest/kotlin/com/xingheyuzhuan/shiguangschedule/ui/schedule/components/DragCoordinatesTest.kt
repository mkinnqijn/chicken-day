package com.xingheyuzhuan.shiguangschedule.ui.schedule.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DragCoordinatesTest {
    @Test
    fun aShortCourseAtEitherEdgeKeepsItsOriginalHandle() {
        assertNull(0.1f.clampDragCoordinate(0f, 20f / 45f - 1f))
        assertNull(24f.clampDragCoordinate(23.9f + 0.25f, 24f))
    }

    @Test
    fun validBoundsStillClampTheDrag() {
        assertEquals(0f, (-1f).clampDragCoordinate(0f, 2f))
        assertEquals(1f, 1f.clampDragCoordinate(0f, 2f))
        assertEquals(2f, 3f.clampDragCoordinate(0f, 2f))
    }
}

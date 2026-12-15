package com.xingheyuzhuan.shiguangschedule.ui.settings.course

import kotlin.test.Test
import kotlin.test.assertEquals

class CourseDeletionPlanTest {
    @Test fun singleScopeNeverDeletesSiblingOrMovedCourse() {
        val plan = CourseDeletionPlan("Calculus", "opened", setOf("opened", "moved", "other teacher"))
        assertEquals(listOf("opened"), plan.idsFor(CourseDeletionScope.OpenedScheme))
        assertEquals(setOf("opened", "moved", "other teacher"), plan.idsFor(CourseDeletionScope.SameNameSchemes).toSet())
    }

    @Test fun staleIdDoesNotFallBackToADifferentCourse() {
        val plan = CourseDeletionPlan("Calculus", "stale", setOf("sibling"))
        assertEquals(emptyList(), plan.idsFor(CourseDeletionScope.OpenedScheme))
    }
}

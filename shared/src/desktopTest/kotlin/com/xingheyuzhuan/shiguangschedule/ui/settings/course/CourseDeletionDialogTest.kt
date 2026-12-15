package com.xingheyuzhuan.shiguangschedule.ui.settings.course

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class CourseDeletionDialogTest {
    private val plan = CourseDeletionPlan("Calculus", "original", setOf("original", "rescheduled"))

    @Test fun cancellingDoesNotDeleteAndSingleScopeIsDefault() = runComposeUiTest {
        var cancelled = false
        var deleted: List<String>? = null
        setContent { MaterialTheme { CourseDeletionDialog(plan, { cancelled = true }) { deleted = plan.idsFor(it) } } }

        onNodeWithTag("course-delete-scope-OpenedScheme").assertIsSelected()
        onNodeWithTag("course-delete-cancel").performClick()
        runOnIdle { assertTrue(cancelled); assertNull(deleted) }
    }

    @Test fun deletingGroupRequiresExplicitSelection() = runComposeUiTest {
        var deleted: List<String>? = null
        setContent { MaterialTheme { CourseDeletionDialog(plan, {}) { deleted = plan.idsFor(it) } } }

        onNodeWithTag("course-delete-scope-SameNameSchemes").performClick().assertIsSelected()
        onNodeWithTag("course-delete-confirm").performClick()
        runOnIdle { assertEquals(setOf("original", "rescheduled"), deleted?.toSet()) }
    }
}

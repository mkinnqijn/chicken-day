package com.xingheyuzhuan.shiguangschedule.windows

import kotlin.test.*

class DesktopCourseExitTest {
    @Test fun deferredCommandsCannotLeakThroughCancelOrRunTwice() {
        val guard = DesktopCourseExit()
        var dirty = true
        guard.dirty = { dirty }
        val actions = mutableListOf<String>()
        guard.leave { actions += "create" }
        assertTrue(guard.awaitingConfirmation)
        guard.leave { actions += "search" }
        assertTrue(actions.isEmpty())
        guard.stay()
        guard.discard()
        assertTrue(actions.isEmpty())
        guard.leave { actions += "escape" }
        guard.leave { actions += "tab" }
        guard.discard()
        guard.discard()
        assertEquals(listOf("escape"), actions)
        dirty = false
        guard.leave { actions += "open" }
        assertEquals(listOf("escape", "open"), actions)
        assertFalse(guard.awaitingConfirmation)
    }
}

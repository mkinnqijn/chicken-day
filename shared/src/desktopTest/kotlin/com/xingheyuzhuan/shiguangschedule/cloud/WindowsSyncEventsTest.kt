package com.xingheyuzhuan.shiguangschedule.cloud

import com.sun.jna.Platform
import com.xingheyuzhuan.shiguangschedule.windows.WindowsSyncEvents
import kotlin.test.Test
import kotlin.test.assertTrue

class WindowsSyncEventsTest {
    @Test
    fun registersPowerAndNetworkCallbacksOnWindows() {
        if (!Platform.isWindows()) return
        WindowsSyncEvents(onAwake = {}, onNetworkChange = {}).use { events ->
            assertTrue(events.registered)
        }
    }
}

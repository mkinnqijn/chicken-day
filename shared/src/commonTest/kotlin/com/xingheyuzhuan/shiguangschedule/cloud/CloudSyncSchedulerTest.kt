package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncSchedulerTest {
    @Test
    fun newRequestsDuringSyncAreCoalescedIntoTheNextPass() = runTest {
        var passes = 0
        val release = CompletableDeferred<Unit>()
        val scheduler = CloudSyncScheduler(backgroundScope) {
            passes++
            if (passes == 1) release.await()
            true
        }
        scheduler.request()
        runCurrent()
        repeat(30) { scheduler.request() }
        val manual = async { scheduler.awaitSync() }
        runCurrent()
        assertEquals(1, passes)
        assertFalse(manual.isCompleted)

        release.complete(Unit)
        runCurrent()
        assertTrue(manual.await())
        assertEquals(2, passes)
    }

    @Test
    fun pausingSyncRequeuesAnInterruptedPassForResume() = runTest {
        val active = MutableStateFlow(true)
        var passes = 0
        val scheduler = CloudSyncScheduler(backgroundScope, active) {
            if (++passes == 1) awaitCancellation()
            true
        }
        val beforeSleep = async { scheduler.awaitSync() }
        runCurrent()
        active.value = false
        runCurrent()
        assertFalse(beforeSleep.await())
        scheduler.request()
        runCurrent()
        assertEquals(1, passes)

        active.value = true
        runCurrent()
        assertEquals(2, passes)
    }

    @Test
    fun aFailedPassDoesNotDiscardLaterRequests() = runTest {
        var passes = 0
        val scheduler = CloudSyncScheduler(backgroundScope) { ++passes > 1 }
        assertFalse(scheduler.awaitSync())
        assertTrue(scheduler.awaitSync())
        assertEquals(2, passes)
    }
}

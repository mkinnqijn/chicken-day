package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosCourseWidgetRefreshTest {
    @Test
    fun cloudSuccessDoesNotPublishTwiceAndLocalRefreshCannotMaskFailure() = runTest {
        for (result in IosCourseSyncResult.entries) {
            val gate = Mutex()
            val events = mutableListOf<String>()
            val actual = refreshIosCourseWidget(gate, {
                assertTrue(gate.isLocked)
                events += "cloud"
                result
            }) {
                assertTrue(gate.isLocked)
                events += "local"
            }
            assertEquals(result, actual)
            assertEquals(if (result == IosCourseSyncResult.Synced) listOf("cloud") else listOf("cloud", "local"), events)
            assertFalse(gate.isLocked)
        }
        assertEquals(listOf("synced", "localOnly", "failed"), IosCourseSyncResult.entries.map { it.wireValue })
    }

    @Test
    fun slowNetworkStillRefreshesLocalButNeverCountsAsCloudSuccess() = runTest {
        val gate = Mutex()
        var local = 0
        val result = refreshIosCourseWidget(gate, { delay(12_000L); IosCourseSyncResult.Synced }) { local++ }
        assertEquals(IosCourseSyncResult.Failed, result)
        assertEquals(1, local)
        assertFalse(gate.isLocked)
    }

    @Test
    fun anotherOwnerIsNotCancelledAndNoLocalReadRacesItsWrite() = runTest {
        val gate = Mutex(locked = true)
        var calls = 0
        val result = refreshIosCourseWidget(gate, { calls++; IosCourseSyncResult.Synced }) { calls++ }
        assertEquals(IosCourseSyncResult.Failed, result)
        assertEquals(0, calls)
        assertTrue(gate.isLocked)
        gate.unlock()
    }

    @Test
    fun exportFailureAndCancellationNeverReportSuccessOrLeakLock() = runTest {
        val gate = Mutex()
        assertEquals(IosCourseSyncResult.Failed, refreshIosCourseWidget(gate, { IosCourseSyncResult.LocalOnly }) {
            error("cannot write snapshot")
        })
        assertEquals(IosCourseSyncResult.Failed, refreshIosCourseWidget(gate, { IosCourseSyncResult.LocalOnly }) {
            delay(16_000L)
        })
        assertFailsWith<CancellationException> {
            refreshIosCourseWidget(gate, { throw CancellationException("interrupted") }) { error("unexpected") }
        }
        assertFalse(gate.isLocked)
    }
}

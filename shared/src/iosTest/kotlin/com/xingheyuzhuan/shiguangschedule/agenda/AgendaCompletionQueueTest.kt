package com.xingheyuzhuan.shiguangschedule.agenda

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgendaCompletionQueueTest {
    @Test
    fun rapidSecondTapReplacesOnlyThePendingEditForThatRow() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        val writes = mutableListOf<Pair<Long, Boolean>>()
        val queue = AgendaCompletionQueue(this, { hold.await() }) { id, value -> writes += id to value }
        queue.update(1, true, true) { error("write failed") }
        queue.update(2, true, true) { error("write failed") }
        queue.update(1, false, true) { error("write failed") }
        yield()
        assertEquals(mapOf(1L to false, 2L to true), queue.previewCheckmarks.toMap())
        assertTrue(writes.isEmpty())
        hold.complete(Unit)
        yield()
        assertEquals(setOf(1L to false, 2L to true), writes.toSet())
        assertEquals(2, writes.size)
        assertTrue(queue.previewCheckmarks.isEmpty())
    }

    @Test
    fun secondTapWaitsForInFlightWriteAndReleasesFailedPreview() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val writes = mutableListOf<Boolean>()
        var failed = false
        val queue = AgendaCompletionQueue(this) { _, checked ->
            writes += checked
            if (checked) first.await() else error("write failed")
        }
        queue.update(7, true, false) { error("first write failed") }
        yield()
        queue.update(7, false, false) { failed = true }
        yield()
        assertFalse(queue.previewCheckmarks.getValue(7L))
        assertEquals(listOf(true), writes)
        first.complete(Unit)
        while (!failed) yield()
        assertEquals(listOf(true, false), writes)
        assertTrue(queue.previewCheckmarks.isEmpty())
    }
}

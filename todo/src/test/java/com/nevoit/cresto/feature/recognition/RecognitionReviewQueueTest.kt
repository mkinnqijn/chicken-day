package com.nevoit.cresto.feature.recognition

import com.nevoit.cresto.data.utils.EventItem
import java.io.IOException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognitionReviewQueueTest {
    private class Storage : SharedReviewStorage {
        var saved: List<PendingAiTodos> = emptyList()
        var failWrites = false
        override suspend fun read() = saved
        override suspend fun write(batches: List<PendingAiTodos>) {
            if (failWrites) throw IOException("Store unavailable")
            saved = batches
        }
    }

    private fun candidate(title: String) = listOf(EventItem(title, "2030-01-09"))
    private fun RecognitionReviewQueue.titles() = pending.value.map { it.items.single().title }

    @Test fun returnsToOrderedReviewsWithoutPermissionOrAnOpenAgenda() = runBlocking {
        val storage = Storage()
        val background = RecognitionReviewQueue()
        background.addShare(storage, candidate("Shared text"))
        background.addShare(storage, candidate("Shared image"))
        val reopened = RecognitionReviewQueue()
        reopened.restore(storage)
        assertEquals(listOf("Shared text", "Shared image"), reopened.titles())
        var inserted = 0
        reopened.confirm(storage, reopened.pending.value.first().id) { inserted++ }
        assertEquals(1, inserted)
        reopened.remove(storage, reopened.pending.value.single().id)
        assertTrue(storage.saved.isEmpty())
    }

    @Test fun duplicateContentRemainsTwoDistinctReviewsAndCancelDoesNotImport() = runBlocking {
        val storage = Storage()
        val queue = RecognitionReviewQueue()
        repeat(2) { queue.addShare(storage, candidate("Same text")) }
        assertEquals(2, queue.pending.value.map { it.id }.distinct().size)
        queue.remove(storage, queue.pending.value.first().id)
        assertEquals(listOf("Same text"), queue.titles())
        queue.addInApp(candidate("Picked from the app"))
        val newQueue = RecognitionReviewQueue()
        newQueue.restore(storage)
        assertEquals(listOf("Same text"), newQueue.titles())
    }

    @Test fun failedDbSaveKeepsTheDraftAndDuplicateTapsCommitOnce() = runBlocking {
        val storage = Storage()
        val queue = RecognitionReviewQueue()
        queue.addShare(storage, candidate("Keep this"))
        val id = queue.pending.value.single().id
        assertTrue(runCatching { queue.confirm(storage, id) { throw IOException("DB unavailable") } }.isFailure)
        assertEquals(listOf("Keep this"), queue.titles())
        assertEquals(id, storage.saved.single().id)
        var saved = 0
        coroutineScope { repeat(2) { launch { queue.confirm(storage, id) { saved++ } } } }
        assertEquals(1, saved)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test fun retryAfterStorageCleanupFailureDoesNotInsertAgain() = runBlocking {
        val storage = Storage()
        val queue = RecognitionReviewQueue()
        queue.addShare(storage, candidate("One insert"))
        val id = queue.pending.value.single().id
        var saved = 0
        storage.failWrites = true
        assertTrue(runCatching { queue.confirm(storage, id) { saved++ } }.isFailure)
        assertEquals(id, storage.saved.single().id)
        storage.failWrites = false
        queue.confirm(storage, id) { saved++ }
        assertEquals(1, saved)
        assertTrue(storage.saved.isEmpty())
    }
}

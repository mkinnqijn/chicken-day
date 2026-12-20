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
        val background = RecognitionReviewQueue { emptySet() }
        background.addShare(storage, candidate("Shared text"))
        background.addShare(storage, candidate("Shared image"))
        val reopened = RecognitionReviewQueue { emptySet() }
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
        val queue = RecognitionReviewQueue { emptySet() }
        repeat(2) { queue.addShare(storage, candidate("Same text")) }
        assertEquals(2, queue.pending.value.map { it.id }.distinct().size)
        queue.remove(storage, queue.pending.value.first().id)
        assertEquals(listOf("Same text"), queue.titles())
        queue.addInApp(candidate("Picked from the app"))
        val newQueue = RecognitionReviewQueue { emptySet() }
        newQueue.restore(storage)
        assertEquals(listOf("Same text"), newQueue.titles())
    }

    @Test fun failedDbSaveKeepsTheDraftAndDuplicateTapsCommitOnce() = runBlocking {
        val storage = Storage()
        val queue = RecognitionReviewQueue { emptySet() }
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
        val queue = RecognitionReviewQueue { emptySet() }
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

    @Test fun restartAfterCommitFiltersOnlyTheConfirmedShareEvenWhenCleanupStillFails() = runBlocking {
        val storage = Storage()
        val receipts = mutableSetOf<String>()
        fun reopen() = RecognitionReviewQueue { ids -> receipts.intersect(ids) }
        val first = reopen()
        repeat(2) { first.addShare(storage, candidate("Same text")) }
        val (confirmed, unconfirmed) = storage.saved
        storage.failWrites = true
        assertTrue(runCatching {
            first.confirm(storage, confirmed.id) { id -> receipts.add(requireNotNull(id)) }
        }.isFailure)
        assertEquals(setOf(confirmed.id), receipts)
        val retry = reopen()
        retry.restore(storage)
        assertEquals(listOf(unconfirmed), retry.pending.value)
        retry.confirm(storage, confirmed.id) { error("Must not re-offer a committed share") }
        storage.failWrites = false
        val next = reopen()
        next.restore(storage)
        assertEquals(listOf(unconfirmed), storage.saved)
        next.confirm(storage, unconfirmed.id) { id -> receipts.add(requireNotNull(id)) }
        assertEquals(setOf(confirmed.id, unconfirmed.id), receipts)
        assertTrue(storage.saved.isEmpty())
    }

    @Test fun inAppConfirmationDoesNotClaimAPersistedShare() = runBlocking {
        val queue = RecognitionReviewQueue { error("No shared file involved") }
        queue.addInApp(candidate("Local"))
        queue.confirm(Storage(), queue.pending.value.single().id) { id -> assertEquals(null, id) }
        assertTrue(queue.pending.value.isEmpty())
    }
}

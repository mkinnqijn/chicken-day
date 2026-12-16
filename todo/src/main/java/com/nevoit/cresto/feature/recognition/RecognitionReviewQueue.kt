package com.nevoit.cresto.feature.recognition

import com.nevoit.cresto.data.utils.EventItem
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.IOException
import java.util.UUID

@Serializable
enum class AiExtractSource {
    Share,
    InApp
}

@Serializable
data class PendingAiTodos(
    val items: List<EventItem>,
    val source: AiExtractSource,
    val id: String = UUID.randomUUID().toString()
)

internal interface SharedReviewStorage {
    /** Null means no file exists, rather than a successfully read, empty queue. */
    suspend fun read(): List<PendingAiTodos>?
    suspend fun write(batches: List<PendingAiTodos>)
}

internal class RecognitionReviewQueue(
    private val committedShares: suspend (Set<String>) -> Set<String>
) {
    private val _pending = MutableStateFlow<List<PendingAiTodos>>(emptyList())
    val pending = _pending.asStateFlow()
    private val storageLock = Mutex()
    private var restored = false
    // If clearing the durable draft fails after DB commit, a retry must only
    // acknowledge it, never insert the same batch again in this process.
    private val committedAwaitingCleanup = mutableSetOf<String>()

    fun addInApp(items: List<EventItem>) {
        _pending.update { it + PendingAiTodos(items, AiExtractSource.InApp) }
    }

    suspend fun restore(storage: SharedReviewStorage) = storageLock.withLock {
        restoreLocked(storage)
    }

    suspend fun addShare(storage: SharedReviewStorage, items: List<EventItem>) = storageLock.withLock {
        restoreLocked(storage)
        val batch = PendingAiTodos(items, AiExtractSource.Share)
        withContext(NonCancellable) {
            storage.write(sharedBatches() + batch)
            _pending.update { it + batch }
        }
    }

    suspend fun confirm(
        storage: SharedReviewStorage,
        id: String,
        saveReviewedTodos: suspend (sharedReviewId: String?) -> Unit
    ) = storageLock.withLock {
        val batch = _pending.value.firstOrNull { it.id == id } ?: return@withLock
        // An already initiated confirmation survives activity/configuration changes.
        withContext(NonCancellable) {
            if (id !in committedAwaitingCleanup) {
                saveReviewedTodos(id.takeIf { batch.source == AiExtractSource.Share })
                committedAwaitingCleanup.add(id)
            }
            removeLocked(storage, batch)
        }
    }

    suspend fun remove(storage: SharedReviewStorage, id: String) = storageLock.withLock {
        val item = _pending.value.firstOrNull { it.id == id } ?: return@withLock
        withContext(NonCancellable) { removeLocked(storage, item) }
    }

    private suspend fun removeLocked(storage: SharedReviewStorage, batch: PendingAiTodos) {
        if (batch.source == AiExtractSource.Share) {
            storage.write(sharedBatches().filterNot { it.id == batch.id })
        }
        _pending.update { batches -> batches.filterNot { it.id == batch.id } }
        committedAwaitingCleanup.remove(batch.id)
    }

    private suspend fun restoreLocked(storage: SharedReviewStorage) {
        if (restored) return
        storage.read()?.let { saved ->
            val committed = committedShares(saved.mapTo(mutableSetOf()) { it.id })
            val remaining = saved.filterNot { it.id in committed }
            if (remaining.size != saved.size) {
                try {
                    storage.write(remaining)
                } catch (_: IOException) {
                    // The DB receipt still protects this draft. Don't block other reviews.
                }
            }
            _pending.update { remaining + it }
        }
        restored = true
    }

    private fun sharedBatches(): List<PendingAiTodos> =
        _pending.value.filter { it.source == AiExtractSource.Share }
}

package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okio.ByteString.Companion.toByteString
import kotlin.uuid.Uuid

internal val syncJson = Json { ignoreUnknownKeys = true; explicitNulls = true }

@Serializable
data class RecordKey(val kind: String, val id: String) {
    val encoded get() = "$kind/$id"

    companion object {
        fun decode(value: String) = RecordKey(value.substringBefore('/'), value.substringAfter('/'))
    }
}

/** Namespace and name encoding are fixed for protocol v1, including on desktop. */
fun syncUuid(kind: String, vararg parts: String): String {
    if (parts.size == 1) Uuid.parseOrNull(parts[0])?.let { return it.toString() }
    val namespace = Uuid.parse("543a8cb6-324d-4a6c-9f29-0b2e9b351a54").toByteArray()
    val name = syncJson.encodeToString(listOf(kind, *parts)).encodeToByteArray()
    val bytes = (namespace + name).toByteString().sha1().toByteArray().copyOf(16)
    bytes[6] = ((bytes[6].toInt() and 15) or 0x50).toByte()
    bytes[8] = ((bytes[8].toInt() and 63) or 0x80).toByte()
    return Uuid.fromByteArray(bytes).toString()
}

@Serializable
data class CloudChange(
    val cursor: Long,
    val kind: String,
    val id: String,
    val version: Long,
    val body: JsonObject?,
    val conflict: JsonObject? = null
) {
    val key get() = RecordKey(kind, id).encoded
}

@Serializable
data class CloudMutation(
    val kind: String,
    val id: String,
    @SerialName("base_version") val baseVersion: Long,
    val body: JsonObject?,
    val conflict: JsonObject? = null
)

@Serializable
data class CloudBatch(val id: String, val changes: List<CloudMutation>)

interface CloudTransport {
    suspend fun pull(after: Long, limit: Int): List<CloudChange>
    suspend fun push(deviceId: String, batch: CloudBatch): Boolean
}

data class LocalSyncSnapshot(
    val records: Map<String, JsonObject>,
    // A local resource could not be read. It is not an instruction to delete the cloud copy.
    val unavailable: Set<String> = emptySet()
)

/** Each local database applies its changed rows in a transaction and notifies its observers. */
interface LocalSyncStore {
    suspend fun backupBeforeFirstMerge()
    suspend fun snapshot(): Map<String, JsonObject>
    suspend fun snapshotForSync(): LocalSyncSnapshot = LocalSyncSnapshot(snapshot())
    suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>)
    suspend fun prepareUpload(changes: List<CloudMutation>) = Unit
    suspend fun refreshAfterMerge() = Unit
}

interface SyncCheckpoint {
    suspend fun read(): SyncState
    suspend fun write(state: SyncState)
}

@Serializable
data class SyncState(
    val deviceId: String = Uuid.random().toString(),
    val backupComplete: Boolean = false,
    val cursor: Long = 0,
    val known: Map<String, CloudChange> = emptyMap(),
    val anchor: Map<String, JsonObject> = emptyMap(),
    val pending: SyncPlan? = null,
    val conflictCount: Int = 0,
    val refreshPending: Boolean = false
)

@Serializable
data class SyncPlan(
    val cursor: Long,
    val known: Map<String, CloudChange>,
    val expected: Map<String, JsonObject>,
    val target: Map<String, JsonObject>,
    val batches: List<CloudBatch>,
    val completedBatches: Int = 0,
    val addedConflicts: Int = 0,
    val deferred: Set<String> = emptySet()
)

internal data class MergeResult(val body: JsonObject?, val conflict: JsonObject? = null)

/** Three-way merge. A tombstone wins concurrent edits. The conflicting bodies remain in history. */
internal fun mergeRecord(
    base: JsonObject?, local: JsonObject?, remote: JsonObject?, remoteDeleted: Boolean = false
): MergeResult {
    if (local == base || local == remote) return MergeResult(remote)
    if (remote == base && !(base == null && remoteDeleted && local != null)) return MergeResult(local)
    fun conflict() = JsonObject(mapOf("base" to (base ?: JsonNull), "local" to (local ?: JsonNull),
        "remote" to (remote ?: JsonNull)))
    if (local == null || remote == null) return MergeResult(null, conflict())

    var collision = false
    val body = JsonObject((local.keys + remote.keys + base?.keys.orEmpty()).mapNotNull { field ->
        val before = base?.get(field)
        val mine = local[field]
        val theirs = remote[field]
        val resolved = when {
            mine == theirs || mine == before -> theirs
            theirs == before -> mine
            else -> {
                collision = true
                theirs
            }
        }
        resolved?.let { field to it }
    }.toMap())
    return MergeResult(body, if (collision) conflict() else null)
}

class SyncEngine(private val checkpoint: SyncCheckpoint, private val local: LocalSyncStore) {
    private val mutex = Mutex()

    suspend fun sync(cloud: CloudTransport): Int = mutex.withLock {
        var state = checkpoint.read()
        if (!state.backupComplete) {
            local.backupBeforeFirstMerge()
            state = state.copy(backupComplete = true)
            checkpoint.write(state)
        }
        if (state.refreshPending) {
            local.refreshAfterMerge()
            state = state.copy(refreshPending = false)
            checkpoint.write(state)
        }
        repeat(8) {
            val plan = state.pending ?: plan(state, cloud).also {
                state = state.copy(pending = it)
                checkpoint.write(state)
            }
            val completed = upload(state, plan, cloud)
            if (completed == null) {
                state = state.copy(pending = null)
                checkpoint.write(state)
                return@repeat
            }
            val delta = (plan.target.keys + plan.expected.keys).filter { key ->
                key !in plan.deferred && plan.target[key] != plan.expected[key]
            }.associateWith { plan.target[it] }
            if (delta.isNotEmpty()) {
                try {
                    local.apply(plan.expected, delta)
                } catch (error: Throwable) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    // Uploads already committed remotely; clear the stale plan so the next pass can replan.
                    state = state.copy(pending = null)
                    checkpoint.write(state)
                    throw error
                }
            }
            val removed = delta.filterValues { it == null }.keys
            val divergedKeys = mutableSetOf<String>()
            val pendingConflicts = mutableMapOf<String, JsonObject>()
            if (delta.isNotEmpty()) {
                val current = local.snapshot()
                for (key in delta.keys) {
                    if (current[key] != plan.target[key]) {
                        divergedKeys.add(key)
                        plan.expected[key]?.let { pendingConflicts[key] = it }
                    }
                }
            }
            val anchor = plan.target.filterKeys { it !in divergedKeys } +
                state.anchor.filterKeys { it in plan.deferred } + pendingConflicts
            state = completed.copy(cursor = plan.cursor, known = plan.known, anchor = anchor,
                pending = null, conflictCount = state.conflictCount + plan.addedConflicts,
                refreshPending = delta.isNotEmpty())
            checkpoint.write(state)
            if (delta.isNotEmpty()) {
                local.refreshAfterMerge()
                state = state.copy(refreshPending = false)
                checkpoint.write(state)
            }
            if (plan.batches.isEmpty()) {
                if (divergedKeys.isEmpty()) return@withLock state.conflictCount
                // A deferred reparent may need the old parent until a later batch supplies
                // the new one. Keep the old anchor and wait rather than retrying eight times.
                if (plan.deferred.isNotEmpty() &&
                    referencedDeletes(plan.expected, plan.target, removed).containsAll(divergedKeys)
                ) return@withLock state.conflictCount
            }
        }
        error("Cloud data changed during sync. Retry shortly.")
    }

    private suspend fun upload(state: SyncState, plan: SyncPlan, cloud: CloudTransport): SyncState? {
        var progress = state
        for (index in plan.completedBatches until plan.batches.size) {
            val batch = plan.batches[index]
            local.prepareUpload(batch.changes)
            if (!cloud.push(state.deviceId, batch)) return null
            progress = progress.copy(pending = plan.copy(completedBatches = index + 1))
            checkpoint.write(progress)
        }
        return progress
    }

    private suspend fun plan(state: SyncState, cloud: CloudTransport): SyncPlan {
        val known = state.known.toMutableMap()
        var cursor = state.cursor
        var conflicts = 0
        do {
            val page = cloud.pull(cursor, 250)
            for (change in page) {
                check(change.cursor == cursor + 1) { "Missing cloud change after $cursor" }
                known[change.key] = change
                cursor = change.cursor
                if (change.conflict != null) conflicts++
            }
        } while (page.size == 250)
        val (snapshot, unavailable) = local.snapshotForSync()
        val target = mutableMapOf<String, JsonObject>()
        val conflictsByKey = mutableMapOf<String, JsonObject>()
        val keys = (state.anchor.keys + snapshot.keys + known.keys).sorted()
        for (key in keys) {
            if (key in unavailable) continue
            val remote = known[key]
            val wasSeen = state.known[key]?.version == remote?.version
            val merge = mergeRecord(state.anchor[key], snapshot[key], remote?.body,
                remoteDeleted = remote != null && remote.body == null && !wasSeen)
            merge.body?.let { target[key] = it }
            merge.conflict?.let { conflictsByKey[key] = it }
        }
        reconcileOfflineOccurrences(state.anchor, snapshot, known, target, conflictsByKey.keys)
        val deleted = known.filterValues { it.body == null }.keys + (state.anchor.keys - snapshot.keys)
        val deferred = normalizeRelations(target, conflictsByKey, deleted - unavailable, state.anchor) + unavailable
        val changes = (keys - deferred).mapNotNull { key ->
            val remote = known[key]
            val body = target[key]
            val conflict = conflictsByKey[key]?.takeUnless { it == remote?.conflict && body == remote.body }
            if (body != remote?.body || conflict != null) {
                val record = RecordKey.decode(key)
                CloudMutation(record.kind, record.id, remote?.version ?: 0, body, conflict)
            } else null
        }
        val ordered = changes.sortedBy { mutation ->
            val index = syncTableOrder[mutation.kind] ?: syncTableOrder.size
            if (mutation.body == null) 2 * syncTableOrder.size + 1 - index else index
        }
        return SyncPlan(cursor, known, snapshot, target, ordered.chunked(50).map {
            CloudBatch(Uuid.random().toString(), it)
        }, addedConflicts = conflicts, deferred = deferred)
    }
}

internal fun projectedBody(expected: JsonObject?, current: JsonObject?, target: JsonObject?): JsonObject? {
    if (current == expected || current == target) return target
    // The user can edit while a response is in flight. Keep those edits for the following round.
    if (current == null || target == null || expected == null) return current
    val fields = (current.keys + target.keys + expected.keys).mapNotNull { field ->
        val value = if (current[field] == expected[field]) target[field] else current[field]
        value?.let { field to it }
    }
    return JsonObject(fields.toMap())
}

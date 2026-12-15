package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.serialization.json.JsonObject

class LibrarySyncStore(
    private val courses: SqlSyncStore,
    private val todos: SqlSyncStore,
    private val preferences: CoursePreferencesSync,
    private val backup: suspend () -> Unit,
    private val refresh: suspend () -> Unit,
    private val upload: suspend (String, ByteArray) -> Unit,
    private val download: suspend (String) -> ByteArray
) : LocalSyncStore {
    override suspend fun backupBeforeFirstMerge() = backup()

    override suspend fun snapshot(): Map<String, JsonObject> = snapshotForSync().records

    override suspend fun snapshotForSync(): LocalSyncSnapshot {
        val unavailable = mutableSetOf<String>()
        val records = courses.snapshot() + todos.snapshot() + preferences.snapshot { unavailable.add(it) }
        return LocalSyncSnapshot(records, unavailable)
    }

    override suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>) {
        courses.apply(expected, changes)
        todos.apply(expected, changes)
        preferences.apply(expected, changes, download)
    }

    override suspend fun prepareUpload(changes: List<CloudMutation>) = preferences.prepareUpload(changes, upload, download)

    override suspend fun refreshAfterMerge() = refresh()
}

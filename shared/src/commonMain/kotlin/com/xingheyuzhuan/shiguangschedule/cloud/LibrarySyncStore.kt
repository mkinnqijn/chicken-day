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
        val rows = courses.snapshot()
        val id = preferences.localSeedId()
        val hidden = if (id != null && "course_tables/$id" in rows) {
            unusedSeedKeys(rows, id).also { if (it.isEmpty()) preferences.forgetLocalSeed(id) }
        } else emptySet()
        val records = (rows - hidden) + todos.snapshot() + preferences.snapshot { unavailable.add(it) }
        return LocalSyncSnapshot(records, unavailable)
    }

    override suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>) {
        val seed = preferences.localSeedId()
        courses.apply(expected, changes, seed)
        if (seed != null && changes.any { (key, body) -> key.startsWith("course_tables/") && body != null }) {
            preferences.forgetLocalSeed(seed)
        }
        todos.apply(expected, changes)
        preferences.apply(expected, changes, download)
    }

    override suspend fun prepareUpload(changes: List<CloudMutation>) = preferences.prepareUpload(changes, upload, download)

    override suspend fun refreshAfterMerge() = refresh()
}

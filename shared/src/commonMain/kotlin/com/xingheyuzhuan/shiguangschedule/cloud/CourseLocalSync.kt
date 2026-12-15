package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.room3.PooledConnection
import androidx.room3.withWriteTransaction
import androidx.sqlite.SQLiteStatement
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath

class CourseRoomSql(private val database: MainAppDatabase) : SyncSql {
    override suspend fun <T> transaction(block: suspend (SyncSqlConnection) -> T): T =
        database.withWriteTransaction { block(RoomSqlConnection(this)) }

    fun changes() = database.invalidationTracker.createFlow(*courseSyncTables.map(SyncTable::name).toTypedArray())
}

private class RoomSqlConnection(private val connection: PooledConnection) : SyncSqlConnection {
    override suspend fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> =
        connection.usePrepared(sql) { statement ->
            statement.bindSyncArgs(args)
            statement.readSyncRows()
        }

    override suspend fun execute(sql: String, args: List<Any?>) {
        connection.usePrepared(sql) { statement ->
            statement.bindSyncArgs(args)
            statement.step()
        }
    }
}

internal fun SQLiteStatement.bindSyncArgs(args: List<Any?>) {
    args.forEachIndexed { index, value ->
        when (value) {
            null -> bindNull(index + 1)
            is Long -> bindLong(index + 1, value)
            is Double -> bindDouble(index + 1, value)
            is String -> bindText(index + 1, value)
            else -> error("Unsupported SQLite parameter")
        }
    }
}

internal fun SQLiteStatement.readSyncRows(): List<Map<String, Any?>> = buildList {
    while (step()) add((0 until getColumnCount()).associate { column ->
        getColumnName(column) to when (getColumnType(column)) {
            1 -> getLong(column)
            2 -> getDouble(column)
            3 -> getText(column)
            4 -> getBlob(column)
            else -> null
        }
    })
}

class FileSyncCheckpoint(private val fs: FileSystem, private val path: Path) : SyncCheckpoint {
    override suspend fun read(): SyncState = if (fs.exists(path)) {
        fs.read(path) { syncJson.decodeFromString(readUtf8()) }
    } else {
        SyncState().also { write(it) }
    }

    override suspend fun write(state: SyncState) = fs.writeAtomically(path, syncJson.encodeToString(state).encodeToByteArray())
}

fun FileSystem.writeAtomically(path: Path, bytes: ByteArray) {
    path.parent?.let { createDirectories(it) }
    val temp = path.parent!! / "${path.name}.tmp"
    write(temp) { write(bytes) }
    atomicMove(temp, path)
}

class CloudWallpaperFiles(private val fs: FileSystem, private val cache: Path, private val filesDir: Path) {
    fun capture(path: String): String? {
        if (path.isBlank()) return null
        return try {
            val source = path.toPath()
            val size = fs.metadataOrNull(source)?.size ?: return null
            if (size !in 1..MAX_WALLPAPER_BYTES.toLong()) return null
            val bytes = fs.read(source) { readByteArray(size).takeIf { exhausted() } } ?: return null
            val hash = bytes.toByteString().sha256().hex()
            val staged = cache / hash
            if (!fs.exists(staged)) fs.writeAtomically(staged, bytes)
            hash
        } catch (_: IOException) {
            null // Local file unavailable: defer only the wallpaper record.
        }
    }

    fun stagedBytes(hash: String): ByteArray? {
        val staged = cache / verifiedHash(hash)
        return if (fs.exists(staged)) fs.read(staged) { readByteArray() } else null
    }

    suspend fun materialize(hash: String, download: suspend (String) -> ByteArray): String {
        val filename = verifiedHash(hash)
        val path = filesDir / "wallpaper_cloud_$filename.jpg"
        if (fs.exists(path)) {
            val existing = fs.read(path) { readByteString().sha256().hex() }
            if (existing == filename) return path.toString()
        }
        val bytes = stagedBytes(filename) ?: download(filename)
        require(bytes.size in 1..MAX_WALLPAPER_BYTES && bytes.toByteString().sha256().hex() == filename)
        fs.writeAtomically(path, bytes)
        return path.toString()
    }

    private fun verifiedHash(hash: String): String = hash.also { require(it.matches(Regex("[0-9a-f]{64}"))) }
}

class CoursePreferencesSync(
    private val preferences: DataStore<Preferences>,
    private val style: StyleSettingsRepository,
    private val wallpaper: CloudWallpaperFiles
) {
    internal suspend fun localSeedId() = preferences.data.first()[AppSettingsModel.KEY_LOCAL_COURSE_SEED]

    internal suspend fun forgetLocalSeed(id: String) {
        preferences.edit {
            val key = AppSettingsModel.KEY_LOCAL_COURSE_SEED
            if (it[key] == id) it.remove(key)
        }
    }

    private val appearanceKeys = with(AppSettingsModel) {
        listOf(KEY_THEME_MODE, KEY_USE_DYNAMIC_COLOR, KEY_CUSTOM_LIGHT_PRIMARY, KEY_CUSTOM_DARK_PRIMARY,
            KEY_SHOW_NON_CURRENT_WEEK_COURSES, KEY_SKIPPED_DATES, KEY_OFFICIAL_SKIPPED_DATES,
            KEY_MANUAL_SKIPPED_DATES, KEY_EXCLUDED_OFFICIAL_SKIPPED_DATES).associateBy { it.name }
    }

    suspend fun snapshot(onUnavailable: (String) -> Unit = {}): Map<String, JsonObject> {
        val settings = preferences.data.first()
        val proto = style.getStyleProto()
        return buildMap {
            for ((name, key) in appearanceKeys) {
                settings.asMap()[key]?.let { put(preferenceId(name), preferenceBody(name, it)) }
            }
            styleBody(proto)?.let { put(STYLE, it) }
            val path = proto.background_image_path.orEmpty()
            if (path.isNotBlank()) {
                val body = wallpaperBody(path)
                if (body == null) onUnavailable(WALLPAPER) else put(WALLPAPER, body)
            }
        }
    }

    suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>,
                      download: suspend (String) -> ByteArray) {
        val preferenceChanges = changes.filterKeys { it.startsWith("course_preference/") }
        if (preferenceChanges.isNotEmpty()) preferences.edit { settings ->
            for ((name, key) in appearanceKeys) {
                val id = preferenceId(name)
                if (id !in preferenceChanges) continue
                val current = settings.asMap()[key]?.let { preferenceBody(name, it) }
                val target = projectedBody(expected[id], current, preferenceChanges[id])
                if (target == current) continue
                if (target == null) settings.remove(key) else {
                    require(target.getValue("name").jsonPrimitive.content == name)
                    val value = target.getValue("value")
                    @Suppress("UNCHECKED_CAST")
                    settings[key as Preferences.Key<Any>] = when (name) {
                        AppSettingsModel.KEY_THEME_MODE.name -> value.jsonPrimitive.content
                        AppSettingsModel.KEY_USE_DYNAMIC_COLOR.name,
                        AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES.name -> value.jsonPrimitive.boolean
                        AppSettingsModel.KEY_CUSTOM_LIGHT_PRIMARY.name,
                        AppSettingsModel.KEY_CUSTOM_DARK_PRIMARY.name -> value.jsonPrimitive.long
                        else -> value.jsonArray.map { it.jsonPrimitive.content }.toSet()
                    }
                }
            }
        }
        if (STYLE !in changes && WALLPAPER !in changes) return
        val downloaded = changes[WALLPAPER]?.let { wallpaper.materialize(it.hash(), download) }
        style.updateCloudStyle { current ->
            val previousStyle = styleBody(current)
            val desiredStyle = if (STYLE in changes) projectedBody(expected[STYLE], previousStyle, changes[STYLE]) else previousStyle
            val proto = if (previousStyle == desiredStyle) current else decodeStyle(desiredStyle)
            val currentPath = current.background_image_path.orEmpty()
            if (WALLPAPER !in changes) return@updateCloudStyle proto.copy(background_image_path = currentPath)
            val currentWallpaper = wallpaperBody(currentPath)
            // The local file may have changed after planning. Do not overwrite
            // an unavailable local image with a remote version in that window.
            if (currentPath.isNotBlank() && currentWallpaper == null)
                return@updateCloudStyle proto.copy(background_image_path = currentPath)
            val desiredWallpaper = projectedBody(expected[WALLPAPER], currentWallpaper, changes[WALLPAPER])
            val path = when (desiredWallpaper) {
                currentWallpaper -> currentPath
                null -> ""
                else -> requireNotNull(downloaded)
            }
            proto.copy(background_image_path = path)
        }
    }

    suspend fun prepareUpload(changes: List<CloudMutation>, upload: suspend (String, ByteArray) -> Unit,
                              download: suspend (String) -> ByteArray) {
        for (change in changes.filter { it.kind == "wallpaper" }) {
            val images = listOfNotNull(change.body, change.conflict?.get("local") as? JsonObject)
            for (hash in images.map { it.hash() }.distinct()) {
                val staged = wallpaper.stagedBytes(hash)
                if (staged == null) download(hash) else upload(hash, staged)
            }
        }
    }

    private fun preferenceId(name: String) = RecordKey("course_preference", syncUuid("course_preference", name)).encoded

    private fun preferenceBody(name: String, value: Any) = JsonObject(mapOf(
        "name" to JsonPrimitive(name), "value" to when (value) {
            is Boolean -> JsonPrimitive(value)
            is Long -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Set<*> -> JsonArray(value.map { it as String }.sorted().map(::JsonPrimitive))
            else -> error("Unsupported course preference")
        }))

    private fun styleBody(value: ScheduleGridStyleProto): JsonObject? {
        val clean = value.copy(background_image_path = "")
        if (clean == ScheduleGridStyleProto().copy(background_image_path = "")) return null
        val bytes = ScheduleGridStyleProto.ADAPTER.encode(clean).toByteString().base64()
        return JsonObject(mapOf("wire_v1" to JsonPrimitive(bytes)))
    }

    private fun decodeStyle(body: JsonObject?): ScheduleGridStyleProto {
        if (body == null) return ScheduleGridStyleProto()
        val bytes = requireNotNull(body.getValue("wire_v1").jsonPrimitive.content.decodeBase64())
        return ScheduleGridStyleProto.ADAPTER.decode(bytes.toByteArray())
    }

    private fun wallpaperBody(path: String): JsonObject? = wallpaper.capture(path)?.let {
        JsonObject(mapOf("sha256" to JsonPrimitive(it)))
    }

    private fun JsonObject.hash() = getValue("sha256").jsonPrimitive.content

    companion object {
        private val STYLE = RecordKey("course_style", syncUuid("course_style", "main")).encoded
        private val WALLPAPER = RecordKey("wallpaper", syncUuid("wallpaper", "course")).encoded
    }
}

package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.room3.PooledConnection
import androidx.room3.withWriteTransaction
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.koin.core.Koin

/** Run once after opening the database and before resolving services, sync or editable UI. */
fun Koin.recoverCourseImports() {
    val journal = CourseImportJournal(get(), get(), get())
    val filesDir = get<AppStorage>().filesDir
    runBlocking(Dispatchers.IO) { journal.recover(filesDir) }
}

@Serializable
internal data class StoredCourseAppearance(
    val theme: String?,
    val dynamic: Boolean?,
    val light: Long?,
    val dark: Long?,
    val showOtherWeeks: Boolean?
)

@Serializable
private data class ImportUndo(
    val version: Int,
    val restoreSelection: Boolean,
    val selectedId: String?,
    val appearance: StoredCourseAppearance?,
    val style: String?,
    val stagedWallpaper: String?
)

/**
 * The one-row journal lives in the same SQLite file as the course tables, never in a
 * synced table or an exported backup. Commit the undo record BEFORE touching either
 * DataStore. Remove it INSIDE the transaction that installs the courses, so a crash
 * can leave only (old SQL + undo) or (new SQL + no undo). A failed rollback keeps
 * its row for the next startup. Both import entry points share the same mutex.
 */
internal class CourseImportJournal(
    private val database: MainAppDatabase,
    private val settings: AppSettingsRepository,
    private val styles: StyleSettingsRepository
) {
    private companion object {
        val lock = Mutex()
        const val TABLE = "local_course_import_undo"
        val stagedName = Regex("wallpaper_[a-fA-F0-9-]{36}\\.jpg")
    }

    suspend fun write(
        selection: Boolean,
        style: Boolean,
        personalized: Boolean = false,
        filesDir: Path? = null,
        newWallpaper: Path? = null,
        change: suspend () -> Unit
    ) = lock.withLock {
        currentCoroutineContext().ensureActive()
        require(!personalized || (style && filesDir != null))
        if (newWallpaper != null) {
            require(personalized && newWallpaper.parent == filesDir && stagedName.matches(newWallpaper.name))
            check(!FileSystem.SYSTEM.exists(newWallpaper))
        }
        withContext<Unit>(NonCancellable) {
            val previousStyle = if (style) styles.getStyleProto() else null
            val undo = ImportUndo(
                version = 1,
                restoreSelection = selection,
                selectedId = if (selection) settings.storedCourseSelection() else null,
                appearance = if (personalized) settings.storedCourseAppearance() else null,
                style = previousStyle?.let { ScheduleGridStyleProto.ADAPTER.encode(it).toByteString().base64() },
                stagedWallpaper = newWallpaper?.name
            )
            val text = Json.encodeToString(undo)
            database.withWriteTransaction<Unit> {
                usePrepared("CREATE TABLE IF NOT EXISTS $TABLE (" +
                    "id INTEGER PRIMARY KEY CHECK(id = 1), body TEXT NOT NULL, digest TEXT NOT NULL)") { it.step() }
                // No REPLACE: never overwrite an unresolved or damaged journal.
                usePrepared("INSERT INTO $TABLE(id,body,digest) VALUES(1,?,?)") {
                    it.bindText(1, text)
                    it.bindText(2, text.encodeUtf8().sha256().hex())
                    it.step()
                }
            }
            try {
                database.withWriteTransaction<Unit> {
                    change()
                    clearUndo()
                }
            } catch (error: Throwable) {
                // If SQLite already committed, its undo row is gone: never roll it back.
                runCatching { recoverLocked(filesDir) }.exceptionOrNull()?.let(error::addSuppressed)
                throw error
            }
            // The old wallpaper must survive every failure before the SQL commit.
            if (personalized) {
                val old = previousStyle?.background_image_path?.takeIf(String::isNotBlank)?.toPath()
                if (old != null && old != newWallpaper && old.parent == filesDir && old.name.startsWith("wallpaper_")) {
                    runCatching { FileSystem.SYSTEM.delete(old) }
                }
            }
        }
    }

    suspend fun recover(filesDir: Path) = lock.withLock { recoverLocked(filesDir) }

    private suspend fun recoverLocked(filesDir: Path?) {
        database.withWriteTransaction<Unit> {
            val exists = usePrepared("SELECT 1 FROM sqlite_master WHERE type='table' AND name='$TABLE'") { it.step() }
            if (!exists) return@withWriteTransaction
            val body = usePrepared("SELECT body,digest FROM $TABLE WHERE id=1") { row ->
                if (!row.step()) return@usePrepared null
                val text = row.getText(0)
                check(row.getText(1) == text.encodeUtf8().sha256().hex()) { "Invalid course import journal" }
                text
            } ?: return@withWriteTransaction
            val undo = Json.decodeFromString<ImportUndo>(body)
            check(undo.version == 1)
            val previous = undo.style?.let { ScheduleGridStyleProto.ADAPTER.decode(requireNotNull(it.decodeBase64())) }
            val staged = undo.stagedWallpaper?.let {
                check(stagedName.matches(it) && undo.appearance != null && previous != null)
                requireNotNull(filesDir) / it
            }
            // All writes are idempotent. Restore only the keys owned by this import.
            if (previous != null) styles.applyCourseStyle(previous)
            undo.appearance?.let { settings.restoreCourseAppearance(it) }
            if (undo.restoreSelection) settings.setStoredCourseSelection(undo.selectedId)
            if (staged != null && staged.toString() != previous?.background_image_path) {
                runCatching { FileSystem.SYSTEM.delete(staged) }
            }
            clearUndo()
        }
    }

    private suspend fun PooledConnection.clearUndo() {
        usePrepared("DELETE FROM $TABLE WHERE id=1") { it.step() }
    }
}

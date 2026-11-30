package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.NativeSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
internal data class IosTodo(
    val id: Long,
    val title: String,
    val dueDate: String?,
    val endDate: String?,
    val startTime: String?,
    val endTime: String?,
    val location: String,
    val notes: String,
    val completed: Boolean,
    val deleted: Boolean,
    val group: String?,
    val children: List<IosSubTodo>
)

@Serializable
internal data class IosSubTodo(val id: Long, val description: String, val completed: Boolean)

internal class IosTodoStore(private val path: String) : SyncSql {
    private val lock = Mutex()
    private val mutableTodos = MutableStateFlow<List<IosTodo>>(emptyList())
    val todos = mutableTodos.asStateFlow()
    private val db by lazy {
        NativeSQLiteDriver().open(path).apply {
            execSQL("PRAGMA foreign_keys=ON")
            execSQL("PRAGMA busy_timeout=5000")
            execSQL("PRAGMA journal_mode=WAL")
            execSQL("BEGIN IMMEDIATE")
            try {
                iosTodoSchema.forEach { sql -> execSQL(sql) }
                execSQL("COMMIT")
            } catch (error: Throwable) {
                execSQL("ROLLBACK")
                close()
                throw error
            }
        }
    }

    override suspend fun <T> transaction(block: suspend (SyncSqlConnection) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            db.execSQL("BEGIN IMMEDIATE")
            try {
                block(NativeConnection(db)).also { db.execSQL("COMMIT") }
            } catch (error: Throwable) {
                db.execSQL("ROLLBACK")
                throw error
            }
        }
    }

    suspend fun backupTo(path: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            NativeConnection(db).execute("VACUUM INTO ?", listOf(path))
            NativeSQLiteDriver().open(path).use { copy ->
                val result = NativeConnection(copy).query("PRAGMA integrity_check")
                check(result.single().values.single() == "ok")
            }
        }
    }

    suspend fun refresh() {
        transaction { sql ->
            val children = sql.query("SELECT id, parentId, description, isCompleted FROM sub_todo_items ORDER BY id")
                .groupBy { it.getValue("parentId") as Long }
            val rows = sql.query("""SELECT i.*, g.name AS groupName FROM todo_items i LEFT JOIN todo_groups g
                ON g.id = i.groupId ORDER BY i.isPinned DESC, i.dueDate IS NULL, i.dueDate, i.id DESC""")
            mutableTodos.value = rows.map { row ->
                val id = row.getValue("id") as Long
                IosTodo(id, row["title"] as String, row["dueDate"] as? String, row["endDate"] as? String,
                    row["startTime"] as? String, row["endTime"] as? String,
                    row["location"] as String, row["notes"] as String, row["isCompleted"] == 1L,
                    row["deletedAt"] != null, row["groupName"] as? String, children[id].orEmpty().map {
                        IosSubTodo(it["id"] as Long, it["description"] as String, it["isCompleted"] == 1L)
                    })
            }
        }
    }

    suspend fun edit(id: Long?, title: String, dueDate: String?, location: String, notes: String) {
        transaction { sql ->
            if (id == null) {
                sql.execute("""INSERT INTO todo_items (title, dueDate, creationDateTime, isCompleted, flag, notes,
                    location, reminderPersistent, reminderStrong) VALUES (?, ?, ?, 0, 0, ?, ?, 0, 0)""",
                    listOf(title, dueDate, now(), notes, location))
            } else {
                sql.execute("""UPDATE todo_items SET title = ?, dueDate = ?, location = ?, notes = ?,
                    endDate = CASE WHEN endDate >= ? THEN endDate ELSE NULL END,
                    occurrenceEditedAt = CASE WHEN generatedFromTodoId IS NOT NULL
                        THEN COALESCE(occurrenceEditedAt, ?) ELSE occurrenceEditedAt END
                    WHERE id = ? AND deletedAt IS NULL""", listOf(title, dueDate, location, notes, dueDate, now(), id))
            }
        }
        refresh()
    }

    suspend fun complete(id: Long, completed: Boolean) {
        transaction { it.execute("UPDATE todo_items SET isCompleted = ?, completedDateTime = ? WHERE id = ? AND deletedAt IS NULL",
            listOf(if (completed) 1L else 0L, if (completed) now() else null, id)) }
        refresh()
    }

    suspend fun completeChild(id: Long, completed: Boolean) {
        transaction { it.execute("UPDATE sub_todo_items SET isCompleted = ? WHERE id = ?",
            listOf(if (completed) 1L else 0L, id)) }
        refresh()
    }

    suspend fun delete(id: Long, hard: Boolean) {
        transaction {
            if (hard) it.execute("DELETE FROM todo_items WHERE id = ? AND deletedAt IS NOT NULL", listOf(id))
            else it.execute("UPDATE todo_items SET deletedAt = ? WHERE id = ? AND deletedAt IS NULL", listOf(now(), id))
        }
        refresh()
    }

    suspend fun restore(id: Long) {
        transaction { it.execute("UPDATE todo_items SET deletedAt = NULL WHERE id = ?", listOf(id)) }
        refresh()
    }

    private fun now() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).toString()

    private class NativeConnection(private val db: SQLiteConnection) : SyncSqlConnection {
        override suspend fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> = db.prepare(sql).use {
            it.bindSyncArgs(args)
            it.readSyncRows()
        }

        override suspend fun execute(sql: String, args: List<Any?>) {
            db.prepare(sql).use {
                it.bindSyncArgs(args)
                it.step()
            }
        }
    }
}

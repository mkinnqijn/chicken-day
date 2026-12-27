package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaChildEdits
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaReviewItem
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import com.xingheyuzhuan.shiguangschedule.agenda.uniqueAgendaGroupName
import com.xingheyuzhuan.shiguangschedule.windows.DatabaseSafety
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal class DesktopTodoStore(private val path: String) : SyncSql, AutoCloseable {
    private val lock = Mutex()
    private val mutableSnapshot = MutableStateFlow(DesktopAgendaSnapshot())
    val snapshot = mutableSnapshot.asStateFlow()
    // Keep an open/upgrade failure for this store's lifetime. Kotlin lazy alone retries a
    // failed initializer, taking another full backup on every notification/calendar retry.
    private val connection = lazy {
        try {
            Result.success(openDatabase())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun openDatabase(): SQLiteConnection {
        val upgrading = DatabaseSafety.beforeUpgrade(path, target = 32, minimumSourceVersion = 25)
        val db = BundledSQLiteDriver().open(path)
        try {
            db.execSQL("PRAGMA foreign_keys=ON")
            db.execSQL("PRAGMA busy_timeout=5000")
            db.execSQL("PRAGMA journal_mode=WAL")
            db.execSQL("BEGIN IMMEDIATE")
            try {
                if (upgrading) migrateDesktopTodos(db)
                desktopTodoSchema.forEach(db::execSQL)
                if (upgrading) {
                    for (table in todoSyncTables) {
                        val actual = NativeConnectionColumns.read(db, table.name)
                        require(actual.containsAll(table.columns)) { "待办表字段不完整：" + table.name }
                    }
                    DatabaseSafety.check(db)
                }
                db.execSQL("PRAGMA user_version=32")
                db.execSQL("COMMIT")
            } catch (error: Throwable) {
                runCatching { db.execSQL("ROLLBACK") }.exceptionOrNull()?.let(error::addSuppressed)
                throw error
            }
            return db
        } catch (error: Throwable) {
            runCatching { db.close() }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
    }

    private val db get() = connection.value.getOrThrow()
    override fun close() { if (connection.isInitialized()) connection.value.getOrNull()?.close() }

    private object NativeConnectionColumns {
        fun read(db: SQLiteConnection, table: String): Set<String> =
            db.prepare("PRAGMA table_info(" + table + ")").use { stmt ->
                buildSet { while (stmt.step()) add(stmt.getText(1)) }
            }
    }
    override suspend fun <T> transaction(block: suspend (SyncSqlConnection) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            db.execSQL("BEGIN IMMEDIATE")
            try {
                block(NativeConnection(db)).also { db.execSQL("COMMIT") }
            } catch (error: Throwable) {
                runCatching { db.execSQL("ROLLBACK") }.exceptionOrNull()?.let(error::addSuppressed)
                throw error
            }
        }
    }

    suspend fun backupTo(path: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            NativeConnection(db).execute("VACUUM INTO ?", listOf(path))
            BundledSQLiteDriver().open(path).use { copy ->
                val result = NativeConnection(copy).query("PRAGMA integrity_check")
                check(result.single().values.single() == "ok")
            }
        }
    }

    suspend fun refresh() {
        transaction { sql ->
            val children = sql.query("SELECT id, parentId, description, isCompleted FROM sub_todo_items ORDER BY id")
                .groupBy { it.getValue("parentId") as Long }
            val groups = sql.query("SELECT id, name, color, sortOrder FROM todo_groups ORDER BY sortOrder, name, id")
                .map { DesktopAgendaGroup(it["id"] as Long, it["name"] as String, it["color"] as Long, it["sortOrder"] as Long) }
            val rules = sql.query("SELECT * FROM repeat_rules").associate { it["id"] to it.agendaRule() }
            val rows = sql.query("""SELECT i.*, g.name AS groupName FROM todo_items i LEFT JOIN todo_groups g
                ON g.id = i.groupId ORDER BY i.isPinned DESC, i.dueDate IS NULL, i.dueDate, i.id DESC""")
            mutableSnapshot.value = DesktopAgendaSnapshot(rows.map { row ->
                val id = row.getValue("id") as Long
                val reminder = (row["reminderMode"] as? String)?.let {
                    DesktopAgendaReminder(it, row["reminderOffsetMinutes"] as? Long, row["reminderDayOffset"] as? Long,
                        row["reminderTime"] as? String, row["reminderPersistent"] == 1L, row["reminderStrong"] == 1L)
                }
                DesktopTodo(id, DesktopTodoDraft(row["title"] as String, row["dueDate"] as? String, row["endDate"] as? String,
                    row["startTime"] as? String, row["endTime"] as? String, row["location"] as String,
                    row["notes"] as String, row["isPinned"] == 1L, row["flag"] as Long,
                    row["groupId"] as? Long, rules[row["repeatRuleId"]], reminder),
                    row["isCompleted"] == 1L, row["creationDateTime"] as String, row["completedDateTime"] as? String,
                    row["deletedAt"] != null, row["groupName"] as? String, children[id].orEmpty().map {
                        DesktopSubTodo(it["id"] as Long, it["description"] as String, it["isCompleted"] == 1L)
                    }, row["repeatRuleId"] as? String, row["seriesId"] as? String, row["occurrenceDate"] as? String)
            }, groups, loaded = true)
        }
    }

    suspend fun save(
        id: Long?, draft: DesktopTodoDraft, childEdits: Map<Long?, List<String>> = emptyMap(),
        repeatScope: DesktopRepeatScope = DesktopRepeatScope.EntireSeries
    ): Long = saveEditor(id, draft, AgendaChildEdits(childEdits), repeatScope)

    suspend fun saveEditor(
        id: Long?, draft: DesktopTodoDraft, edits: AgendaChildEdits,
        repeatScope: DesktopRepeatScope = DesktopRepeatScope.EntireSeries, completed: Boolean = false,
        onCommitted: () -> Unit = {}
    ): Long {
        val identity = transaction { sql -> writeDraft(sql, id, draft, edits, repeatScope, completed) }
        onCommitted()
        refresh()
        return identity
    }

    suspend fun flagSelected(ids: List<Long>, flag: Long) {
        require(flag in 0L..7L)
        transaction { sql ->
            val editedAt = now()
            for (id in ids) sql.setAgendaFlag(id, flag, editedAt)
        }
        refresh()
    }

    suspend fun saveReviewed(items: List<AgendaReviewItem<DesktopTodoDraft>>, onCommitted: () -> Unit = {}) {
        require(items.isNotEmpty())
        transaction { sql ->
            for (item in items) writeDraft(sql, null, item.draft, AgendaChildEdits(mapOf(null to item.children)),
                DesktopRepeatScope.EntireSeries, item.completed)
        }
        onCommitted()
        refresh()
    }

    private suspend fun writeDraft(
        sql: SyncSqlConnection, id: Long?, draft: DesktopTodoDraft, edits: AgendaChildEdits,
        repeatScope: DesktopRepeatScope, completed: Boolean
    ): Long {
        require(draft.title.isNotBlank())
        val row = id?.let { sql.liveTodo(it) ?: error("Missing active todo") }
        draft.groupId?.let { group ->
            require(sql.query("SELECT id FROM todo_groups WHERE id=?", listOf(group)).isNotEmpty())
        }
        val series = row?.get("seriesId") as? String
        val previousRule = sql.rule(row?.get("repeatRuleId") as? String)
        val singleOccurrence = row != null && previousRule != null && series != null &&
            repeatScope == DesktopRepeatScope.OnlyThis
        if (singleOccurrence) {
            sql.preserveSeriesTemplate(requireNotNull(row), requireNotNull(series), requireNotNull(previousRule))
        }
        val reminder = draft.reminder
        val arguments = listOf(draft.title.trim(), draft.dueDate, draft.endDate, draft.startTime, draft.endTime,
            draft.location, draft.notes, draft.pinned.sqlValue(), draft.flag, draft.groupId, reminder?.mode,
            reminder?.offsetMinutes, reminder?.dayOffset, reminder?.time, (reminder?.persistent == true).sqlValue(),
            (reminder?.strong == true).sqlValue())
        val todoId = if (id == null) {
            sql.execute("""INSERT INTO todo_items (title, dueDate, endDate, startTime, endTime, location, notes,
                isPinned, flag, groupId, reminderMode, reminderOffsetMinutes, reminderDayOffset,
                reminderTime, reminderPersistent, reminderStrong, creationDateTime, isCompleted)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""", arguments + now())
            sql.query("SELECT last_insert_rowid() AS id").single()["id"] as Long
        } else {
            sql.execute("""UPDATE todo_items SET title=?, dueDate=?, endDate=?, startTime=?, endTime=?, location=?,
                notes=?, isPinned=?, flag=?, groupId=?, reminderMode=?, reminderOffsetMinutes=?, reminderDayOffset=?,
                reminderTime=?, reminderPersistent=?, reminderStrong=?, occurrenceEditedAt=
                CASE WHEN seriesId IS NOT NULL THEN COALESCE(occurrenceEditedAt, ?) ELSE occurrenceEditedAt END
                WHERE id=? AND deletedAt IS NULL""", arguments + listOf(now(), id))
            id
        }
        if (singleOccurrence) {
            if (draft.rule == null) {
                // Retain the occupied calendar slot without attaching this row to the rule.
                sql.execute("UPDATE todo_items SET repeatRuleId=NULL WHERE id=?", listOf(todoId))
            }
        } else {
            val updated = if (series != null && previousRule != null && row != null) {
                sql.updateSeriesDraft(todoId, series, row, previousRule, draft, arguments)
            } else draft
            sql.updateRule(todoId, row, updated)
        }
        if (id == null && completed) {
            sql.execute("UPDATE todo_items SET isCompleted=1, completedDateTime=? WHERE id=?", listOf(now(), todoId))
        }
        sql.writeAgendaChildren(todoId, edits, now())
        return todoId
    }

    suspend fun setPinned(id: Long, pinned: Boolean) {
        transaction { sql ->
            sql.setAgendaPinned(id, pinned, now())
        }
        refresh()
    }

    suspend fun complete(id: Long, completed: Boolean, widgetUndoToken: String? = null) {
        transaction { sql ->
            val row = sql.liveTodo(id) ?: return@transaction
            if ((row["isCompleted"] == 1L) == completed) return@transaction
            if (!completed && widgetUndoToken != null) {
                val stamp = row["completedDateTime"] as? String ?: return@transaction
                val time = runCatching { java.time.LocalDateTime.parse(stamp) }.getOrNull() ?: return@transaction
                if (widgetUndoToken != "$id:$stamp" ||
                    !time.isAfter(java.time.LocalDateTime.now().minusMinutes(3))) return@transaction
            }
            sql.execute("UPDATE todo_items SET isCompleted=?, completedDateTime=? WHERE id=?",
                listOf(completed.sqlValue(), if (completed) now() else null, id))
            if (completed) {
                val rule = sql.rule(row["repeatRuleId"] as? String) ?: return@transaction
                val series = row["seriesId"] as? String ?: return@transaction
                val date = ((row["occurrenceDate"] ?: row["dueDate"]) as? String)?.agendaDate() ?: return@transaction
                val count = sql.query("SELECT count(*) AS n FROM todo_items WHERE seriesId=?", listOf(series))
                    .single()["n"] as Long
                val next = sql.nextLiveAgendaSlot(rule, date, count.toInt(), series) ?: return@transaction
                val template = if (row["occurrenceEditedAt"] != null) {
                    sql.seriesTemplate(requireNotNull(row["repeatRuleId"] as? String)) ?: row
                } else row
                sql.copyOccurrence(template, next, sourceId = id)
            } else {
                sql.discardUntouchedNextOccurrence(id)
            }
        }
        refresh()
    }

    suspend fun prepareCalendar(date: LocalDate): Boolean {
        val generated = transaction { sql ->
            var changed = false
            for (row in sql.query("SELECT * FROM repeat_rules")) {
                val rule = row.agendaRule() ?: continue
                if (rule.frequency == AgendaFrequency.Daily && rule.createsNextOnCompletion) continue
                val template = sql.seriesTemplate(row.getValue("id") as String) ?: continue
                for (occurrence in rule.startsBetween(date.plus(-template.spanDays(), DateTimeUnit.DAY), date)) {
                    if (sql.copyOccurrence(template, occurrence)) changed = true
                }
            }
            changed
        }
        if (generated) refresh()
        return generated
    }

    suspend fun saveGroup(id: Long?, name: String, color: Long = 0) {
        require(name.isNotBlank())
        transaction { sql ->
            val usedNames = sql.query("SELECT id, name FROM todo_groups")
                .filter { it["id"] != id }.mapTo(mutableSetOf()) { it.getValue("name") as String }
            val uniqueName = uniqueAgendaGroupName(name.trim(), usedNames)
            if (id == null) sql.execute("""INSERT INTO todo_groups (name, color, sortOrder)
                VALUES (?, ?, (SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM todo_groups))""", listOf(uniqueName, color))
            else sql.execute("UPDATE todo_groups SET name=?, color=? WHERE id=?", listOf(uniqueName, color, id))
        }
        refresh()
    }

    suspend fun deleteGroup(id: Long) {
        transaction {
            it.execute("UPDATE todo_items SET groupId=NULL WHERE groupId=?", listOf(id))
            it.execute("DELETE FROM todo_groups WHERE id=?", listOf(id))
        }
        refresh()
    }

    suspend fun moveGroup(id: Long, step: Int) {
        transaction { sql ->
            val ids = sql.query("SELECT id FROM todo_groups ORDER BY sortOrder, name, id")
                .map { it["id"] as Long }.toMutableList()
            val from = ids.indexOf(id)
            val target = from + step
            if (from !in ids.indices || target !in ids.indices) return@transaction
            ids.add(target, ids.removeAt(from))
            ids.forEachIndexed { index, group ->
                sql.execute("UPDATE todo_groups SET sortOrder=? WHERE id=?", listOf(index.toLong(), group))
            }
        }
        refresh()
    }

    suspend fun duplicate(ids: List<Long>) {
        transaction { sql ->
            for (source in ids.distinct()) {
                val item = sql.liveTodo(source) ?: continue
                sql.execute("""INSERT INTO todo_items (title, dueDate, endDate, startTime, endTime, location, notes,
                    groupId, flag, reminderMode, reminderOffsetMinutes, reminderDayOffset, reminderTime,
                    reminderPersistent, reminderStrong, creationDateTime, isCompleted)
                    SELECT title, dueDate, endDate, startTime, endTime, location, notes, groupId, flag, reminderMode,
                    reminderOffsetMinutes, reminderDayOffset, reminderTime, reminderPersistent, reminderStrong, ?, 0
                    FROM todo_items WHERE id=?""", listOf(now(), item["id"]))
                val id = sql.query("SELECT last_insert_rowid() AS id").single()["id"]
                sql.execute("""INSERT INTO sub_todo_items (parentId, description, isCompleted)
                    SELECT ?, description, isCompleted FROM sub_todo_items WHERE parentId=? ORDER BY id""", listOf(id, source))
            }
        }
        refresh()
    }

    suspend fun merge(ids: List<Long>, title: String) {
        require(title.isNotBlank())
        transaction { sql ->
            val tasks = ids.distinct().mapNotNull { sql.liveTodo(it) }
            if (tasks.size < 2) return@transaction
            val due = tasks.mapNotNull { it["dueDate"] as? String }.maxOrNull()
            sql.execute("""INSERT INTO todo_items (title, dueDate, creationDateTime, isCompleted, flag, notes, location,
                reminderPersistent, reminderStrong) VALUES (?, ?, ?, 0, 0, '', '', 0, 0)""", listOf(title.trim(), due, now()))
            val id = sql.query("SELECT last_insert_rowid() AS id").single()["id"]
            val deletedAt = now()
            for (row in tasks) {
                val from = row["id"] as Long
                sql.execute("INSERT INTO sub_todo_items (parentId, description, isCompleted) VALUES (?, ?, ?)",
                    listOf(id, row["title"], row["isCompleted"]))
                sql.execute("""INSERT INTO sub_todo_items (parentId, description, isCompleted)
                    SELECT ?, description, isCompleted FROM sub_todo_items WHERE parentId=? ORDER BY id""", listOf(id, from))
                sql.execute("UPDATE todo_items SET deletedAt=? WHERE id=?", listOf(deletedAt, from))
            }
        }
        refresh()
    }

    suspend fun completeChild(id: Long, completed: Boolean) {
        transaction { it.setAgendaChildCompleted(id, completed, now()) }
        refresh()
    }

    suspend fun delete(id: Long, hard: Boolean) {
        transaction {
            if (hard) it.purgeTrashedAgendaItem(id)
            else it.execute("UPDATE todo_items SET deletedAt = ? WHERE id = ? AND deletedAt IS NULL", listOf(now(), id))
        }
        refresh()
    }

    suspend fun deleteSeries(id: Long) {
        transaction { sql ->
            val row = sql.liveTodo(id) ?: return@transaction
            val series = row["seriesId"] ?: return@transaction
            sql.execute("UPDATE todo_items SET deletedAt=? WHERE seriesId=? AND deletedAt IS NULL", listOf(now(), series))
            // Rules stay attached while items are recoverable. Only live items can seed recurrence.
        }
        refresh()
    }

    suspend fun restore(id: Long) {
        transaction { it.execute("UPDATE todo_items SET deletedAt = NULL WHERE id = ?", listOf(id)) }
        refresh()
    }

    private fun now() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).toString()

    private suspend fun SyncSqlConnection.liveTodo(id: Long) =
        query("SELECT * FROM todo_items WHERE id=? AND deletedAt IS NULL", listOf(id)).singleOrNull()

    private suspend fun SyncSqlConnection.rule(id: String?) = id?.let {
        query("SELECT * FROM repeat_rules WHERE id=?", listOf(it)).firstOrNull()?.agendaRule()
    }

    private suspend fun SyncSqlConnection.seriesTemplate(ruleId: String) =
        query("""SELECT * FROM todo_items WHERE repeatRuleId=? AND deletedAt IS NULL
            ORDER BY occurrenceEditedAt IS NOT NULL, COALESCE(occurrenceDate, dueDate), id LIMIT 1""",
            listOf(ruleId)).firstOrNull()

    private suspend fun SyncSqlConnection.preserveSeriesTemplate(
        row: Map<String, Any?>, series: String, rule: AgendaRecurrence
    ) {
        val anotherTemplate = query("""SELECT id FROM todo_items WHERE repeatRuleId=? AND id<>?
            AND deletedAt IS NULL AND occurrenceEditedAt IS NULL LIMIT 1""", listOf(row["repeatRuleId"], row["id"]))
        if (anotherTemplate.isNotEmpty()) return
        val date = ((row["occurrenceDate"] ?: row["dueDate"]) as? String)?.agendaDate() ?: return
        val count = query("SELECT count(*) AS n FROM todo_items WHERE seriesId=?", listOf(series)).single()["n"] as Long
        val next = nextLiveAgendaSlot(rule.copy(createsNextOnCompletion = true), date, count.toInt(), series) ?: return
        copyOccurrence(row, next, retainAfterUndo = true)
    }

    private suspend fun SyncSqlConnection.updateSeriesDraft(
        id: Long, series: String, row: Map<String, Any?>, previousRule: AgendaRecurrence,
        draft: DesktopTodoDraft, arguments: List<Any?>
    ): DesktopTodoDraft {
        val oldDate = (row["dueDate"] as? String)?.agendaDate()
        val start = draft.dueDate?.agendaDate()
        val shift = if (oldDate != null && start != null) oldDate.daysUntil(start) else 0
        val span = if (start != null) start.daysUntil(draft.endDate?.agendaDate() ?: start) else 0
        val occurrences = query("SELECT id, dueDate, occurrenceDate, repeatRuleId, deletedAt, isCompleted, occurrenceEditedAt FROM todo_items WHERE seriesId=?",
            listOf(series))
        if (shift != 0) {
            for (item in occurrences) execute("UPDATE todo_items SET occurrenceDate=NULL WHERE id=?", listOf(item["id"]))
        }
        for (item in occurrences) {
            val due = (item["dueDate"] as? String)?.agendaDate()?.plus(shift, DateTimeUnit.DAY)
            val original = (item["occurrenceDate"] as? String)?.agendaDate()
            val slot = original?.plus(shift, DateTimeUnit.DAY)
            val end = due?.plus(span, DateTimeUnit.DAY)?.takeIf { draft.endDate != null }
            val updateContent = item["id"] != id && item["repeatRuleId"] == row["repeatRuleId"] &&
                item["deletedAt"] == null && item["isCompleted"] == 0L && item["occurrenceEditedAt"] == null
            if (!updateContent) {
                if (shift != 0) execute("UPDATE todo_items SET occurrenceDate=? WHERE id=?", listOf(slot?.toString(), item["id"]))
            } else {
                val fields = arguments.toMutableList().apply {
                    this[1] = due?.toString()
                    this[2] = end?.toString()
                }
                execute("""UPDATE todo_items SET title=?, dueDate=?, endDate=?, startTime=?, endTime=?, location=?,
                    notes=?, isPinned=?, flag=?, groupId=?, reminderMode=?, reminderOffsetMinutes=?, reminderDayOffset=?,
                    reminderTime=?, reminderPersistent=?, reminderStrong=?, occurrenceDate=?
                    WHERE id=? AND seriesId=?""", fields + listOf(slot?.toString(), item["id"], series))
            }
        }
        return draft.copy(rule = draft.rule?.let {
            it.copy(anchor = it.anchor.plus(shift, DateTimeUnit.DAY),
                end = if (it.end == previousRule.end) it.end?.plus(shift, DateTimeUnit.DAY) else it.end)
        })
    }

    private suspend fun SyncSqlConnection.updateRule(id: Long, row: Map<String, Any?>?, draft: DesktopTodoDraft) {
        val previousId = row?.get("repeatRuleId") as? String
        val previous = rule(previousId)
        val requested = draft.rule
        if (requested == previous) return
        if (requested == null) {
            execute("""UPDATE todo_items SET repeatRuleId=NULL, seriesId=NULL, occurrenceDate=NULL,
                generatedFromTodoId=NULL, occurrenceEditedAt=NULL WHERE repeatRuleId=?""", listOf(previousId))
            execute("DELETE FROM repeat_rules WHERE id=?", listOf(previousId))
            return
        }
        val ruleId = previousId ?: Uuid.random().toString()
        val series = row?.get("seriesId").takeIf { previousId != null } as? String ?: Uuid.random().toString()
        val occurrence = if (previousId == null) draft.dueDate ?: requested.anchor.toString()
            else query("SELECT occurrenceDate FROM todo_items WHERE id=?", listOf(id)).single()["occurrenceDate"]
        execute("""INSERT INTO repeat_rules (id, seriesId, frequency, interval, weekdays, monthDays, months,
            endDate, maxOccurrences, anchorDate, createNextOnCompletion) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET frequency=excluded.frequency, interval=excluded.interval,
            weekdays=excluded.weekdays, monthDay=NULL, monthDays=excluded.monthDays, months=excluded.months,
            endDate=excluded.endDate, maxOccurrences=excluded.maxOccurrences,
            anchorDate=excluded.anchorDate, createNextOnCompletion=excluded.createNextOnCompletion""",
            listOf(ruleId, series, requested.frequency.name, requested.interval.toLong(),
                requested.weekdays.sortedBy { it.ordinal }.joinToString(",") { it.name }.ifEmpty { null },
                requested.monthDays.sorted().joinToString(",").ifEmpty { null },
                requested.months.sorted().joinToString(",").ifEmpty { null }, requested.end?.toString(), requested.count?.toLong(),
                requested.anchor.toString(), requested.createsNextOnCompletion.sqlValue()))
        execute("UPDATE todo_items SET repeatRuleId=?, seriesId=?, occurrenceDate=? WHERE id=?",
            listOf(ruleId, series, occurrence, id))
    }

    private suspend fun SyncSqlConnection.copyOccurrence(
        row: Map<String, Any?>, date: LocalDate, retainAfterUndo: Boolean = false,
        sourceId: Long = row["id"] as Long
    ): Boolean {
        val key = row["seriesId"] as? String ?: return false
        if (query("SELECT id FROM todo_items WHERE seriesId=? AND occurrenceDate=?", listOf(key, date.toString()))
                .isNotEmpty()) return false
        val from = row["id"] as Long
        val due = date.toString().takeIf { row["dueDate"] != null }
        val end = date.plus(row.spanDays(), DateTimeUnit.DAY).toString().takeIf { due != null && row["endDate"] != null }
        execute("""INSERT INTO todo_items (title, dueDate, endDate, startTime, endTime, location, notes, isPinned, flag,
            groupId, reminderMode, reminderOffsetMinutes, reminderDayOffset, reminderTime, reminderPersistent,
            reminderStrong, creationDateTime, isCompleted, repeatRuleId, seriesId, occurrenceDate, generatedFromTodoId)
            SELECT title, ?, ?, startTime, endTime, location, notes, isPinned, flag, groupId, reminderMode,
            reminderOffsetMinutes, reminderDayOffset, reminderTime, reminderPersistent, reminderStrong, ?, 0,
            repeatRuleId, seriesId, ?, ? FROM todo_items WHERE id=?""",
            listOf(due, end, now(), date.toString(), sourceId.takeUnless { retainAfterUndo }, from))
        val id = query("SELECT last_insert_rowid() AS id").single()["id"] as Long
        execute("""INSERT INTO sub_todo_items (parentId, description, isCompleted)
            SELECT ?, description, 0 FROM sub_todo_items WHERE parentId=? ORDER BY id""", listOf(id, from))
        return true
    }

    private fun Map<String, Any?>.spanDays(): Int {
        val start = (this["dueDate"] as? String)?.agendaDate() ?: return 0
        val end = (this["endDate"] as? String)?.agendaDate() ?: return 0
        return start.daysUntil(end).coerceAtLeast(0)
    }

    private fun Boolean.sqlValue() = if (this) 1L else 0L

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

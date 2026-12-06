package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.sqlite.SQLiteConnection
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal fun agendaLocalTimestamp() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).toString()

internal suspend fun SyncSqlConnection.liveTodo(id: Long) =
    query("SELECT * FROM todo_items WHERE id=? AND deletedAt IS NULL", listOf(id)).singleOrNull()

internal suspend fun SyncSqlConnection.rule(id: String?) = id?.let {
    query("SELECT * FROM repeat_rules WHERE id=?", listOf(it)).firstOrNull()?.agendaRule()
}

internal suspend fun SyncSqlConnection.preserveSeriesTemplate(
    row: Map<String, Any?>, series: String, rule: AgendaRecurrence
) {
    val anotherTemplate = query("""SELECT id FROM todo_items WHERE repeatRuleId=? AND id<>?
        AND deletedAt IS NULL AND occurrenceEditedAt IS NULL LIMIT 1""", listOf(row["repeatRuleId"], row["id"]))
    if (anotherTemplate.isNotEmpty()) return
    val date = ((row["occurrenceDate"] ?: row["dueDate"]) as? String)?.agendaDate() ?: return
    val count = query("SELECT count(*) AS n FROM todo_items WHERE seriesId=?", listOf(series)).single()["n"] as Long
    val next = rule.copy(createsNextOnCompletion = true).nextAfterCompletion(date, count.toInt()) ?: return
    copyOccurrence(row, next, retainAfterUndo = true)
}

internal suspend fun SyncSqlConnection.copyOccurrence(
    row: Map<String, Any?>, date: LocalDate, retainAfterUndo: Boolean = false,
    sourceId: Long? = null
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
        listOf(due, end, agendaLocalTimestamp(), date.toString(), (sourceId ?: from).takeUnless { retainAfterUndo }, from))
    val id = query("SELECT last_insert_rowid() AS id").single()["id"] as Long
    execute("""INSERT INTO sub_todo_items (parentId, description, isCompleted)
        SELECT ?, description, 0 FROM sub_todo_items WHERE parentId=? ORDER BY id""", listOf(id, from))
    return true
}

internal fun Map<String, Any?>.spanDays(): Int {
    val start = (this["dueDate"] as? String)?.agendaDate() ?: return 0
    val end = (this["endDate"] as? String)?.agendaDate() ?: return 0
    return start.daysUntil(end).coerceAtLeast(0)
}

internal fun Boolean.sqlValue() = if (this) 1L else 0L

internal class AgendaSqlConnection(private val db: SQLiteConnection) : SyncSqlConnection {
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

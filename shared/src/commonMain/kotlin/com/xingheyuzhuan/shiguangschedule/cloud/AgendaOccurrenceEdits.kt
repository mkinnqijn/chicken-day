package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import kotlinx.datetime.LocalDate

internal suspend fun SyncSqlConnection.setAgendaPinned(id: Long, pinned: Boolean, editedAt: String) {
    val value = if (pinned) 1L else 0L
    execute("""UPDATE todo_items SET isPinned=?,
        occurrenceEditedAt=CASE WHEN generatedFromTodoId IS NOT NULL
            THEN COALESCE(occurrenceEditedAt, ?) ELSE occurrenceEditedAt END
        WHERE id=? AND deletedAt IS NULL AND isPinned<>?""", listOf(value, editedAt, id, value))
}

internal suspend fun SyncSqlConnection.setAgendaFlag(id: Long, flag: Long, editedAt: String) {
    execute("""UPDATE todo_items SET flag=?,
        occurrenceEditedAt=CASE WHEN generatedFromTodoId IS NOT NULL
            THEN COALESCE(occurrenceEditedAt, ?) ELSE occurrenceEditedAt END
        WHERE id=? AND deletedAt IS NULL AND flag<>?""", listOf(flag, editedAt, id, flag))
}

/** A restored occurrence may have later siblings still in the trash. Keep those slots reserved. */
internal suspend fun SyncSqlConnection.nextLiveAgendaSlot(
    rule: AgendaRecurrence, date: LocalDate, count: Int, series: String
): LocalDate? {
    var cursor = date
    while (true) {
        val next = rule.nextAfterCompletion(cursor, count)?.takeIf { it > cursor } ?: return null
        val slot = query("SELECT deletedAt FROM todo_items WHERE seriesId=? AND occurrenceDate=?",
            listOf(series, next.toString())).firstOrNull() ?: return next
        if (slot["deletedAt"] == null) return null
        cursor = next
    }
}

internal suspend fun SyncSqlConnection.purgeTrashedAgendaItem(id: Long) {
    val row = query("SELECT repeatRuleId FROM todo_items WHERE id=? AND deletedAt IS NOT NULL",
        listOf(id)).firstOrNull() ?: return
    execute("DELETE FROM todo_items WHERE id=? AND deletedAt IS NOT NULL", listOf(id))
    val rule = row["repeatRuleId"] ?: return
    execute("""DELETE FROM repeat_rules WHERE id=?
        AND NOT EXISTS (SELECT 1 FROM todo_items WHERE repeatRuleId=?)""", listOf(rule, rule))
}

/** Run both writes in the store's transaction. A real change, even an uncheck, is user work. */
internal suspend fun SyncSqlConnection.setAgendaChildCompleted(childId: Long, completed: Boolean, editedAt: String) {
    val state = if (completed) 1L else 0L
    execute("""UPDATE todo_items SET occurrenceEditedAt=?
        WHERE id=(SELECT parentId FROM sub_todo_items WHERE id=? AND isCompleted<>?)
        AND generatedFromTodoId IS NOT NULL AND deletedAt IS NULL AND occurrenceEditedAt IS NULL""",
        listOf(editedAt, childId, state))
    execute("""UPDATE sub_todo_items SET isCompleted=? WHERE id=? AND isCompleted<>?
        AND EXISTS (SELECT 1 FROM todo_items WHERE id=sub_todo_items.parentId AND deletedAt IS NULL)""",
        listOf(state, childId, state))
}

internal suspend fun SyncSqlConnection.discardUntouchedNextOccurrence(sourceId: Long) {
    // Older app versions could save a checked child without setting occurrenceEditedAt.
    // Pick the same candidate first: do not skip an edited occurrence and delete a later one.
    execute("""DELETE FROM todo_items WHERE id=(SELECT id FROM todo_items WHERE generatedFromTodoId=?
        AND deletedAt IS NULL ORDER BY occurrenceDate, id LIMIT 1)
        AND isCompleted=0 AND occurrenceEditedAt IS NULL
        AND isPinned=(SELECT isPinned FROM todo_items WHERE id=?)
        AND flag=(SELECT flag FROM todo_items WHERE id=?)
        AND NOT EXISTS (SELECT 1 FROM sub_todo_items WHERE parentId=todo_items.id AND isCompleted<>0)""",
        listOf(sourceId, sourceId, sourceId))
}

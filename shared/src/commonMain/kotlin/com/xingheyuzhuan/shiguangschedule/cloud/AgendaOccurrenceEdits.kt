package com.xingheyuzhuan.shiguangschedule.cloud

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
        AND NOT EXISTS (SELECT 1 FROM sub_todo_items WHERE parentId=todo_items.id AND isCompleted<>0)""",
        listOf(sourceId))
}

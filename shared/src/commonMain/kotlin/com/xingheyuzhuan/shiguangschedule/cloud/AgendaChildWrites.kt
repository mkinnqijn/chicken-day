package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaChildEdits

/** Called only inside the same transaction as the parent write. */
internal suspend fun SyncSqlConnection.writeAgendaChildren(parent: Long, edits: AgendaChildEdits, now: String) {
    val changed = edits.text.keys.filterNotNull().toSet() + edits.checked.keys + edits.promoted
    if (changed.isNotEmpty()) {
        val current = query("SELECT id, description, isCompleted FROM sub_todo_items WHERE parentId=?", listOf(parent))
            .associateBy { it["id"] as Long }
        for (id in changed) {
            val row = current[id]
            val name = if (id in edits.text) edits.text[id]?.singleOrNull().orEmpty().trim()
                else (row?.get("description") as? String).orEmpty()
            val removing = id in edits.text && name.isEmpty() && id !in edits.promoted
            if (removing) {
                execute("DELETE FROM sub_todo_items WHERE id=? AND parentId=?", listOf(id, parent))
                continue // Removing an already removed child is harmless.
            }
            require(row != null && name.isNotBlank()) { "Missing child or title" }
            if (id in edits.promoted) {
                val done = edits.checked[id] ?: (row["isCompleted"] == 1L)
                execute("""INSERT INTO todo_items (title, creationDateTime, isCompleted, completedDateTime,
                    isPinned, flag, location, notes, reminderPersistent, reminderStrong)
                    VALUES (?, ?, ?, ?, 0, 0, '', '', 0, 0)""",
                    listOf(name, now, if (done) 1L else 0L, now.takeIf { done }))
                execute("DELETE FROM sub_todo_items WHERE id=? AND parentId=?", listOf(id, parent))
            } else {
                if (id in edits.text) execute("UPDATE sub_todo_items SET description=? WHERE id=? AND parentId=?",
                    listOf(name, id, parent))
                edits.checked[id]?.let { setAgendaChildCompleted(id, it, now) }
            }
        }
    }
    edits.additions.forEach {
        execute("INSERT INTO sub_todo_items (parentId, description, isCompleted) VALUES (?, ?, 0)", listOf(parent, it))
    }
}

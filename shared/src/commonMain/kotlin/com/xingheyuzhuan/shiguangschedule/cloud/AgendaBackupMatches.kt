package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

internal data class AgendaBackupMatches(
    val tasks: MutableMap<Long, Long> = mutableMapOf(),
    val rules: MutableMap<String, String> = mutableMapOf(),
    val series: MutableMap<String, String> = mutableMapOf(),
    val restoreSlots: MutableSet<Long> = mutableSetOf()
) {
    val duplicateCount get() = tasks.size - restoreSlots.size
}

private typealias BackupRow = Map<String, Any?>

private fun List<BackupRow>.childSignatures() = groupBy { it["parentId"] as? Long }
    .mapValues { (_, children) -> children.groupingBy { it["description"] to (it["isCompleted"] == 1L) }.eachCount() }

private val fingerprintColumns = todoSyncTables.single { it.name == "todo_items" }.columns -
    setOf("id", "groupId", "generatedFromTodoId")

// Android omits defaults in older v8 backups and writes 08:30 as 08:30:00.
// Compare persisted content, not a device-local group ID or a serialized spelling.
private fun BackupRow.fingerprint(groupNames: Map<Any?, String?>): List<Any?> = buildList {
    add(groupNames[this@fingerprint["groupId"]])
    for (key in fingerprintColumns) {
        val value = this@fingerprint[key]
        add(when (key) {
            "flag", "isCompleted", "isPinned", "reminderPersistent", "reminderStrong" -> value ?: 0L
            "notes", "location" -> value ?: ""
            "startTime", "endTime", "reminderTime" ->
                (value as? String)?.let { runCatching { LocalTime.parse(it) }.getOrDefault(it) }
            "creationDateTime", "completedDateTime", "deletedAt", "occurrenceEditedAt" ->
                (value as? String)?.let { runCatching { LocalDateTime.parse(it) }.getOrDefault(it) }
            else -> value
        })
    }
}

/** Shared by preview and transactional restore on both native agenda stores. */
internal suspend fun matchAgendaBackup(
    sql: SyncSqlConnection,
    groups: List<BackupRow>,
    rules: List<BackupRow>,
    tasks: List<BackupRow>,
    children: List<BackupRow>,
    recurrence: (BackupRow) -> AgendaRecurrence?
): AgendaBackupMatches {
    val matches = AgendaBackupMatches()
    val localRules = sql.query("SELECT * FROM repeat_rules").associateBy { it["id"] }
    for (rule in rules) {
        val series = rule["seriesId"] as? String ?: continue
        val id = rule["id"] as? String ?: continue
        val local = localRules[id] ?: continue
        if (local["seriesId"] == series && recurrence(mapOf("createNextOnCompletion" to 1L) + rule) == recurrence(local)) {
            matches.series[series] = series
            matches.rules[id] = id
        }
    }
    val sourceGroups = groups.associate { it["id"] to (it["name"] as? String)?.trim() }
    val localGroups = sql.query("SELECT id,name FROM todo_groups").associate { it["id"] to it["name"] as? String }
    val sourceChildren = children.childSignatures()
    val localChildren = sql.query("SELECT parentId,description,isCompleted FROM sub_todo_items").childSignatures()
    val localTodos = sql.query("SELECT * FROM todo_items ORDER BY id")
    val slots = localTodos.filter { it["seriesId"] != null && it["occurrenceDate"] != null }
        .associateBy { it["seriesId"] to it["occurrenceDate"] }
    val ordinary = localTodos.filter { it["seriesId"] == null || it["occurrenceDate"] == null }
        .groupBy { it.fingerprint(localGroups) to localChildren[it["id"]].orEmpty() }
        .mapValues { (_, rows) -> ArrayDeque(rows) }
    for (task in tasks) {
        val id = task.getValue("id") as Long
        val series = task["seriesId"] as? String
        val local = if (series != null && task["occurrenceDate"] != null) {
            // A matched series owns each dated slot even after a local edit. A live backup
            // can restore that slot from trash, but a trashed backup must never hide live data.
            val mapped = matches.series[series] ?: continue
            slots[mapped to task["occurrenceDate"]]
        } else {
            if (series != null && series !in matches.series) continue
            ordinary[task.fingerprint(sourceGroups) to sourceChildren[id].orEmpty()]?.removeFirstOrNull()
        } ?: continue
        val localId = local.getValue("id") as Long
        matches.tasks[id] = localId
        if (task["deletedAt"] == null && local["deletedAt"] != null) matches.restoreSlots += localId
    }
    return matches
}

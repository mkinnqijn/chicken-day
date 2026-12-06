package com.xingheyuzhuan.shiguangschedule.cloud

import kotlin.uuid.Uuid

internal data class AgendaBackupPreview(
    val titles: List<String>,
    val todoCount: Int,
    val duplicateCount: Int,
    val groupCount: Int,
    val childCount: Int,
    val ruleCount: Int
)

internal class IosAgendaBackup(private val store: IosTodoStore) {
    suspend fun export(): ByteArray = store.transaction { it.exportAgendaBackup() }

    suspend fun preview(bytes: ByteArray): AgendaBackupPreview {
        val payload = parseAgendaBackup(bytes)
        val duplicates = store.transaction { database -> matchDuplicates(database, payload).tasks.size }
        return AgendaBackupPreview(payload.tasks.take(12).map { it.getValue("title") as String }, payload.tasks.size,
            duplicates, payload.groups.size, payload.children.size, payload.rules.size)
    }

    suspend fun restore(bytes: ByteArray, skipDuplicates: Boolean = true): Int {
        val payload = parseAgendaBackup(bytes)
        val (groups, rules, tasks, children) = payload
        val inserted = store.transaction { database ->
            val matches = if (skipDuplicates) matchDuplicates(database, payload) else DuplicateMatches()
            val mappedGroups = mutableMapOf<Long, Long>()
            for (group in groups) {
                val name = requireNotNull(group["name"] as? String).trim()
                require(name.isNotEmpty())
                val existing = database.query("SELECT id FROM todo_groups WHERE name=?", listOf(name)).firstOrNull()
                mappedGroups[group.longId()] = (existing?.get("id") as? Long) ?: database.insertAgendaBackupRow("todo_groups", mapOf(
                    "name" to name, "color" to (group["color"] ?: 0L), "sortOrder" to (group["sortOrder"] ?: 0L)
                ))
            }

            val rulesById = rules.associateBy { requireNotNull(it["id"] as? String) }
            val (mappedTasks, newRuleIds, newSeriesIds) = matches
            val newTasks = mutableSetOf<Long>()
            val parents = mutableMapOf<Long, Long>()
            for (row in tasks) {
                val original = row.longId()
                if (original in mappedTasks) continue
                val rule = (row["repeatRuleId"] as? String)?.let(rulesById::get)
                val attachedRule = rule?.let {
                    val old = it["id"] as String
                    val oldSeries = requireNotNull(it["seriesId"] as? String)
                    val series = newSeriesIds.getOrPut(oldSeries) { Uuid.random().toString() }
                    val id = newRuleIds[old] ?: Uuid.random().toString().also { id ->
                        val fields = mapOf("interval" to 1L, "createNextOnCompletion" to 1L) +
                            it + mapOf("id" to id, "seriesId" to series)
                        requireNotNull(fields.agendaRule())
                        database.insertAgendaBackupRow("repeat_rules", fields)
                        newRuleIds[old] = id
                    }
                    id to series
                }
                val series = attachedRule?.second ?: (row["seriesId"] as? String)
                    ?.takeIf { row["occurrenceDate"] is String }
                    ?.let { oldSeries -> newSeriesIds.getOrPut(oldSeries) { Uuid.random().toString() } }
                val newId = database.insertAgendaBackupRow("todo_items", row - "id" + mapOf(
                    "isCompleted" to (row["isCompleted"] ?: 0L), "isPinned" to (row["isPinned"] ?: 0L),
                    "flag" to (row["flag"] ?: 0L), "notes" to (row["notes"] ?: ""), "location" to (row["location"] ?: ""),
                    "groupId" to (row["groupId"] as? Long)?.let(mappedGroups::get), "repeatRuleId" to attachedRule?.first,
                    "seriesId" to series, "occurrenceDate" to row["occurrenceDate"].takeIf { series != null },
                    "generatedFromTodoId" to null, "reminderPersistent" to (row["reminderPersistent"] ?: 0L),
                    "reminderStrong" to (row["reminderStrong"] ?: 0L)
                ))
                mappedTasks[original] = newId
                newTasks.add(original)
                (row["generatedFromTodoId"] as? Long)?.let { parents[newId] = it }
            }
            for ((task, oldParent) in parents) {
                mappedTasks[oldParent]?.let {
                    database.execute("UPDATE todo_items SET generatedFromTodoId=? WHERE id=?", listOf(it, task))
                }
            }
            for (child in children) {
                val old = child["parentId"] as? Long ?: continue
                if (old !in newTasks) continue
                database.insertAgendaBackupRow("sub_todo_items", mapOf("parentId" to mappedTasks[old],
                    "description" to (child["description"] ?: ""), "isCompleted" to (child["isCompleted"] ?: 0L)))
            }
            newTasks.size
        }
        store.refresh()
        return inserted
    }

    private data class DuplicateMatches(
        val tasks: MutableMap<Long, Long> = mutableMapOf(),
        val rules: MutableMap<String, String> = mutableMapOf(),
        val series: MutableMap<String, String> = mutableMapOf()
    )

    private suspend fun matchDuplicates(sql: SyncSqlConnection, payload: AgendaBackupRows): DuplicateMatches {
        val matches = DuplicateMatches()
        val localTodos = sql.query("""SELECT id,title,dueDate,endDate,creationDateTime,repeatRuleId,seriesId,occurrenceDate
            FROM todo_items ORDER BY id""")
        val candidates = localTodos.groupBy { it.fingerprint() }.mapValues { (_, rows) -> rows.toMutableList() }
        val sourceChildren = payload.children.childSignatures()
        val localChildren = sql.query("SELECT parentId,description,isCompleted FROM sub_todo_items").childSignatures()
        val claimedSeries = mutableSetOf<String>()
        val claimedRules = mutableSetOf<String>()
        val claimedTasks = mutableSetOf<Long>()
        fun compatible(source: String?, local: String?, mapped: Map<String, String>, claimed: Set<String>): Boolean =
            if (source == null || local == null) source == local
            else mapped[source]?.let { it == local } ?: (local !in claimed)

        // Match subtasks first to distinguish otherwise identical series. Consume each local
        // occurrence once, and bind all the matches for one source series to the same local series.
        for (requireSameChildren in listOf(true, false)) {
            for (row in payload.tasks) {
                val sourceId = row.longId()
                if (sourceId in matches.tasks) continue
                val bucket = candidates[row.fingerprint()] ?: continue
                val series = row["seriesId"] as? String
                val rule = row["repeatRuleId"] as? String
                val index = bucket.indexOfFirst { local ->
                    (!requireSameChildren || sourceChildren[sourceId].orEmpty() == localChildren[local.longId()].orEmpty()) &&
                        row["occurrenceDate"] == local["occurrenceDate"] &&
                        compatible(series, local["seriesId"] as? String, matches.series, claimedSeries) &&
                        compatible(rule, local["repeatRuleId"] as? String, matches.rules, claimedRules)
                }
                if (index < 0) continue
                val local = bucket.removeAt(index)
                matches.tasks[sourceId] = local.longId()
                claimedTasks += local.longId()
                if (series != null) (local["seriesId"] as? String)?.let {
                    matches.series[series] = it
                    claimedSeries += it
                }
                if (rule != null) (local["repeatRuleId"] as? String)?.let {
                    matches.rules[rule] = it
                    claimedRules += it
                }
            }
        }
        // An occurrence already in a matched series can have been edited locally.
        val localSlots = localTodos.filter { it["seriesId"] != null && it["occurrenceDate"] != null }
            .associateBy { it["seriesId"] to it["occurrenceDate"] }
        for (row in payload.tasks) {
            val sourceId = row.longId()
            if (sourceId in matches.tasks) continue
            val series = (row["seriesId"] as? String)?.let(matches.series::get) ?: continue
            val local = localSlots[series to row["occurrenceDate"]] ?: continue
            if (claimedTasks.add(local.longId())) matches.tasks[sourceId] = local.longId()
        }
        return matches
    }

    private fun List<Map<String, Any?>>.childSignatures() = groupBy { it["parentId"] as? Long }
        .mapValues { (_, children) -> children.groupingBy { it["description"] to (it["isCompleted"] == 1L) }.eachCount() }
}

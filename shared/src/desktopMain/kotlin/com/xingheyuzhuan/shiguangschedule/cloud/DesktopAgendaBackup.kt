package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal data class DesktopBackupPreview(
    val titles: List<String>, val total: Int, val duplicates: Int,
    val groups: Int, val children: Int, val rules: Int
)

internal class DesktopAgendaBackup(private val store: DesktopTodoStore) {
    suspend fun export(): ByteArray = store.transaction { database ->
        val values = sections.entries.associate { (name, table) ->
            val columns = table.columns.joinToString(",") { "`$it`" }
            name to JsonArray(database.query("SELECT $columns FROM `${table.name}` ORDER BY id").map { row ->
                JsonObject(row.mapValues { (name, value) -> when (value) {
                    null -> JsonNull
                    is Long -> if (name in booleans) JsonPrimitive(value != 0L) else JsonPrimitive(value)
                    is String -> JsonPrimitive(value)
                    else -> error("Unsupported backup column $name")
                } })
            })
        }
        syncJson.encodeToString(JsonObject(values + mapOf(
            "schemaVersion" to JsonPrimitive(8),
            "exportedAt" to JsonPrimitive(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).toString())
        ))).encodeToByteArray()
    }

    suspend fun preview(bytes: ByteArray): DesktopBackupPreview {
        val payload = parse(bytes)
        val duplicates = store.transaction { database -> matchDuplicates(database, payload).tasks.size }
        return DesktopBackupPreview(payload.tasks.take(10).map { it.getValue("title") as String }, payload.tasks.size,
            duplicates, payload.groups.size, payload.children.size, payload.rules.size)
    }

    suspend fun restore(bytes: ByteArray, skipDuplicates: Boolean = true): Int {
        val payload = parse(bytes)
        val (groups, rules, tasks, children) = payload
        val inserted = store.transaction { database ->
            val matches = if (skipDuplicates) matchDuplicates(database, payload) else DuplicateMatches()
            val mappedGroups = mutableMapOf<Long, Long>()
            for (group in groups) {
                val name = requireNotNull(group["name"] as? String).trim()
                require(name.isNotEmpty())
                val existing = database.query("SELECT id FROM todo_groups WHERE name=?", listOf(name)).firstOrNull()
                mappedGroups[group.longId()] = (existing?.get("id") as? Long) ?: database.insert("todo_groups", mapOf(
                    "name" to name, "color" to (group["color"] ?: 0L), "sortOrder" to (group["sortOrder"] ?: 0L)
                ))
            }

            val rulesById = rules.associateBy { requireNotNull(it["id"] as? String) }
            val (mappedTasks, newRuleIds, newSeriesIds) = matches
            val sourceSeries = rules.mapNotNull { it["seriesId"] as? String }.toSet()
            val localRuleIds = database.query("SELECT id,seriesId FROM repeat_rules")
            val usedSeries = localRuleIds.mapNotNullTo(mutableSetOf()) { it["seriesId"] as? String }
            val usedRules = localRuleIds.mapNotNullTo(mutableSetOf()) { it["id"] as? String }
            fun importId(source: String, used: MutableSet<String>): String {
                if (skipDuplicates && source.isNotBlank() && used.add(source)) return source
                return Uuid.random().toString().also(used::add)
            }
            val newTasks = mutableSetOf<Long>()
            val parents = mutableMapOf<Long, Long>()
            for (row in tasks) {
                val original = row.longId()
                if (original in mappedTasks) continue
                val rule = (row["repeatRuleId"] as? String)?.let(rulesById::get)
                val attachedRule = rule?.let {
                    val old = it["id"] as String
                    val oldSeries = requireNotNull(it["seriesId"] as? String)
                    val series = newSeriesIds.getOrPut(oldSeries) { importId(oldSeries, usedSeries) }
                    val id = newRuleIds[old] ?: importId(old, usedRules).also { id ->
                        val fields = mapOf("interval" to 1L, "createNextOnCompletion" to 1L) +
                            it + mapOf("id" to id, "seriesId" to series)
                        requireNotNull(fields.agendaRule())
                        database.insert("repeat_rules", fields)
                        newRuleIds[old] = id
                    }
                    id to series
                }
                val series = attachedRule?.second ?: (row["seriesId"] as? String)
                    ?.takeIf { it in sourceSeries && row["occurrenceDate"] is String }
                    ?.let { oldSeries -> newSeriesIds.getOrPut(oldSeries) { importId(oldSeries, usedSeries) } }
                val newId = database.insert("todo_items", row - "id" + mapOf(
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
                database.insert("sub_todo_items", mapOf("parentId" to mappedTasks[old],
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

    private suspend fun matchDuplicates(sql: SyncSqlConnection, payload: BackupRows): DuplicateMatches {
        val matches = DuplicateMatches()
        val localTodos = sql.query("""SELECT id,title,dueDate,endDate,creationDateTime,repeatRuleId,seriesId,occurrenceDate
            FROM todo_items ORDER BY id""")
        val sourceRules = payload.rules.associate { it["id"] to (mapOf("createNextOnCompletion" to 1L) + it).agendaRule() }
        val localRules = sql.query("SELECT * FROM repeat_rules").associate { it["id"] to it.agendaRule() }
        val candidates = localTodos.groupBy { it.fingerprint() }.mapValues { (_, rows) -> rows.toMutableList() }
        val sourceChildren = payload.children.childSignatures()
        val localChildren = sql.query("SELECT parentId,description,isCompleted FROM sub_todo_items").childSignatures()
        val claimedSeries = mutableSetOf<String>()
        val claimedRules = mutableSetOf<String>()
        val claimedTasks = mutableSetOf<Long>()
        val owners = sql.query("SELECT id,seriesId FROM repeat_rules").associate { it["id"] to it["seriesId"] }
        for (row in payload.rules) {
            val series = row["seriesId"] as? String ?: continue
            val rule = row["id"] as? String ?: continue
            if (owners[rule] == series) {
                matches.series[series] = series
                matches.rules[rule] = rule
                claimedSeries += series
                claimedRules += rule
            }
        }
        fun compatible(source: String?, local: String?, mapped: Map<String, String>, claimed: Set<String>): Boolean =
            if (source == null || local == null) source == local
            else mapped[source] == local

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
                    (sourceChildren[sourceId].orEmpty() == localChildren[local.longId()].orEmpty() ||
                        (!requireSameChildren && series != null && matches.series[series] == local["seriesId"])) &&
                        row["occurrenceDate"] == local["occurrenceDate"] &&
                        compatible(series, local["seriesId"] as? String, matches.series, claimedSeries) &&
                        sourceRules[rule] == localRules[local["repeatRuleId"]] &&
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

    private data class BackupRows(
        val groups: List<Map<String, Any?>>, val rules: List<Map<String, Any?>>,
        val tasks: List<Map<String, Any?>>, val children: List<Map<String, Any?>>
    )

    private fun parse(bytes: ByteArray): BackupRows {
        require(bytes.size <= 32 * 1024 * 1024)
        val root = syncJson.parseToJsonElement(bytes.decodeToString()).jsonObject
        val version = (root["schemaVersion"] as? JsonPrimitive)?.longOrNull ?: 1
        require(version in 1L..8L && root["todos"] is JsonArray)
        val groups = root.rows("groups")
        val rules = root.rows("repeatRules")
        val tasks = root.rows("todos")
        val children = root.rows("subTodos")
        require(tasks.all { !(it["title"] as? String).isNullOrBlank() && it["creationDateTime"] is String })
        require(tasks.map { it.longId() }.distinct().size == tasks.size)
        return BackupRows(groups, rules, tasks, children)
    }

    private fun JsonObject.rows(key: String): List<Map<String, Any?>> =
        (this[key] as? JsonArray).orEmpty().map { element ->
            val allowed = sections.getValue(key).columns
            element.jsonObject.filterKeys { it in allowed }.mapValues { (column, value) ->
                val primitive = value as? JsonPrimitive ?: error("Invalid backup field")
                when {
                    primitive is JsonNull -> null
                    column in booleans -> (requireNotNull(primitive.booleanOrNull)).let { if (it) 1L else 0L }
                    primitive.isString -> primitive.content
                    else -> requireNotNull(primitive.longOrNull)
                }
            }
        }

    private suspend fun SyncSqlConnection.insert(kind: String, fields: Map<String, Any?>): Long {
        val columns = todoSyncTables.single { it.name == kind }.columns.filter(fields::containsKey)
        require(columns.isNotEmpty())
        execute("INSERT INTO `$kind` (${columns.joinToString(",") { "`$it`" }}) " +
            "VALUES (${columns.joinToString(",") { "?" }})", columns.map(fields::get))
        return query("SELECT last_insert_rowid() AS id").single()["id"] as Long
    }

    private fun Map<String, Any?>.longId() = getValue("id") as Long

    private fun Map<String, Any?>.fingerprint() =
        listOf(this["title"], this["dueDate"], this["endDate"], this["creationDateTime"])

    private companion object {
        val sections = mapOf("todos" to "todo_items", "subTodos" to "sub_todo_items",
            "repeatRules" to "repeat_rules", "groups" to "todo_groups")
            .mapValues { (_, name) -> todoSyncTables.single { it.name == name } }
        val booleans = setOf("isCompleted", "isPinned", "reminderPersistent", "reminderStrong", "createNextOnCompletion")
    }
}

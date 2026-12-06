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

internal data class AgendaBackupPreview(
    val titles: List<String>,
    val todoCount: Int,
    val duplicateCount: Int,
    val groupCount: Int,
    val childCount: Int,
    val ruleCount: Int
)

internal class IosAgendaBackup(private val store: IosTodoStore) {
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

    suspend fun preview(bytes: ByteArray): AgendaBackupPreview {
        val payload = parse(bytes)
        val known = store.transaction { database ->
            database.query("SELECT title,dueDate,endDate,creationDateTime FROM todo_items")
                .mapTo(mutableSetOf()) { it.fingerprint() }
        }
        val duplicates = payload.tasks.count { !known.add(it.fingerprint()) }
        return AgendaBackupPreview(payload.tasks.take(12).map { it.getValue("title") as String }, payload.tasks.size,
            duplicates, payload.groups.size, payload.children.size, payload.rules.size)
    }

    suspend fun restore(bytes: ByteArray, skipDuplicates: Boolean = true): Int {
        val (groups, rules, tasks, children) = parse(bytes)
        val inserted = store.transaction { database ->
            val existingTodos = database.query("SELECT id,title,dueDate,endDate,creationDateTime,repeatRuleId,seriesId FROM todo_items")
            val known = existingTodos.associateBy { it.fingerprint() }.toMutableMap()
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
            val sourceSeries = rules.mapNotNull { it["seriesId"] as? String }.toSet()
            val newRuleIds = mutableMapOf<String, String>()
            val newSeriesIds = mutableMapOf<String, String>()
            val mappedTasks = mutableMapOf<Long, Long>()
            val newTasks = mutableSetOf<Long>()
            val parents = mutableMapOf<Long, Long>()
            if (skipDuplicates) {
                for (row in tasks) {
                    val previous = known[row.fingerprint()] ?: continue
                    val previousSeries = previous["seriesId"] as? String ?: continue
                    val oldSeries = (row["seriesId"] as? String)?.takeIf(sourceSeries::contains) ?: continue
                    newSeriesIds.getOrPut(oldSeries) { previousSeries }
                    val oldRule = (row["repeatRuleId"] as? String)?.takeIf(rulesById::containsKey) ?: continue
                    val existingRule = previous["repeatRuleId"] as? String ?: continue
                    newRuleIds.getOrPut(oldRule) { existingRule }
                }
            }
            for (row in tasks) {
                val key = row.fingerprint()
                val original = row.longId()
                val duplicate = known[key].takeIf { skipDuplicates }
                if (duplicate != null) {
                    mappedTasks[original] = duplicate["id"] as Long
                    continue
                }
                val rule = (row["repeatRuleId"] as? String)?.let(rulesById::get)
                val attachedRule = rule?.let {
                    val old = it["id"] as String
                    val oldSeries = requireNotNull(it["seriesId"] as? String)
                    val series = newSeriesIds.getOrPut(oldSeries) { Uuid.random().toString() }
                    val id = newRuleIds[old] ?: Uuid.random().toString().also { id ->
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
                    ?.let { oldSeries -> newSeriesIds.getOrPut(oldSeries) { Uuid.random().toString() } }
                val newId = database.insert("todo_items", row - "id" + mapOf(
                    "isCompleted" to (row["isCompleted"] ?: 0L), "isPinned" to (row["isPinned"] ?: 0L),
                    "flag" to (row["flag"] ?: 0L), "notes" to (row["notes"] ?: ""), "location" to (row["location"] ?: ""),
                    "groupId" to (row["groupId"] as? Long)?.let(mappedGroups::get), "repeatRuleId" to attachedRule?.first,
                    "seriesId" to series, "occurrenceDate" to row["occurrenceDate"].takeIf { series != null },
                    "generatedFromTodoId" to null, "reminderPersistent" to (row["reminderPersistent"] ?: 0L),
                    "reminderStrong" to (row["reminderStrong"] ?: 0L)
                ))
                mappedTasks[original] = newId
                known[key] = mapOf("id" to newId, "repeatRuleId" to attachedRule?.first, "seriesId" to series)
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

    private data class Payload(
        val groups: List<Map<String, Any?>>,
        val rules: List<Map<String, Any?>>,
        val tasks: List<Map<String, Any?>>,
        val children: List<Map<String, Any?>>
    )

    private fun parse(bytes: ByteArray): Payload {
        require(bytes.size <= 32 * 1024 * 1024)
        val root = syncJson.parseToJsonElement(bytes.decodeToString()).jsonObject
        val version = (root["schemaVersion"] as? JsonPrimitive)?.longOrNull ?: 1
        require(version in 1L..8L && root["todos"] is JsonArray)
        val tasks = root.rows("todos")
        require(tasks.all { !((it["title"] as? String).isNullOrBlank()) && it["creationDateTime"] is String })
        require(tasks.map { it.longId() }.distinct().size == tasks.size)
        return Payload(root.rows("groups"), root.rows("repeatRules"), tasks, root.rows("subTodos"))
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

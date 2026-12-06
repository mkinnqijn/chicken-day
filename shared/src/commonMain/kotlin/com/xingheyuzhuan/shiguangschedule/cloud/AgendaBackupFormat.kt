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

internal suspend fun SyncSqlConnection.exportAgendaBackup(): ByteArray {
    val values = sections.entries.associate { (name, table) ->
        val columns = table.columns.joinToString(",") { "`$it`" }
        name to JsonArray(query("SELECT $columns FROM `${table.name}` ORDER BY id").map { row ->
            JsonObject(row.mapValues { (name, value) -> when (value) {
                null -> JsonNull
                is Long -> if (name in booleans) JsonPrimitive(value != 0L) else JsonPrimitive(value)
                is String -> JsonPrimitive(value)
                else -> error("Unsupported backup column $name")
            } })
        })
    }
    return syncJson.encodeToString(JsonObject(values + mapOf(
        "schemaVersion" to JsonPrimitive(8),
        "exportedAt" to JsonPrimitive(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).toString())
    ))).encodeToByteArray()
}

internal data class AgendaBackupRows(
    val groups: List<Map<String, Any?>>,
    val rules: List<Map<String, Any?>>,
    val tasks: List<Map<String, Any?>>,
    val children: List<Map<String, Any?>>
)

internal fun parseAgendaBackup(bytes: ByteArray): AgendaBackupRows {
    require(bytes.size <= 32 * 1024 * 1024)
    val root = syncJson.parseToJsonElement(bytes.decodeToString()).jsonObject
    val version = (root["schemaVersion"] as? JsonPrimitive)?.longOrNull ?: 1
    require(version in 1L..8L && root["todos"] is JsonArray)
    val tasks = root.rows("todos")
    require(tasks.all { !(it["title"] as? String).isNullOrBlank() && it["creationDateTime"] is String })
    require(tasks.map { it.longId() }.distinct().size == tasks.size)
    return AgendaBackupRows(root.rows("groups"), root.rows("repeatRules"), tasks, root.rows("subTodos"))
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

internal suspend fun SyncSqlConnection.insertAgendaBackupRow(kind: String, fields: Map<String, Any?>): Long {
    val columns = todoSyncTables.single { it.name == kind }.columns.filter(fields::containsKey)
    require(columns.isNotEmpty())
    execute("INSERT INTO `$kind` (${columns.joinToString(",") { "`$it`" }}) " +
        "VALUES (${columns.joinToString(",") { "?" }})", columns.map(fields::get))
    return query("SELECT last_insert_rowid() AS id").single()["id"] as Long
}

internal fun Map<String, Any?>.longId() = getValue("id") as Long

internal fun Map<String, Any?>.fingerprint() =
    listOf(this["title"], this["dueDate"], this["endDate"], this["creationDateTime"])

private val sections = mapOf("todos" to "todo_items", "subTodos" to "sub_todo_items",
    "repeatRules" to "repeat_rules", "groups" to "todo_groups")
    .mapValues { (_, name) -> todoSyncTables.single { it.name == name } }
private val booleans = setOf("isCompleted", "isPinned", "reminderPersistent", "reminderStrong", "createNextOnCompletion")

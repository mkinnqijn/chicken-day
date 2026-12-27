package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.uuid.Uuid

/** The platform adapter owns the transaction, binding and Room invalidation. */
interface SyncSql {
    suspend fun <T> transaction(block: suspend (SyncSqlConnection) -> T): T

    suspend fun <T> writeTransaction(block: suspend (SyncSqlConnection) -> T): T = transaction(block)
}

interface SyncSqlConnection {
    suspend fun query(sql: String, args: List<Any?> = emptyList()): List<Map<String, Any?>>
    suspend fun execute(sql: String, args: List<Any?> = emptyList())
}

class SqlSyncStore private constructor(private val database: SyncSql, private val tables: List<SyncTable>) {
    companion object {
        fun courses(database: SyncSql) = SqlSyncStore(database, courseSyncTables)
        fun todos(database: SyncSql) = SqlSyncStore(database, todoSyncTables)
    }

    private data class Snapshot(
        val bodies: Map<String, JsonObject>,
        val physicalIds: Map<String, Map<String, Any>>
    )

    suspend fun snapshot(): Map<String, JsonObject> = database.transaction { read(it).bodies }

    suspend fun apply(
        expected: Map<String, JsonObject>,
        changes: Map<String, JsonObject?>,
        localSeedId: String? = null
    ) {
        val relevantChanges = changes.filterKeys { key -> tables.any { it.name == key.substringBefore('/') } }
        if (relevantChanges.isEmpty()) return
        database.writeTransaction { db ->
            val current = read(db)
            val resolved = relevantChanges.mapValues { (key, body) ->
                projectedBody(expected[key], current.bodies[key], body)
            }.filter { (key, body) -> current.bodies[key] != body }.toMutableMap()

            // If a parent was removed locally while downloading, leave the child for
            // reconciliation on the next pass instead of applying an orphan.
            for (table in tables) {
                for ((key, value) in resolved.toMap()) {
                    if (key.substringBefore('/') != table.name || value == null) continue
                    val required = table.requiredParents(value)
                    val orphan = required.any { (field, kind) ->
                        val parent = "$kind/${value.getValue(field).jsonPrimitive.content}"
                        if (parent in resolved) resolved[parent] == null else parent !in current.bodies
                    }
                    if (orphan) {
                        resolved.remove(key)
                        continue
                    }
                    // Null out optional parent references whose target disappeared locally during download
                    // (e.g., time_table_combos.baseTimeTableId) so SQLite foreign keys do not abort apply().
                    val missingOptional = table.fixedParents.filterKeys { it !in required }.mapNotNull { (field, kind) ->
                        val id = value[field]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        val parent = "$kind/$id"
                        val exists = if (parent in resolved) resolved[parent] != null else parent in current.bodies
                        field.takeUnless { exists }
                    }
                    if (missingOptional.isNotEmpty()) {
                        resolved[key] = JsonObject(value + missingOptional.associateWith { JsonNull })
                    }
                }
            }

            // Only retire the hidden local seed when a real replacement arrives. Recheck
            // in the write transaction so edits made during the network request survive.
            if (localSeedId != null && "course_tables/$localSeedId" !in expected &&
                "course_tables/$localSeedId" !in changes &&
                resolved.any { (key, body) -> key.startsWith("course_tables/") && body != null }
            ) {
                val after = (current.bodies + resolved).filterValues { it != null }.mapValues { checkNotNull(it.value) }
                for (key in unusedSeedKeys(after, localSeedId)) resolved[key] = null
            }

            val physical = current.physicalIds.mapValues { it.value.toMutableMap() }.toMutableMap()

            // The graph may have grown since the plan was made. Do not let a CASCADE
            // bypass projectedBody (or a RESTRICT abort the whole transaction). Leaving
            // the parent in place tells SyncEngine to replan and archive the actual edit.
            val deleting = resolved.filterValues { it == null }.keys
            for (parent in referencedDeletes(current.bodies, resolved, deleting)) resolved.remove(parent)

            val existingRows = tables.associateWith { table ->
                resolved.filterKeys { it.substringBefore('/') == table.name }
            }
            for (table in tables.filter(SyncTable::autoId)) {
                val rows = existingRows.getValue(table).filterValues { it != null }
                val mapping = physical.getOrPut(table.name) { mutableMapOf() }
                var next = nextId(db, table.name)
                for (key in rows.keys) {
                    val id = RecordKey.decode(key).id
                    if (id !in mapping) {
                        mapping[id] = next
                        db.execute("INSERT INTO chicken_local_ids (kind, local_id, uuid) VALUES (?, ?, ?)",
                            listOf(table.name, next, id))
                        next++
                    }
                }
            }

            // Temporary values make group-name swaps and recurring occurrence reassignments safe.
            for ((key, body) in resolved) {
                val old = current.bodies[key] ?: continue
                val item = RecordKey.decode(key)
                val id = physical[item.kind]?.get(item.id) ?: continue
                if (item.kind == "todo_groups" && body?.get("name") != old["name"]) {
                    db.execute("UPDATE todo_groups SET name = ? WHERE id = ?",
                        listOf("chicken-sync-${Uuid.random()}", id))
                }
                if (item.kind == "todo_items" && (body?.get("seriesId") != old["seriesId"] ||
                        body?.get("occurrenceDate") != old["occurrenceDate"])) {
                    db.execute("UPDATE todo_items SET occurrenceDate = NULL WHERE id = ?", listOf(id))
                }
            }

            for (table in tables) {
                for ((key, value) in existingRows.getValue(table)) {
                    if (value == null) continue
                    val arguments = materialize(table, key, value, physical)
                    val columns = table.columns.joinToString { "`$it`" }
                    val placeholders = table.columns.joinToString { "?" }
                    val primary = table.primaryKey.joinToString { "`$it`" }
                    val updates = (table.columns - table.primaryKey.toSet()).joinToString { "`$it` = excluded.`$it`" }
                    val onConflict = if (updates.isEmpty()) "DO NOTHING" else "DO UPDATE SET $updates"
                    db.execute("INSERT INTO `${table.name}` ($columns) VALUES ($placeholders) " +
                        "ON CONFLICT ($primary) $onConflict", arguments)
                }
            }
            for (table in tables.asReversed()) {
                for ((key, value) in existingRows.getValue(table)) {
                    if (value != null) continue
                    val before = current.bodies.getValue(key)
                    val arguments = materialize(table, key, before, physical)
                    val where = table.primaryKey.joinToString(" AND ") { "`$it` = ?" }
                    db.execute("DELETE FROM `${table.name}` WHERE $where",
                        table.primaryKey.map { arguments[table.columns.indexOf(it)] })
                }
            }
        }
    }

    private suspend fun nextId(db: SyncSqlConnection, table: String): Long {
        return (db.query("SELECT MAX(n) AS n FROM (SELECT max(id) AS n FROM `$table` UNION ALL " +
            "SELECT seq FROM sqlite_sequence WHERE name = ? UNION ALL " +
            "SELECT max(local_id) FROM chicken_local_ids WHERE kind = ?)", listOf(table, table))
            .single()["n"] as? Long ?: 0L) + 1
    }

    private suspend fun read(db: SyncSqlConnection): Snapshot {
        val rows = tables.associateWith { table ->
            db.query("SELECT ${table.columns.joinToString { "`$it`" }} FROM `${table.name}`")
        }
        val localToCloud = mutableMapOf<String, Map<Any, String>>()
        if (tables.any(SyncTable::autoId)) {
            db.execute("CREATE TABLE IF NOT EXISTS chicken_local_ids (kind TEXT NOT NULL, local_id INTEGER NOT NULL, " +
                "uuid TEXT NOT NULL, PRIMARY KEY (kind, local_id), UNIQUE (kind, uuid))")
            val saved = db.query("SELECT kind, local_id, uuid FROM chicken_local_ids").groupBy { it["kind"] }
            val newOccurrences = mutableSetOf<Any>()
            for (table in tables.filter(SyncTable::autoId)) {
                val stable = saved[table.name].orEmpty().associate {
                    it.getValue("local_id")!! to it.getValue("uuid") as String
                }.toMutableMap()
                val owner = stable.entries.associate { (id, uuid) -> uuid to id }.toMutableMap()
                val items = rows.getValue(table)
                val live = items.mapTo(mutableSetOf()) { it.getValue("id")!! }
                val siblingCount = mutableMapOf<Pair<String, String>, Int>()
                val ordered = if (table.name == "sub_todo_items") items.sortedBy { it["id"] as Long } else items
                for (row in ordered) {
                    val id = row.getValue("id")!!
                    if (id in stable) continue
                    val series = row["seriesId"] as? String
                    val occurrence = row["occurrenceDate"] as? String
                    val parent = row["parentId"]
                    val seed = when {
                        series != null && occurrence != null -> {
                            newOccurrences.add(id)
                            syncUuid("todo-occurrence", series, occurrence)
                        }
                        table.name == "sub_todo_items" && parent != null && parent in newOccurrences -> {
                            // Only the initial children of a new occurrence are synthesized on
                            // both devices. Keep intentional duplicate labels and all later edits.
                            val parentUuid = localToCloud.getValue("todo_items").getValue(parent)
                            val label = row.getValue("description") as String
                            val key = parentUuid to label
                            val position = siblingCount[key] ?: 0
                            siblingCount[key] = position + 1
                            syncUuid("todo-occurrence-child", parentUuid, label, position.toString())
                        }
                        else -> Uuid.random().toString()
                    }
                    // A shifted series may still own the UUID of a now-free date. Never
                    // steal a live row's mapping (or emit a null identity for that row).
                    var candidate = seed
                    var collision = 0
                    while (owner[candidate] in live) {
                        candidate = syncUuid("occupied-occurrence", seed, (++collision).toString())
                    }
                    owner.remove(candidate)?.let { oldId ->
                        db.execute("DELETE FROM chicken_local_ids WHERE kind = ? AND local_id = ?",
                            listOf(table.name, oldId))
                        stable.remove(oldId)
                    }
                    db.execute("INSERT INTO chicken_local_ids (kind, local_id, uuid) VALUES (?, ?, ?)",
                        listOf(table.name, id, candidate))
                    stable[id] = candidate
                    owner[candidate] = id
                }
                localToCloud[table.name] = stable
            }
        }
        for (table in tables.filter { it.primaryKey == listOf("id") && !it.autoId }) {
            localToCloud[table.name] = rows.getValue(table).associate { row ->
                val id = row.getValue("id") as String
                id to syncUuid(table.name, id)
            }
        }
        val bodies = mutableMapOf<String, JsonObject>()
        for ((table, entries) in rows) {
            for (row in entries) {
                val body = JsonObject(row.mapValues { (column, value) ->
                    val ref = referenceTable(table, column, row["targetType"] as? String)
                    val mapped = when {
                        value == null -> null
                        column == "id" -> localToCloud.getValue(table.name).getValue(value)
                        ref == null -> value
                        value is String -> localToCloud[ref]?.get(value) ?: syncUuid(ref, value)
                        else -> localToCloud[ref]?.get(value)
                    }
                    when (mapped) {
                        null -> JsonNull
                        is Number -> JsonPrimitive(mapped)
                        else -> JsonPrimitive(mapped.toString())
                    }
                })
                val id = syncUuid(table.name, *table.primaryKey.map { body.getValue(it).jsonPrimitive.content }.toTypedArray())
                bodies[RecordKey(table.name, id).encoded] = body
            }
        }
        return Snapshot(bodies, localToCloud.mapValues { (_, mapping) ->
            mapping.entries.associate { it.value to it.key }
        })
    }

    private fun materialize(table: SyncTable, key: String, body: JsonObject,
                            physical: Map<String, Map<String, Any>>): List<Any?> {
        require(body.keys == table.columns.toSet()) { "Unsupported ${table.name} record" }
        val wireId = syncUuid(table.name, *table.primaryKey.map { body.getValue(it).jsonPrimitive.content }.toTypedArray())
        require(wireId == RecordKey.decode(key).id) { "Mismatched ${table.name} identity" }
        return table.columns.map { column ->
            val value = body.getValue(column).jsonPrimitive
            val reference = referenceTable(table, column, body["targetType"]?.jsonPrimitive?.contentOrNull)
            when {
                value is JsonNull -> null
                column == "id" -> physical[table.name]?.get(value.content) ?: value.content
                reference != null -> physical[reference]?.get(value.content)
                    ?: value.content.takeUnless { reference in todoSyncTables.filter(SyncTable::autoId).map(SyncTable::name) }
                value.isString -> value.content
                else -> value.long
            }
        }
    }

    private fun referenceTable(table: SyncTable, column: String, targetType: String?): String? =
        if (table.name == "course_time_bindings" && column == "targetId") {
            if (targetType == "COMBO") "time_table_combos" else "time_tables"
        } else table.references[column]
}

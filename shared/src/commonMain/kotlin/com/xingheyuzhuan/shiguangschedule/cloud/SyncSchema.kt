package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal data class SyncTable(
    val name: String,
    val columns: List<String>,
    val primaryKey: List<String>,
    val autoId: Boolean = false,
    val references: Map<String, String> = emptyMap(),
    val requiredReferences: Set<String> = emptySet()
) {
    val fixedRequiredParents = requiredReferences.associateWith { references.getValue(it) }
    // A generated task may outlive its source. Its provenance is not a live relationship.
    val fixedParents = references - "generatedFromTodoId"
}

// Wire field names are frozen independently of future Room schema revisions.
internal val courseSyncTables = listOf(
    SyncTable("course_tables",
        "id name createdAt".split(' '),
        "id".split(' ')
    ),
    SyncTable("time_tables",
        "id name createdAt defaultClassDuration defaultBreakDuration".split(' '),
        "id".split(' ')
    ),
    SyncTable("time_table_combos",
        "id name baseTimeTableId createdAt".split(' '),
        "id".split(' '),
        references = mapOf("baseTimeTableId" to "time_tables")
    ),
    SyncTable("courses",
        "id courseTableId name teacher position day startSection endSection isCustomTime customStartTime customEndTime colorInt remark widgetShortName".split(' '),
        "id".split(' '),
        references = mapOf("courseTableId" to "course_tables"),
        requiredReferences = setOf("courseTableId")
    ),
    SyncTable("course_weeks",
        "courseId weekNumber".split(' '),
        "courseId weekNumber".split(' '),
        references = mapOf("courseId" to "courses"),
        requiredReferences = setOf("courseId")
    ),
    SyncTable("time_slots",
        "timeTableId number startTime endTime alias".split(' '),
        "timeTableId number".split(' '),
        references = mapOf("timeTableId" to "time_tables"),
        requiredReferences = setOf("timeTableId")
    ),
    SyncTable("course_table_config",
        "courseTableId showWeekends semesterStartDate semesterTotalWeeks firstDayOfWeek".split(' '),
        "courseTableId".split(' '),
        references = mapOf("courseTableId" to "course_tables"),
        requiredReferences = setOf("courseTableId")
    ),
    SyncTable("course_time_bindings",
        "courseTableId targetType targetId".split(' '),
        "courseTableId".split(' '),
        references = mapOf("courseTableId" to "course_tables"),
        requiredReferences = setOf("courseTableId")
    ),
    SyncTable("time_table_combo_rules",
        "id comboId targetTimeTableId startDate endDate".split(' '),
        "id".split(' '),
        references = mapOf("comboId" to "time_table_combos", "targetTimeTableId" to "time_tables"),
        requiredReferences = setOf("comboId", "targetTimeTableId")
    ),
)

internal val todoSyncTables = listOf(
    SyncTable("todo_groups",
        "id name color sortOrder".split(' '),
        "id".split(' '),
        autoId = true
    ),
    SyncTable("repeat_rules",
        "id seriesId frequency interval weekdays monthDay monthDays months endDate maxOccurrences anchorDate createNextOnCompletion".split(' '),
        "id".split(' ')
    ),
    SyncTable("todo_items",
        "id title dueDate endDate creationDateTime isCompleted isPinned flag groupId completedDateTime deletedAt notes location startTime endTime reminderMode reminderOffsetMinutes reminderDayOffset reminderTime reminderPersistent reminderStrong repeatRuleId seriesId occurrenceDate generatedFromTodoId occurrenceEditedAt".split(' '),
        "id".split(' '),
        autoId = true,
        references = mapOf("groupId" to "todo_groups", "repeatRuleId" to "repeat_rules", "generatedFromTodoId" to "todo_items")
    ),
    SyncTable("sub_todo_items",
        "id parentId description isCompleted".split(' '),
        "id".split(' '),
        autoId = true,
        references = mapOf("parentId" to "todo_items"),
        requiredReferences = setOf("parentId")
    ),
)

internal val allSyncTables = courseSyncTables + todoSyncTables
internal val syncTableOrder = allSyncTables.mapIndexed { index, table -> table.name to index }.toMap()

// Binding.targetId is a polymorphic foreign key: unlike an ordinary Room FK, the
// database cannot enforce it for us. Apply and reconciliation must agree on it.
internal fun SyncTable.requiredParents(body: JsonObject): Map<String, String> {
    if (name != "course_time_bindings") return fixedRequiredParents
    val kind = if (body["targetType"]?.jsonPrimitive?.content == "COMBO") "time_table_combos" else "time_tables"
    return fixedRequiredParents + ("targetId" to kind)
}

private fun SyncTable.parents(body: JsonObject): Map<String, String> =
    if (name == "course_time_bindings") requiredParents(body) else fixedParents

private val syncTableByName = allSyncTables.associateBy { it.name }

/** Keep every ancestor still needed by a surviving row. A successful reparent frees the old parent. */
internal fun referencedDeletes(
    current: Map<String, JsonObject>, projected: Map<String, JsonObject?>, deleting: Set<String>
): Set<String> {
    if (deleting.isEmpty()) return emptySet()
    val held = mutableSetOf<String>()
    fun visit(key: String, row: JsonObject) {
        val table = syncTableByName[key.substringBefore('/')] ?: return
        for ((field, kind) in table.parents(row)) {
            val id = row.text(field) ?: continue
            val parent = "$kind/$id"
            if (parent in deleting && held.add(parent)) visit(parent, current.getValue(parent))
        }
    }
    for ((key, row) in current) if (key !in deleting) visit(key, projected[key] ?: row)
    return held
}

private fun JsonObject.text(field: String) = this[field]?.jsonPrimitive?.contentOrNull

/**
 * Completing a todo and undoing it can also create/delete rows on the same device.
 * Merge these side effects as a unit, not as independent user deletions.
 */
internal fun reconcileOfflineOccurrences(
    anchor: Map<String, JsonObject>, local: Map<String, JsonObject>, remote: Map<String, CloudChange>,
    target: MutableMap<String, JsonObject>, conflictKeys: Set<String>
) {
    val keepLocalChildren = mutableSetOf<String>()
    val keepRemoteChildren = mutableSetOf<String>()
    for (key in conflictKeys) {
        if (!key.startsWith("todo_items/") || key in target) continue
        val original = anchor[key] ?: continue
        val sourceKey = "todo_items/" + (original.text("generatedFromTodoId") ?: continue)
        val series = original.text("seriesId") ?: continue
        val survivor = local[key] ?: remote[key]?.body ?: continue
        val source = target[sourceKey] ?: continue
        val reopened = if (key in local) remote[sourceKey]?.body else local[sourceKey]
        // Only an automatic undo of a previously untouched generated row qualifies.
        // Explicit purges and deleted/detached series keep the usual tombstone policy.
        if (original.text("deletedAt") != null || original.text("occurrenceEditedAt") != null ||
            original.text("isCompleted") != "0" || survivor.text("deletedAt") != null ||
            survivor.text("seriesId") != series || source.text("seriesId") != series ||
            source.text("deletedAt") != null || anchor[sourceKey]?.text("isCompleted") != "1" ||
            reopened?.text("isCompleted") != "0" || reopened.text("deletedAt") != null ||
            "repeat_rules/" + (survivor.text("repeatRuleId") ?: continue) !in target) continue
        if (survivor.text("occurrenceEditedAt") == null && survivor.text("isCompleted") == "0" &&
            survivor["isPinned"] == original["isPinned"] && survivor["flag"] == original["flag"]) continue
        target[key] = survivor
        val children = if (key in local) keepLocalChildren else keepRemoteChildren
        children.add(RecordKey.decode(key).id)
    }
    if (keepLocalChildren.isNotEmpty()) for ((key, child) in local) {
        if (key.startsWith("sub_todo_items/") && child.text("parentId") in keepLocalChildren) target[key] = child
    }
    if (keepRemoteChildren.isNotEmpty()) for ((key, change) in remote) {
        val child = change.body ?: continue
        if (key.startsWith("sub_todo_items/") && child.text("parentId") in keepRemoteChildren) target[key] = child
    }

    // A device may have generated the next row before seeing a whole-series soft
    // delete. Mirror that soft delete (never a purge), preserving the rule and edits.
    val archivedLocally = mutableMapOf<String, JsonPrimitive>()
    val archivedRemotely = mutableMapOf<String, JsonPrimitive>()
    for ((key, original) in anchor) {
        if (!key.startsWith("todo_items/") || original.text("deletedAt") != null) continue
        val series = original.text("seriesId") ?: continue
        val deletedAt = target[key]?.text("deletedAt") ?: continue
        if (local[key]?.text("deletedAt") != null) archivedLocally[series] = JsonPrimitive(deletedAt)
        if (remote[key]?.body?.text("deletedAt") != null) archivedRemotely[series] = JsonPrimitive(deletedAt)
    }
    if (archivedLocally.isEmpty() && archivedRemotely.isEmpty()) return
    // A surviving original, an explicit restore or a new independent template
    // is enough to keep generating occurrences. A partial deletion must stay partial.
    for ((key, row) in target) {
        if (!key.startsWith("todo_items/") || row.text("deletedAt") != null) continue
        val series = row.text("seriesId") ?: continue
        val independent = key in anchor || row.text("generatedFromTodoId") == null
        if (independent || key in local) archivedLocally.remove(series)
        if (independent || remote[key]?.body != null) archivedRemotely.remove(series)
    }
    if (archivedLocally.isEmpty() && archivedRemotely.isEmpty()) return
    for ((key, row) in target) {
        if (!key.startsWith("todo_items/") || key in anchor || row.text("deletedAt") != null) continue
        val series = row.text("seriesId") ?: continue
        val stamp = archivedLocally[series] ?: archivedRemotely[series] ?: continue
        target[key] = JsonObject(row + ("deletedAt" to stamp))
    }
}

internal fun normalizeRelations(
    target: MutableMap<String, JsonObject>,
    conflicts: MutableMap<String, JsonObject>,
    deleted: Set<String>,
    anchor: Map<String, JsonObject> = emptyMap()
): Set<String> {
    val removedParents = deleted.toMutableSet()
    val deferred = mutableSetOf<String>()
    // Batches can arrive separately. Absence alone does not establish a deletion.
    for (table in allSyncTables) {
        for ((key, body) in target.filterKeys { it.substringBefore('/') == table.name }) {
            val required = table.requiredParents(body)
            val missing = table.parents(body).mapNotNull { (field, kind) ->
                val id = body.text(field) ?: return@mapNotNull null
                val parent = "$kind/$id"
                (field to parent).takeIf { parent !in target }
            }
            if (missing.any { (field, parent) -> field in required && parent in removedParents }) {
                target.remove(key)
                removedParents.add(key)
                conflicts.getOrPut(key) { JsonObject(mapOf("local" to body,
                    "reason" to JsonPrimitive("missing_parent"))) }
            } else if (missing.any { (_, parent) -> parent !in removedParents }) {
                target.remove(key)
                deferred.add(key)
            } else if (missing.isNotEmpty()) {
                // An optional link created concurrently with a deletion must also be
                // recoverable. A pre-existing link can simply take the normal fallback.
                if (missing.any { (field, _) -> body[field] != anchor[key]?.get(field) }) {
                    conflicts.getOrPut(key) { JsonObject(mapOf("local" to body,
                        "reason" to JsonPrimitive("missing_parent"))) }
                }
                target[key] = JsonObject(body + missing.associate { (field, _) -> field to JsonNull })
            }
        }
    }

    val groups = target.filterKeys { it.startsWith("todo_groups/") }.toSortedByKey()
    val usedNames = groups.map { it.value.getValue("name").jsonPrimitive.content }.toMutableSet()
    val seenNames = mutableSetOf<String>()
    for ((key, group) in groups) {
        val name = group.getValue("name").jsonPrimitive.content
        if (seenNames.add(name)) continue
        val suffix = RecordKey.decode(key).id
        var candidate = "$name ($suffix)"
        while (!usedNames.add(candidate)) candidate += " *"
        target[key] = JsonObject(group + ("name" to JsonPrimitive(candidate)))
        conflicts.getOrPut(key) { JsonObject(mapOf("local" to group,
            "reason" to JsonPrimitive("duplicate_group_name"))) }
    }

    val occurrences = mutableSetOf<Pair<String, String>>()
    for ((key, todo) in target.filterKeys { it.startsWith("todo_items/") }.toSortedByKey()) {
        val series = todo["seriesId"]?.jsonPrimitive?.contentOrNull ?: continue
        val date = todo["occurrenceDate"]?.jsonPrimitive?.contentOrNull ?: continue
        if (occurrences.add(series to date)) continue
        val repeatingFields = listOf("seriesId", "occurrenceDate", "repeatRuleId", "generatedFromTodoId")
        target[key] = JsonObject(todo + repeatingFields.associateWith { JsonNull })
        conflicts.getOrPut(key) { JsonObject(mapOf("local" to todo,
            "reason" to JsonPrimitive("duplicate_occurrence"))) }
    }
    return deferred
}

private fun <V> Map<String, V>.toSortedByKey() = entries.sortedBy { it.key }

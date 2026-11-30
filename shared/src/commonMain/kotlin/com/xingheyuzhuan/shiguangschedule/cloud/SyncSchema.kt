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
)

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

internal fun normalizeRelations(
    target: MutableMap<String, JsonObject>,
    conflicts: MutableMap<String, JsonObject>,
    deleted: Set<String>
): Set<String> {
    val removedParents = deleted.toMutableSet()
    val deferred = mutableSetOf<String>()
    // Batches can arrive separately. Absence alone does not establish a deletion.
    for (table in allSyncTables) {
        val nullable = when (table.name) {
            "time_table_combos" -> listOf("baseTimeTableId")
            "todo_items" -> listOf("groupId", "repeatRuleId")
            else -> emptyList()
        }
        for ((key, body) in target.filterKeys { it.substringBefore('/') == table.name }) {
            val missing = (table.requiredReferences + nullable).mapNotNull { field ->
                val id = body[field]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val parent = "${table.references.getValue(field)}/$id"
                (field to parent).takeIf { parent !in target }
            }
            if (missing.any { (field, parent) -> field in table.requiredReferences && parent in removedParents }) {
                target.remove(key)
                removedParents.add(key)
                conflicts.getOrPut(key) { JsonObject(mapOf("local" to body,
                    "reason" to JsonPrimitive("missing_parent"))) }
            } else if (missing.any { (_, parent) -> parent !in removedParents }) {
                target.remove(key)
                deferred.add(key)
            } else if (missing.isNotEmpty()) {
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

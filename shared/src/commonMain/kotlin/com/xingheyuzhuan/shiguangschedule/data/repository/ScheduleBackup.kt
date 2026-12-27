package com.xingheyuzhuan.shiguangschedule.data.repository

import com.xingheyuzhuan.shiguangschedule.cloud.syncUuid
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTimeBinding
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTimeBinding.TargetType
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableCombo
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableComboRule
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport as Wire
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid

/** A single-table share carries only its dependencies. A full backup also carries unused plans. */
internal suspend fun MainAppDatabase.exportScheduleLibrary(
    bindings: Collection<Wire.ScheduleBinding>,
    allCourseIds: Set<String>? = null
): Wire.ScheduleLibrary {
    val tableIds = mutableSetOf<String>()
    val comboIds = mutableSetOf<String>()
    if (allCourseIds != null) {
        timeTableDao().getAllPublicTimeTables().first().mapTo(tableIds) { it.id }
        timeTableComboDao().getAllCombos().first().mapTo(comboIds) { it.id }
    }
    for (binding in bindings) {
        when (TargetType.valueOf(binding.targetType)) {
            TargetType.SINGLE -> binding.targetId?.let(tableIds::add)
            TargetType.COMBO -> binding.targetId?.let(comboIds::add)
        }
    }
    val combos = comboIds.mapNotNull { id ->
        val combo = timeTableComboDao().getComboById(id) ?: return@mapNotNull null
        combo.baseTimeTableId?.let(tableIds::add)
        val rules = timeTableComboDao().getRuleListByComboId(id).sortedBy { it.startDate }.map {
            tableIds += it.targetTimeTableId
            Wire.ScheduleRule(it.id, it.targetTimeTableId, it.startDate, it.endDate)
        }
        Wire.ScheduleCombo(id, combo.name, combo.baseTimeTableId, combo.createdAt, rules)
    }
    // Full backups already contain each course table's own exclusive slots.
    val tables = (tableIds - allCourseIds.orEmpty()).mapNotNull { id ->
        val table = timeTableDao().getTimeTableById(id) ?: return@mapNotNull null
        val slots = timeSlotDao().getTimeSlotsOnceByTimeTableId(id).map {
            Wire.TimeSlotJsonModel(it.number, it.startTime, it.endTime, it.alias)
        }
        Wire.ScheduleTable(id, table.name, table.createdAt, table.defaultClassDuration, table.defaultBreakDuration, slots)
    }
    return Wire.ScheduleLibrary(tables, combos)
}

/** Run inside the caller's existing write transaction, after exclusive tables have been restored. */
internal suspend fun MainAppDatabase.restoreSchedules(
    bindings: Map<String, Wire.ScheduleBinding>,
    library: Wire.ScheduleLibrary,
    allCourseIds: Set<String> = emptySet(),
    replaceExisting: Boolean = false,
    validateSlots: (List<Wire.TimeSlotJsonModel>) -> Unit
) {
    if (replaceExisting) {
        // Full restore replaces the schedule library cleanly so modified plans are not duplicated.
        val existingCombos = timeTableComboDao().getAllCombos().first()
        for (combo in existingCombos) {
            timeTableComboDao().deleteRulesByComboId(combo.id)
            timeTableComboDao().deleteComboById(combo.id)
        }
        val existingPublic = timeTableDao().getAllPublicTimeTables().first()
        for (table in existingPublic) {
            if (table.id !in allCourseIds) {
                timeTableDao().deleteTimeTableById(table.id)
            }
        }
    }
    val tables = allCourseIds.associateWith { it }.toMutableMap()
    val combos = mutableMapOf<String, String>()
    val incomingRuleIds = mutableSetOf<String>()
    for (source in library.tables) {
        require(source.id.isNotBlank() && source.id !in tables) { "作息表编号无效或重复" }
        validateSlots(source.timeSlots)
        // Never overwrite an existing schedule in another table. A stable alternate ID
        // also keeps repeated imports of the same colliding file from making extra copies.
        var id = source.id
        var table: TimeTable
        var slots: List<TimeSlot>
        while (true) {
            table = TimeTable(id, source.name, source.createdAt, source.defaultClassDuration, source.defaultBreakDuration)
            slots = source.timeSlots.sortedBy { it.number }.map { TimeSlot(id, it.number, it.startTime, it.endTime, it.alias) }
            val current = timeTableDao().getTimeTableById(id)
            if (current == table && timeSlotDao().getTimeSlotsOnceByTimeTableId(id) == slots) break
            if (current == null && courseTableDao().getCourseTableById(id) == null) {
                check(timeTableDao().insert(table) != -1L)
                if (slots.isNotEmpty()) timeSlotDao().insertAll(slots)
                break
            }
            id = if (id == source.id) syncUuid("backup/schedule", id, Wire.json.encodeToString(source))
                else Uuid.random().toString()
        }
        tables[source.id] = id
    }
    fun tableId(sourceId: String): String = requireNotNull(tables[sourceId]) { "备份中缺少引用的作息表：$sourceId" }
    for (source in library.combos) {
        require(source.id.isNotBlank() && source.id !in combos) { "组合作息编号无效或重复" }
        val base = source.baseTimeTableId?.let(::tableId) // null: use each bound course table's own slots
        val rules = source.rules.sortedBy { it.startDate }.map { rule ->
            require(rule.id.isNotBlank() && incomingRuleIds.add(rule.id)) { "作息规则编号无效或重复" }
            require(LocalDate.parse(rule.startDate) <= LocalDate.parse(rule.endDate)) { "作息规则日期无效" }
            TimeTableComboRule(rule.id, source.id, tableId(rule.targetTimeTableId), rule.startDate, rule.endDate)
        }
        require(rules.zipWithNext().all { (left, right) -> left.endDate < right.startDate }) { "作息规则日期重叠" }
        var id = source.id
        while (true) {
            val combo = TimeTableCombo(id, source.name, base, source.createdAt)
            val current = timeTableComboDao().getComboById(id)
            if (current == null) {
                // DAO writes use REPLACE. Guard rule IDs independently of the combo ID so
                // an imported rule cannot steal an unrelated local combo's date range.
                val rows = rules.map { rule ->
                    val ruleId = if (timeTableComboDao().getRuleById(rule.id) == null) rule.id else Uuid.random().toString()
                    rule.copy(id = ruleId, comboId = id)
                }
                timeTableComboDao().insertCombo(combo)
                if (rows.isNotEmpty()) timeTableComboDao().insertRules(rows)
                break
            }
            if (current == combo) {
                val local = timeTableComboDao().getRuleListByComboId(id).sortedBy { it.startDate }
                if (local.size == rules.size && local.zip(rules).all { (a, b) ->
                    a.copy(id = b.id, comboId = b.comboId) == b
                }) break
            }
            id = if (id == source.id) syncUuid("backup/combo", id, Wire.json.encodeToString(source))
                else Uuid.random().toString()
        }
        combos[source.id] = id
    }
    for ((courseId, binding) in bindings) {
        val type = TargetType.valueOf(binding.targetType)
        val target = when (type) {
            TargetType.SINGLE -> binding.targetId?.let(::tableId) ?: courseId
            TargetType.COMBO -> requireNotNull(combos[binding.targetId]) { "备份中缺少引用的组合作息" }
        }
        courseTimeBindingDao().insertOrUpdate(CourseTimeBinding(courseId, type, target))
    }
}

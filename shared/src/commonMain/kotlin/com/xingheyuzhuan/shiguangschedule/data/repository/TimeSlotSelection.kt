package com.xingheyuzhuan.shiguangschedule.data.repository

import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableComboRule
import kotlinx.datetime.LocalDate

internal data class TimeSlotSelection(
    private val baseId: String,
    private val overrides: Map<LocalDate, String> = emptyMap()
) {
    val tableIds: List<String> = (listOf(baseId) + overrides.values).distinct()

    fun resolve(dates: Set<LocalDate>, slots: List<TimeSlot>): Map<LocalDate, List<TimeSlot>> {
        val byTable = slots.groupBy { it.timeTableId }
        val base = byTable[baseId].orEmpty()
        val aligned = tableIds.associateWith { id ->
            if (id == baseId) base else alignTimeSlots(base, byTable[id].orEmpty(), id)
        }
        return dates.associateWith { aligned.getValue(overrides[it] ?: baseId) }
    }

    companion object {
        fun forDates(baseId: String, rules: List<TimeTableComboRule>, dates: Set<LocalDate>) =
            TimeSlotSelection(baseId, buildMap {
                for (date in dates) {
                    val target = matchComboTargetTableId(rules, date)
                    if (target != null && target != baseId) put(date, target)
                }
            })
    }
}

/**
 * 节次对齐算法：以 baseSlots 结构为基准骨架，将 targetSlots 的时间配置对齐过去
 */
internal fun alignTimeSlots(
    baseSlots: List<TimeSlot>,
    targetSlots: List<TimeSlot>,
    targetTableId: String
): List<TimeSlot> {
    if (baseSlots.isEmpty()) return targetSlots
    if (targetSlots.isEmpty()) return baseSlots

    val targetMap = targetSlots.associateBy { it.number }

    return baseSlots.map { baseSlot ->
        val targetSlot = targetMap[baseSlot.number]
        if (targetSlot != null) {
            baseSlot.copy(
                startTime = targetSlot.startTime,
                endTime = targetSlot.endTime,
                alias = targetSlot.alias,
                timeTableId = targetTableId
            )
        } else {
            baseSlot
        }
    }
}

/**
 * 匹配日期对应的组合作息规则
 */
internal fun matchComboTargetTableId(
    rules: List<TimeTableComboRule>,
    targetDate: LocalDate
): String? {
    if (rules.isEmpty()) return null
    val currentDateStr = targetDate.toString()
    return rules.firstOrNull { currentDateStr in it.startDate..it.endDate }?.targetTimeTableId
}

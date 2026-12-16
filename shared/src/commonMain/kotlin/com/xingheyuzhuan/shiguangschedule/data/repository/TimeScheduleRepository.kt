package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.room3.withWriteTransaction
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTimeBinding
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTimeBinding.TargetType
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTimeBindingDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlotDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableCombo
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableComboDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableComboRule
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTableDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.core.annotation.Single
import kotlin.time.Clock

/**
 * 作息调度数据仓库
 * 负责管理课表专属作息、公共作息、组合作息以及作息绑定的组合计算逻辑
 */
@Single
class TimeScheduleRepository(
    private val database: MainAppDatabase,
    private val timeTableDao: TimeTableDao,
    private val timeSlotDao: TimeSlotDao,
    private val courseTimeBindingDao: CourseTimeBindingDao,
    private val timeTableComboDao: TimeTableComboDao
) {

    // 动态作息计算与观察

    /**
     * 实时观察指定课表在特定日期的生效节次列表
     */
    fun observeEffectiveTimeSlots(
        courseTableId: String,
        targetDate: LocalDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    ): Flow<List<TimeSlot>> = observeEffectiveTimeSlotsForDates(courseTableId, setOf(targetDate))
        .map { it.getValue(targetDate) }

    /** Select rules by calendar day, but subscribe once per window, not once per day. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observeEffectiveTimeSlotsForDates(
        courseTableId: String,
        dates: Set<LocalDate>
    ): Flow<Map<LocalDate, List<TimeSlot>>> =
        courseTimeBindingDao.observeBindingByCourseTableId(courseTableId)
            .distinctUntilChanged()
            .flatMapLatest { binding ->
                if (binding == null || binding.targetType == TargetType.SINGLE) {
                    val target = binding?.targetId ?: courseTableId
                    if (target == courseTableId) flowOf(TimeSlotSelection(courseTableId))
                    else timeTableDao.observeTimeTableById(target).map {
                        TimeSlotSelection(it?.id ?: courseTableId)
                    }
                } else {
                    combine(
                        timeTableComboDao.getComboByIdFlow(binding.targetId),
                        timeTableComboDao.getRulesByComboId(binding.targetId)
                    ) { combo, rules -> combo to rules }.flatMapLatest { (combo, rules) ->
                        val base = combo?.baseTimeTableId
                        when {
                            combo == null -> flowOf(TimeSlotSelection(courseTableId))
                            base == null || base == courseTableId ->
                                flowOf(TimeSlotSelection.forDates(courseTableId, rules, dates))
                            else -> timeTableDao.observeTimeTableById(base).map {
                                TimeSlotSelection.forDates(it?.id ?: courseTableId, rules, dates)
                            }
                        }
                    }
                }
            }
            .distinctUntilChanged()
            .flatMapLatest { selection ->
                timeSlotDao.observeTimeSlotsByTableIds(selection.tableIds).map { slots ->
                    selection.resolve(dates, slots)
                }
            }
            .distinctUntilChanged()

    /**
     * 单次获取指定课表在特定日期的生效节次列表。
     * 自定义日期规则仅替换基准作息的时间；传 null 可取得导入校验所需的基准节次。
     */
    suspend fun getEffectiveTimeSlotsOnce(
        tableId: String,
        date: LocalDate?
    ): List<TimeSlot> {
        val binding = courseTimeBindingDao.getBindingByCourseTableId(tableId)
            ?: return timeSlotDao.getTimeSlotsOnceByTimeTableId(tableId)

        if (binding.targetType == TargetType.SINGLE) {
            val target = if (binding.targetId == tableId || timeTableDao.getTimeTableById(binding.targetId) != null)
                binding.targetId else tableId
            return timeSlotDao.getTimeSlotsOnceByTimeTableId(target)
        }

        val combo = timeTableComboDao.getComboById(binding.targetId)
            ?: return timeSlotDao.getTimeSlotsOnceByTimeTableId(tableId)
        val comboBaseTableId = combo.baseTimeTableId?.takeIf {
            it == tableId || timeTableDao.getTimeTableById(it) != null
        } ?: tableId
        val comboBaseSlots = timeSlotDao.getTimeSlotsOnceByTimeTableId(comboBaseTableId)

        if (date == null) return comboBaseSlots
        val rules = timeTableComboDao.getRuleListByComboId(binding.targetId)
        val matchedTargetId = matchComboTargetTableId(rules, date)

        if (matchedTargetId == null || matchedTargetId == comboBaseTableId) {
            return comboBaseSlots
        }

        val targetSlots = timeSlotDao.getTimeSlotsOnceByTimeTableId(matchedTargetId)
        return alignTimeSlots(baseSlots = comboBaseSlots, targetSlots = targetSlots, targetTableId = matchedTargetId)
    }

    /**
     * Fires after a binding, period, or combined schedule has changed in Room.
     */
    fun observeTimeScheduleChanges(): Flow<Set<String>> =
        database.invalidationTracker.createFlow(
            "course_time_bindings", "time_tables", "time_slots", "time_table_combos", "time_table_combo_rules"
        )

    // 基础作息与节次 CRUD

    fun getTimeTableById(timeTableId: String): Flow<TimeTable?> {
        return timeTableDao.observeTimeTableById(timeTableId)
    }

    internal suspend fun getTimeTableOnce(timeTableId: String): TimeTable? =
        timeTableDao.getTimeTableById(timeTableId)

    fun getTimeSlotsByTimeTableId(timeTableId: String): Flow<List<TimeSlot>> {
        return timeSlotDao.getTimeSlotsByTimeTableId(timeTableId)
    }

    /**
     * 保存专属作息及其关联的节次列表
     */
    suspend fun saveExclusiveTimeTable(timeTable: TimeTable, timeSlots: List<TimeSlot>) {
        database.withWriteTransaction { writeExclusiveTimeTable(timeTable, timeSlots) }
    }

    internal suspend fun writeExclusiveTimeTable(timeTable: TimeTable, timeSlots: List<TimeSlot>) {
        timeTableDao.insertOrUpdate(timeTable)
        timeSlotDao.deleteTimeSlotsGreaterThan(timeTable.id, timeSlots.size)
        if (timeSlots.isNotEmpty()) {
            timeSlotDao.insertAll(timeSlots)
        }
    }

    // 课表作息绑定管理

    suspend fun getBinding(courseTableId: String): CourseTimeBinding? {
        return courseTimeBindingDao.getBindingByCourseTableId(courseTableId)
    }

    suspend fun bindCourseTableToTimeSchedule(courseTableId: String, targetType: TargetType, targetId: String) {
        val binding = CourseTimeBinding(
            courseTableId = courseTableId,
            targetType = targetType,
            targetId = targetId
        )
        courseTimeBindingDao.insertOrUpdate(binding)
    }

    // 公共作息与组合作息管理

    fun getAllPublicTimeTables(): Flow<List<TimeTable>> {
        return timeTableDao.getAllPublicTimeTables()
    }

    /**
     * 保存公共作息及其关联的节次列表
     */
    suspend fun savePublicTimeTable(timeTable: TimeTable, timeSlots: List<TimeSlot>) {
        database.withWriteTransaction {
            timeTableDao.insertOrUpdate(timeTable)
            timeSlotDao.deleteAllTimeSlotsByTimeTableId(timeTable.id)
            if (timeSlots.isNotEmpty()) {
                timeSlotDao.insertAll(timeSlots)
            }
        }
    }

    /**
     * 删除公共作息并级联解除关联关系
     */
    suspend fun deletePublicTimeTable(id: String) {
        database.withWriteTransaction {
            timeTableComboDao.clearBaseTimeTableId(id)
            timeTableComboDao.deleteRulesByTargetTimeTableId(id)
            courseTimeBindingDao.deleteByTargetId(id)
            timeSlotDao.deleteAllTimeSlotsByTimeTableId(id)
            timeTableDao.deleteTimeTableById(id)
        }
    }

    fun getAllCombos(): Flow<List<TimeTableCombo>> {
        return timeTableComboDao.getAllCombos()
    }

    fun getComboRules(comboId: String): Flow<List<TimeTableComboRule>> {
        return timeTableComboDao.getRulesByComboId(comboId)
    }

    /**
     * 保存组合作息及其替换规则
     */
    suspend fun saveTimeTableCombo(combo: TimeTableCombo, rules: List<TimeTableComboRule>) {
        database.withWriteTransaction {
            timeTableComboDao.insertCombo(combo)
            timeTableComboDao.replaceComboRules(combo.id, rules)
        }
    }

    /**
     * 删除组合作息并清除绑定的规则与绑定状态
     */
    suspend fun deleteCombo(id: String) {
        database.withWriteTransaction {
            courseTimeBindingDao.deleteByTargetId(id)
            timeTableComboDao.deleteComboById(id)
            timeTableComboDao.deleteRulesByComboId(id)
        }
    }
}

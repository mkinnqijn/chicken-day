package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.room3.withWriteTransaction
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTimeBinding
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWeek
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWeekDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlotDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTable
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.CourseConfigJsonModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.CourseTableExportModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.CourseTableImportModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.ExportCourseJsonModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.ImportCourseJsonModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.ScheduleBinding
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.ScheduleLibrary
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.TimeSlotJsonModel
import com.xingheyuzhuan.shiguangschedule.tool.CalendarAccountManager
import com.xingheyuzhuan.shiguangschedule.tool.IcsExportTool
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.core.annotation.Single
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * 课表转换仓库，负责处理课程数据的导入、导出以及 ICS 生成等逻辑。
 */
@OptIn(ExperimentalUuidApi::class)
@Single
class CourseConversionRepository(
    private val database: MainAppDatabase,
    private val courseDao: CourseDao,
    private val courseWeekDao: CourseWeekDao,
    private val timeSlotDao: TimeSlotDao,
    private val appSettingsRepository: AppSettingsRepository,
    private val styleSettingsRepository: StyleSettingsRepository,
    private val timeScheduleRepository: TimeScheduleRepository
) {
    private val timeRegex = Regex("^(0[0-9]|1[0-9]|2[0-3]):[0-5][0-9]$")

    private fun parseToMinutes(timeStr: String): Int {
        val time = LocalTime.parse(timeStr)
        return time.hour * 60 + time.minute
    }

    internal fun validateTimeSlotsOrThrow(timeSlots: List<TimeSlotJsonModel>) {
        if (timeSlots.isEmpty()) return

        val sortedSlots = timeSlots.sortedBy { it.number }
        var lastEndTimeInMinutes = -1

        sortedSlots.forEachIndexed { index, slot ->
            val expectedNumber = index + 1
            if (slot.number != expectedNumber) {
                throw IllegalArgumentException("时间段编号不连续或未从1开始")
            }

            if (!timeRegex.matches(slot.startTime) || !timeRegex.matches(slot.endTime)) {
                throw IllegalArgumentException("时间格式错误")
            }

            val startMinutes = parseToMinutes(slot.startTime)
            val endMinutes = parseToMinutes(slot.endTime)

            if (startMinutes >= endMinutes) {
                throw IllegalArgumentException("开始时间必须早于结束时间")
            }

            if (lastEndTimeInMinutes != -1 && startMinutes < lastEndTimeInMinutes) {
                throw IllegalArgumentException("时间段配置存在重叠")
            }

            lastEndTimeInMinutes = endMinutes
        }
    }

    private companion object {
        const val MAX_WEEKS = 30 // Semester length offered in Settings.
        // Non-overlapping HH:mm periods, from 00:00 through 23:59.
        const val MAX_SECTIONS = 23 * 60 + 59
    }

    private fun validateCourseConfigOrThrow(config: CourseConfigJsonModel) {
        require(config.semesterTotalWeeks in 1..MAX_WEEKS) { "学期总周数应为 1 到 30" }
        require(config.firstDayOfWeek in 1..7) { "每周起始日无效" }
        config.semesterStartDate?.let { LocalDate.parse(it) }
    }

    // An exported snapshot keeps dormant courses when the user shortens the semester
    // or switches to a shorter schedule. Recognize the file shape, not a trusted source:
    // even an exact snapshot must pass all structural and absolute bounds below.
    private fun CourseTableImportModel.isSnapshot(): Boolean =
        config?.showWeekends != null && schedule != null && timeSlots != null &&
            courses.all { !it.id.isNullOrBlank() && it.color != null }

    /** Validate all rows before replacement. The final timetable may be bound later. */
    private suspend fun validateCoursesOrThrow(
        tableId: String,
        courses: List<ImportCourseJsonModel>,
        config: CourseConfigJsonModel? = null,
        snapshot: Boolean = false
    ): Int {
        config?.let(::validateCourseConfigOrThrow)
        val totalWeeks = if (snapshot) MAX_WEEKS else (
            config?.semesterTotalWeeks ?: appSettingsRepository.getCourseConfigOnce(tableId)?.semesterTotalWeeks
            ?: CourseTableConfig(tableId).semesterTotalWeeks
        ).coerceAtMost(MAX_WEEKS)
        var lastSection = 0
        courses.forEachIndexed { index, course ->
            require(course.day in 1..7) { "第 ${index + 1} 条课程的星期无效" }
            // Quick delete may legitimately clear a course's last week.
            require(course.weeks.all { it in 1..totalWeeks }) { "第 ${index + 1} 条课程的周次超出学期范围" }
            if (course.isCustomTime) {
                validateCustomCourseTimeOrThrow(course)
            } else {
                val start = course.startSection
                val end = course.endSection
                require(start != null && end != null && start >= 1 && end in start..MAX_SECTIONS) {
                    "第 ${index + 1} 条课程的节次无效"
                }
                lastSection = maxOf(lastSection, end)
            }
        }
        return lastSection
    }

    /** Check once per table, inside the import transaction, after resolving shared plans. */
    private suspend fun validateBoundSections(tableId: String, lastSection: Int) {
        if (lastSection == 0) return
        val slots = timeScheduleRepository.getEffectiveTimeSlotsOnce(tableId, date = null)
        // Legacy course-only files may precede timetable setup.
        require(slots.isEmpty() || lastSection <= slots.size) { "课程第 ${lastSection} 节超出作息表范围" }
    }

    private fun validateCustomCourseTimeOrThrow(course: ImportCourseJsonModel) {
        val startTime = course.customStartTime
        val endTime = course.customEndTime

        if (startTime.isNullOrBlank() || endTime.isNullOrBlank()) {
            throw IllegalArgumentException("自定义时间不能为空")
        }

        if (!timeRegex.matches(startTime) || !timeRegex.matches(endTime)) {
            throw IllegalArgumentException("自定义时间格式错误")
        }

        val startMinutes = parseToMinutes(startTime)
        val endMinutes = parseToMinutes(endTime)

        if (startMinutes >= endMinutes) {
            throw IllegalArgumentException("自定义开始时间必须早于结束时间")
        }
    }

    private fun getOrAssignColorByName(
        jsonCourse: ImportCourseJsonModel,
        colorSize: Int,
        nameToColorMap: MutableMap<String, Int>,
        getNextAutoColor: () -> Int
    ): Int {
        val trimmedName = jsonCourse.name.trim()
        val existingColor = nameToColorMap[trimmedName]

        if (existingColor != null) return existingColor

        val importedColor = jsonCourse.color
        val finalColor = if (importedColor != null && importedColor in 0 until colorSize) {
            importedColor
        } else {
            getNextAutoColor()
        }

        nameToColorMap[trimmedName] = finalColor
        return finalColor
    }

    suspend fun importCoursesFromList(
        tableId: String,
        coursesJsonModel: List<ImportCourseJsonModel>
    ) = database.withWriteTransaction<Unit> {
        validateBoundSections(tableId, validateCoursesOrThrow(tableId, coursesJsonModel))

        val currentStyle = styleSettingsRepository.styleFlow.first()
        val colorSize = currentStyle.courseColorMaps.size

        courseDao.deleteCoursesByTableId(tableId)

        val courseEntities = ArrayList<Course>(coursesJsonModel.size)
        val courseWeekEntities = mutableListOf<CourseWeek>()

        val nameToColorMap = mutableMapOf<String, Int>()
        var colorOffset = if (colorSize > 0) Random.nextInt(colorSize) else 0

        coursesJsonModel.forEach { jsonCourse ->
            val courseId = Uuid.random().toString()

            val courseIndex = getOrAssignColorByName(
                jsonCourse = jsonCourse,
                colorSize = colorSize,
                nameToColorMap = nameToColorMap,
                getNextAutoColor = {
                    val next = if (colorSize > 0) colorOffset % colorSize else 0
                    colorOffset++
                    next
                }
            )

            courseEntities.add(
                Course(
                    id = courseId,
                    courseTableId = tableId,
                    name = jsonCourse.name,
                    teacher = jsonCourse.teacher,
                    position = jsonCourse.position,
                    day = jsonCourse.day,
                    startSection = jsonCourse.startSection,
                    endSection = jsonCourse.endSection,
                    isCustomTime = jsonCourse.isCustomTime,
                    customStartTime = jsonCourse.customStartTime,
                    customEndTime = jsonCourse.customEndTime,
                    colorInt = courseIndex,
                    remark = jsonCourse.remark?.take(300)?.ifBlank { null },
                    widgetShortName = jsonCourse.widgetShortName?.trim()?.takeIf { it.isNotEmpty() }
                )
            )

            jsonCourse.weeks.forEach { week ->
                courseWeekEntities.add(
                    CourseWeek(courseId = courseId, weekNumber = week)
                )
            }
        }

        if (courseEntities.isNotEmpty()) courseDao.insertAll(courseEntities)
        if (courseWeekEntities.isNotEmpty()) courseWeekDao.insertAll(courseWeekEntities)

        // 这里只导入课程，不改变用户已经选择的公共/组合作息绑定。
        // 若导入器随后提供了有效的专属节次，importTimeSlots 会再切换到专属作息。
    }

    /**
     * 从一个完整的 JSON 模型导入课表数据。
     * 逻辑说明：
     * 1. 课程数据（courses）：始终清空并重新导入。
     * 2. 时间段数据（timeSlots）：仅在 JSON 包含有效数据时覆盖专属作息（timeTableId = tableId），否则保留本地现状。
     * 3. 配置信息（config）：新备份恢复周末开关和作息选择，旧 JSON 缺字段时保留原有逻辑。
     */
    suspend fun importCourseTableFromJson(
        tableId: String,
        courseTableJsonModel: CourseTableImportModel
    ) = database.withWriteTransaction<Unit> { importCourseTable(tableId, courseTableJsonModel) }

    internal suspend fun importCourseTable(
        tableId: String,
        courseTableJsonModel: CourseTableImportModel,
        showWeekends: Boolean? = null,
        fullRestore: Boolean = false
    ) {
        val snapshot = fullRestore || courseTableJsonModel.isSnapshot()
        val lastSection = validateCoursesOrThrow(tableId, courseTableJsonModel.courses, courseTableJsonModel.config, snapshot)
        courseTableJsonModel.timeSlots?.let { validateTimeSlotsOrThrow(it) }

        val preserveColors = showWeekends != null || fullRestore
        val colorSize = if (preserveColors) 0 else styleSettingsRepository.getStyleOnce().courseColorMaps.size

        // 处理课程数据（始终清空原有课程）
        courseDao.deleteCoursesByTableId(tableId)

        val courseEntities = ArrayList<Course>(courseTableJsonModel.courses.size)
        val courseWeekEntities = mutableListOf<CourseWeek>()

        val nameToColorMap = mutableMapOf<String, Int>()
        var colorOffset = if (colorSize > 0) Random.nextInt(colorSize) else 0

        val claimed = mutableSetOf<String>()
        courseTableJsonModel.courses.forEach { jsonCourse ->
            // The destination is already cleared inside this transaction; any surviving
            // ID belongs to a different table. Remap both the course and its week rows.
            val courseId = jsonCourse.id?.takeIf {
                it.isNotBlank() && claimed.add(it) && (fullRestore || !courseDao.exists(it))
            } ?: Uuid.random().toString().also(claimed::add)

            val courseIndex = if (preserveColors) jsonCourse.color ?: 0 else getOrAssignColorByName(
                jsonCourse = jsonCourse,
                colorSize = colorSize,
                nameToColorMap = nameToColorMap,
                getNextAutoColor = {
                    val next = if (colorSize > 0) colorOffset % colorSize else 0
                    colorOffset++
                    next
                }
            )

            courseEntities.add(
                Course(
                    id = courseId,
                    courseTableId = tableId,
                    name = jsonCourse.name,
                    teacher = jsonCourse.teacher,
                    position = jsonCourse.position,
                    day = jsonCourse.day,
                    startSection = jsonCourse.startSection,
                    endSection = jsonCourse.endSection,
                    isCustomTime = jsonCourse.isCustomTime,
                    customStartTime = jsonCourse.customStartTime,
                    customEndTime = jsonCourse.customEndTime,
                    colorInt = courseIndex,
                    remark = jsonCourse.remark?.take(300),
                    widgetShortName = jsonCourse.widgetShortName?.trim()?.takeIf { it.isNotEmpty() }
                )
            )

            jsonCourse.weeks.forEach { week ->
                courseWeekEntities.add(
                    CourseWeek(courseId = courseId, weekNumber = week)
                )
            }
        }

        // 统一执行课程数据插入
        if (courseEntities.isNotEmpty()) courseDao.insertAll(courseEntities)
        if (courseWeekEntities.isNotEmpty()) courseWeekDao.insertAll(courseWeekEntities)

        // 处理时间段数据与基础作息时长配置交互
        val existingTimeTable = timeScheduleRepository.getTimeTableOnce(tableId)
        require(existingTimeTable?.name == null) { "课表编号与现有公共作息冲突" }
        val configJson = courseTableJsonModel.config

        val newClassDuration = configJson?.defaultClassDuration ?: existingTimeTable?.defaultClassDuration ?: 45
        val newBreakDuration = configJson?.defaultBreakDuration ?: existingTimeTable?.defaultBreakDuration ?: 10

        val timeTableToSave = TimeTable(
            id = tableId,
            name = null,
            createdAt = existingTimeTable?.createdAt ?: Clock.System.now().toEpochMilliseconds(),
            defaultClassDuration = newClassDuration,
            defaultBreakDuration = newBreakDuration
        )

        val jsonTimeSlots = courseTableJsonModel.timeSlots
        if (jsonTimeSlots != null && (jsonTimeSlots.isNotEmpty() || fullRestore)) {
            val timeSlotEntities = jsonTimeSlots.map { jsonTimeSlot ->
                TimeSlot(
                    number = jsonTimeSlot.number,
                    startTime = jsonTimeSlot.startTime,
                    endTime = jsonTimeSlot.endTime,
                    timeTableId = tableId,
                    alias = jsonTimeSlot.alias?.take(5)
                )
            }
            timeScheduleRepository.writeExclusiveTimeTable(timeTableToSave, timeSlotEntities)
        } else if (fullRestore) {
            val currentSlots = timeSlotDao.getTimeSlotsOnceByTimeTableId(tableId)
            timeScheduleRepository.writeExclusiveTimeTable(timeTableToSave, currentSlots)
        } else {
            database.timeTableDao().insertOrUpdate(timeTableToSave)
        }

        // 处理配置数据
        if (configJson != null) {
            val currentConfig = appSettingsRepository.getCourseConfigOnce(tableId)
            val updatedConfig = CourseTableConfig(
                courseTableId = tableId,
                showWeekends = showWeekends ?: configJson.showWeekends ?: currentConfig?.showWeekends ?: false,
                semesterStartDate = configJson.semesterStartDate,
                semesterTotalWeeks = configJson.semesterTotalWeeks,
                firstDayOfWeek = configJson.firstDayOfWeek
            )
            appSettingsRepository.insertOrUpdateCourseConfig(updatedConfig)
        }

        val schedule = courseTableJsonModel.schedule
        if (schedule != null) {
            // Full restores bind once all tables exist, so a shared plan is never duplicated.
            if (!fullRestore) database.restoreSchedules(
                mapOf(tableId to schedule), schedule.library ?: ScheduleLibrary(),
                validateSlots = ::validateTimeSlotsOrThrow
            )
        } else if (!jsonTimeSlots.isNullOrEmpty()) {
            // Older JSON files provided only exclusive slots; partial imports keep the current binding.
            timeScheduleRepository.bindCourseTableToTimeSchedule(
                courseTableId = tableId,
                targetType = CourseTimeBinding.TargetType.SINGLE,
                targetId = tableId
            )
        }
        if (!snapshot) validateBoundSections(tableId, lastSection)
    }

    /**
     * 导入预设时间段（直接存入专属作息）
     */
    suspend fun importTimeSlots(
        tableId: String,
        timeSlots: List<TimeSlotJsonModel>
    ) = database.withWriteTransaction<Unit> {
        validateTimeSlotsOrThrow(timeSlots)

        // 部分导入脚本没有预设节次。空列表表示“没有提供”，不能清空现有作息。
        if (timeSlots.isEmpty()) return@withWriteTransaction

        val timeSlotEntities = timeSlots.map { jsonModel ->
            TimeSlot(
                number = jsonModel.number,
                startTime = jsonModel.startTime,
                endTime = jsonModel.endTime,
                timeTableId = tableId,
                alias = jsonModel.alias?.take(5)
            )
        }

        val existingTimeTable = timeScheduleRepository.getTimeTableOnce(tableId)
        val exclusiveTimeTable = existingTimeTable ?: TimeTable(
            id = tableId,
            name = null,
            createdAt = Clock.System.now().toEpochMilliseconds()
        )
        timeScheduleRepository.writeExclusiveTimeTable(exclusiveTimeTable, timeSlotEntities)
        timeScheduleRepository.bindCourseTableToTimeSchedule(
            courseTableId = tableId,
            targetType = CourseTimeBinding.TargetType.SINGLE,
            targetId = tableId
        )
    }

    /**
     * 从 JSON 模型更新指定课表的配置。
     */
    suspend fun importCourseConfig(
        tableId: String,
        configJsonModel: CourseConfigJsonModel
    ) = database.withWriteTransaction<Unit> {
        validateCourseConfigOrThrow(configJsonModel)
        val currentConfig = appSettingsRepository.getCourseConfigOnce(tableId)

        val updatedConfig = CourseTableConfig(
            courseTableId = tableId,
            showWeekends = configJsonModel.showWeekends ?: currentConfig?.showWeekends ?: false,
            semesterStartDate = configJsonModel.semesterStartDate,
            semesterTotalWeeks = configJsonModel.semesterTotalWeeks,
            firstDayOfWeek = configJsonModel.firstDayOfWeek
        )

        appSettingsRepository.insertOrUpdateCourseConfig(updatedConfig)
    }

    /**
     * 将指定课表下的所有数据导出为一个完整的 JSON 模型。
     */
    suspend fun exportCourseTableToJson(tableId: String, includeDependencies: Boolean = true): CourseTableExportModel? {
        if (database.courseTableDao().getCourseTableById(tableId) == null) return null
        val coursesWithWeeks = courseDao.getCoursesWithWeeksByTableId(tableId).first()

        val exportCourses = coursesWithWeeks.map { courseWithWeeks ->
            val course = courseWithWeeks.course
            val weeks = courseWithWeeks.weeks.map { it.weekNumber }
            val colorIndex = course.colorInt

            ExportCourseJsonModel(
                id = course.id,
                name = course.name,
                teacher = course.teacher,
                position = course.position,
                day = course.day,
                startSection = course.startSection,
                endSection = course.endSection,
                color = colorIndex,
                weeks = weeks,
                isCustomTime = course.isCustomTime,
                customStartTime = course.customStartTime,
                customEndTime = course.customEndTime,
                remark = course.remark,
                widgetShortName = course.widgetShortName
            )
        }

        // 读取当前专属作息的时间段
        val timeSlots = timeSlotDao.getTimeSlotsByTimeTableId(tableId).first()
        val exportTimeSlots = timeSlots.map { timeSlot ->
            TimeSlotJsonModel(
                number = timeSlot.number,
                startTime = timeSlot.startTime,
                endTime = timeSlot.endTime,
                alias = timeSlot.alias?.take(5)
            )
        }

        val courseConfig = appSettingsRepository.getCourseConfigOnce(tableId)
        val configToExport = courseConfig ?: CourseTableConfig(courseTableId = tableId)

        // 读取当前专属作息（基准时间）的时长配置
        val exclusiveTimeTable = timeScheduleRepository.getTimeTableOnce(tableId)

        val exportConfig = CourseConfigJsonModel(
            semesterStartDate = configToExport.semesterStartDate,
            semesterTotalWeeks = configToExport.semesterTotalWeeks,
            defaultClassDuration = exclusiveTimeTable?.defaultClassDuration ?: 45,
            defaultBreakDuration = exclusiveTimeTable?.defaultBreakDuration ?: 10,
            firstDayOfWeek = configToExport.firstDayOfWeek,
            showWeekends = configToExport.showWeekends
        )
        val binding = timeScheduleRepository.getBinding(tableId)
        val rawType = binding?.targetType ?: CourseTimeBinding.TargetType.SINGLE
        val rawTarget = binding?.targetId?.takeUnless { rawType == CourseTimeBinding.TargetType.SINGLE && it == tableId }
        val validBinding = when (rawType) {
            CourseTimeBinding.TargetType.SINGLE -> {
                if (rawTarget == null || timeScheduleRepository.getTimeTableOnce(rawTarget) != null) {
                    ScheduleBinding(rawType.name, rawTarget)
                } else {
                    ScheduleBinding(CourseTimeBinding.TargetType.SINGLE.name, null)
                }
            }
            CourseTimeBinding.TargetType.COMBO -> {
                if (rawTarget != null && database.timeTableComboDao().getComboById(rawTarget) != null) {
                    ScheduleBinding(rawType.name, rawTarget)
                } else {
                    ScheduleBinding(CourseTimeBinding.TargetType.SINGLE.name, null)
                }
            }
        }
        val library = if (includeDependencies && validBinding.targetId != null) {
            database.exportScheduleLibrary(listOf(validBinding))
        } else null

        return CourseTableExportModel(
            courses = exportCourses,
            timeSlots = exportTimeSlots,
            config = exportConfig,
            schedule = validBinding.copy(library = library)
        )
    }

    /**
     * 将指定课表下的所有课程数据导出为 ICS 日历文件的内容字符串。
     */
    suspend fun exportToIcsString(tableId: String, alarmMinutes: Int?): String? {
        val courses = courseDao.getCoursesWithWeeksByTableId(tableId).first()

        val appSettings = appSettingsRepository.getAppSettingsOnce()
        val courseConfig = appSettingsRepository.getCourseConfigOnce(tableId)
        val semesterStartDate = courseConfig?.semesterStartDate?.let {
            try { LocalDate.parse(it) } catch (_: Exception) { null }
        }

        if (semesterStartDate == null || courseConfig.semesterTotalWeeks <= 0) {
            return null
        }

        return IcsExportTool.generateIcsFileContent(
            courses = courses,
            getTimeSlotsForDate = { date ->
                timeScheduleRepository.getEffectiveTimeSlotsOnce(tableId, date)
            },
            semesterStartDate = semesterStartDate,
            semesterTotalWeeks = courseConfig.semesterTotalWeeks,
            firstDayOfWeekInt = courseConfig.firstDayOfWeek,
            alarmMinutes = alarmMinutes,
            skippedDates = appSettings.skippedDates
        )
    }

    /**
     * 一键同步当前课表到系统日历
     */
    suspend fun syncCurrentTableToSystemCalendar(): Boolean {
        val appSettings = appSettingsRepository.getAppSettingsOnce()
        val currentTableId = appSettings.currentCourseTableId
        val courses = if (currentTableId.isNotEmpty()) {
            courseDao.getCoursesWithWeeksByTableId(currentTableId).first()
        } else {
            emptyList()
        }
        val alarmMinutes = appSettings.remindBeforeMinutes
        val courseConfig = if (currentTableId.isNotEmpty()) {
            appSettingsRepository.getCourseConfigOnce(currentTableId)
        } else {
            null
        }

        val semesterStartDate = courseConfig?.semesterStartDate?.let {
            try { LocalDate.parse(it) } catch (_: Exception) { null }
        }
        if (semesterStartDate == null || courseConfig.semesterTotalWeeks <= 0 || courses.isEmpty()) {
            // Still invoke platform calendar sync with empty courses so stale previously synced events are removed.
            val fallbackDate = semesterStartDate
                ?: kotlin.time.Clock.System.now().toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).date
            return CalendarAccountManager.syncCurrentTableToSystemCalendar(
                courses = emptyList(),
                getTimeSlotsForDate = { emptyList() },
                semesterStartDate = fallbackDate,
                semesterTotalWeeks = 0,
                firstDayOfWeekInt = courseConfig?.firstDayOfWeek ?: 1,
                alarmMinutes = alarmMinutes,
                skippedDates = appSettings.skippedDates
            )
        }

        return CalendarAccountManager.syncCurrentTableToSystemCalendar(
            courses = courses,
            getTimeSlotsForDate = { date ->
                timeScheduleRepository.getEffectiveTimeSlotsOnce(currentTableId, date)
            },
            semesterStartDate = semesterStartDate,
            semesterTotalWeeks = courseConfig.semesterTotalWeeks,
            firstDayOfWeekInt = courseConfig.firstDayOfWeek,
            alarmMinutes = alarmMinutes,
            skippedDates = appSettings.skippedDates
        )
    }
}

package com.xingheyuzhuan.shiguangschedule.ui.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWithWeeks
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeScheduleRepository
import com.xingheyuzhuan.shiguangschedule.ui.components.ToastManager
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleModeProto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.KoinViewModel
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.toast_operation_failed
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class WeeklyScheduleUiState(
    val style: ScheduleGridStyle = ScheduleGridStyle(),
    val showWeekends: Boolean = false,
    val totalWeeks: Int = 20,
    val timeSlots: List<TimeSlot> = emptyList(),
    val tableId: String = "",
    val pageAxes: Map<String, List<TimeSlot>> = emptyMap(),
    val todayTimeSlots: List<TimeSlot> = emptyList(),
    val courseCache: Map<String, List<MergedCourseBlock>> = emptyMap(),
    val currentMergedCourses: List<MergedCourseBlock> = emptyList(),
    val isSemesterSet: Boolean = false,
    val semesterStartDate: LocalDate? = null,
    val firstDayOfWeek: Int = DayOfWeek.MONDAY.isoDayNumber,
    val weekIndexInPager: Int? = null,
    val currentWeekNumber: Int? = null,
    val currentSectionIndex: Int = -1,
    val currentHour: Int = -1,
    val daysUntilStart: Long = 0,
    val floatingCourse: CourseWithWeeks? = null,
    val floatingSourceWeek: Int? = null
)

/**
 * 辅助函数：获取当前系统时区的当前日期
 */
private fun getTodayLocalDate(): LocalDate {
    return Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
}

/**
 * 辅助函数：获取当前系统时区的当前时间
 */
private fun getCurrentLocalTime(): LocalTime {
    return Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time
}

@OptIn(ExperimentalUuidApi::class, ExperimentalCoroutinesApi::class)
@KoinViewModel
class WeeklyScheduleViewModel(
    private val appSettingsRepository: AppSettingsRepository,
    private val courseTableRepository: CourseTableRepository,
    private val timeScheduleRepository: TimeScheduleRepository,
    private val styleSettingsRepository: StyleSettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(WeeklyScheduleUiState())
    val uiState: StateFlow<WeeklyScheduleUiState> = _uiState.asStateFlow()

    private val today = MutableStateFlow(getTodayLocalDate())
    private val weekBrowsing = ScheduleWeekBrowsing()
    internal val browsedPage get() = weekBrowsing.page.value

    private val appSettingsFlow = appSettingsRepository.getAppSettings()
        .shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)
    private val styleFlow = styleSettingsRepository.styleFlow

    private val courseTableConfigFlow = appSettingsFlow
        .map { it.currentCourseTableId }
        .distinctUntilChanged()
        .flatMapLatest { tableId ->
            if (tableId.isNotEmpty()) {
                appSettingsRepository.getCourseTableConfigFlow(tableId)
            } else {
                flowOf(null)
            }
        }

    internal val weekContext = combine(courseTableConfigFlow, today) { config, date ->
        val calendar = weekBrowsing.calendar(
            today = date,
            firstDayOfWeek = config?.let { DayOfWeek(it.firstDayOfWeek) } ?: DayOfWeek.MONDAY,
            semesterStart = config?.semesterStartDate?.let { LocalDate.parse(it) },
            tableId = config?.courseTableId
        )
        ScheduleWeekContext(config, calendar)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        ScheduleWeekContext(null, ScheduleWeekCalendar(today.value))
    )

    private val displayedWeekFlow = combine(weekContext, weekBrowsing.page) { (config, calendar), page ->
        DisplayedScheduleWeek(config, calendar, calendar.dateAtPage(page))
    }

    // Tag each result with its source. A table switch must never pair the previous table's
    // courses with the next table's rules, even when one Room observer emits a little later.
    private val windowSlots = displayedWeekFlow.distinctUntilChanged().flatMapLatest { week ->
        val id = week.config?.courseTableId
        if (id.isNullOrBlank()) {
            flowOf(week to emptyMap<LocalDate, List<TimeSlot>>())
        } else {
            timeScheduleRepository.observeEffectiveTimeSlotsForDates(
                id, scheduleWindowDates(week.start, week.calendar.today)
            ).map { week to it }
        }
    }

    // One observer per table, independent of swipes and non-current-week preview settings.
    private val tableCourses = appSettingsFlow.map { it.currentCourseTableId }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id.isBlank()) flowOf(id to emptyList<CourseWithWeeks>())
            else courseTableRepository.getCoursesWithWeeksByTableId(id)
                .distinctUntilChanged().map { id to it }
        }

    init {
        viewModelScope.launch {
            combine(windowSlots, tableCourses, appSettingsFlow, styleFlow) {
                    (week, slotsByDate), (tableId, courses), settings, style ->
                val config = week.config
                if (tableId != settings.currentCourseTableId ||
                    (config != null && config.courseTableId != tableId)) return@combine null

                val calendar = week.calendar
                val startDate = calendar.semesterStart
                val totalWeeks = config?.semesterTotalWeeks ?: 20
                val today = calendar.today
                val now = getCurrentLocalTime()
                val starts = listOf(
                    week.start.minus(1, DateTimeUnit.WEEK),
                    week.start,
                    week.start.plus(1, DateTimeUnit.WEEK)
                )
                val layout = WeeklyCourseLayout(slotsByDate)
                val axes = starts.associate { it.toString() to layout.axis(it, today) }
                val cache = starts.associate { start ->
                    val number = calendar.weekNumberAt(start)
                    val blocks = if (number != null && number in 1..totalWeeks) {
                        layout.mergeCourses(
                            courses, start, number,
                            hourly = style.scheduleMode == ScheduleModeProto.TIME_24H_MODE,
                            showNextWeek = settings.showNonCurrentWeekCourses && number < totalWeeks,
                            skippedDates = settings.skippedDates
                        )
                    } else emptyList()
                    start.toString() to blocks
                }
                val todaySlots = slotsByDate[today].orEmpty()
                WeeklyScheduleUiState(
                    style = style,
                    showWeekends = config?.showWeekends ?: false,
                    totalWeeks = totalWeeks,
                    tableId = tableId,
                    courseCache = cache,
                    currentMergedCourses = cache[week.start.toString()].orEmpty(),
                    pageAxes = axes,
                    timeSlots = axes[week.start.toString()].orEmpty(),
                    todayTimeSlots = todaySlots,
                    isSemesterSet = startDate != null,
                    semesterStartDate = startDate,
                    firstDayOfWeek = calendar.firstDayOfWeek.isoDayNumber,
                    weekIndexInPager = calendar.weekNumberAt(week.start),
                    currentWeekNumber = calendar.currentWeekNumber,
                    currentSectionIndex = currentScheduleSection(todaySlots, now),
                    currentHour = now.hour,
                    daysUntilStart = if (startDate != null && today < startDate) {
                        today.daysUntil(startDate).toLong()
                    } else 0L
                )
            }.filterNotNull().flowOn(Dispatchers.Default).collect { rendered ->
                fixInvalidCourseColors(rendered.currentMergedCourses.flatMap { it.courses }, rendered.style)
                _uiState.update { previous ->
                    val floating = previous.floatingCourse?.takeIf { it.course.courseTableId == rendered.tableId }
                    rendered.copy(
                        floatingCourse = floating,
                        floatingSourceWeek = if (floating != null) previous.floatingSourceWeek else null
                    )
                }
            }
        }
    }

    internal fun browsePage(page: Int) {
        weekBrowsing.browsePage(page)
    }

    internal fun refreshCurrentDate() {
        today.value = getTodayLocalDate()
        val now = getCurrentLocalTime()
        _uiState.update { state ->
            state.copy(currentSectionIndex = currentScheduleSection(state.todayTimeSlots, now), currentHour = now.hour)
        }
    }

    fun switchCourseTable(tableId: String) {
        exitFloatingMode()
        viewModelScope.launch {
            val currentSettings = appSettingsRepository.getAppSettingsOnce()
            val newSettings = currentSettings.copy(currentCourseTableId = tableId)
            appSettingsRepository.insertOrUpdateAppSettings(newSettings)
        }
    }

    private fun fixInvalidCourseColors(courses: List<CourseWithWeeks>, style: ScheduleGridStyle) {
        viewModelScope.launch {
            val validRange = style.courseColorMaps.indices
            courses.forEach { cw ->
                if (cw.course.colorInt !in validRange) {
                    courseTableRepository.updateCourseColor(cw.course.id, style.generateRandomColorIndex())
                }
            }
        }
    }

    /**
     * 进入跨周移动暂存状态
     */
    fun enterFloatingMode(course: CourseWithWeeks, sourceWeek: Int) {
        _uiState.update {
            it.copy(
                floatingCourse = course,
                floatingSourceWeek = sourceWeek
            )
        }
    }

    /**
     * 全清空或取消挂起队列
     */
    fun exitFloatingMode() {
        _uiState.update {
            it.copy(
                floatingCourse = null,
                floatingSourceWeek = null
            )
        }
    }

    /**
     * 配合跨周结算的最终持久化落地更新
     */
    fun updateCourseTimeByFloatingGesture(
        targetWeek: Int,
        targetDay: Int,
        startSection: Float,
        endSection: Float,
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                val state = _uiState.value
                val floating = state.floatingCourse ?: return@launch
                val sourceWeek = state.floatingSourceWeek ?: return@launch
                val mode = state.style.scheduleMode

                val currentSettings = appSettingsRepository.getAppSettingsOnce()
                val tableId = currentSettings.currentCourseTableId
                if (targetDay !in 1..7 || tableId.isBlank() || tableId != state.tableId ||
                    tableId != floating.course.courseTableId) return@launch
                val config = appSettingsRepository.getCourseConfigOnce(tableId) ?: return@launch
                if (targetWeek !in 1..config.semesterTotalWeeks) return@launch
                val courseWrapper = courseTableRepository.getCoursesWithWeeksByTableId(tableId)
                    .firstOrNull()?.firstOrNull { it.course.id == floating.course.id } ?: return@launch
                if (courseWrapper.weeks.none { it.weekNumber == sourceWeek }) return@launch
                val originalCourse = courseWrapper.course

                val updatedCourseForTime = if (mode == ScheduleModeProto.TIME_24H_MODE) {
                    val baseStartTime = hourToGridTime(startSection)
                    val sourceSlots = if (originalCourse.isCustomTime) emptyList() else {
                        val sourceDate = config.courseDate(sourceWeek, originalCourse.day) ?: return@launch
                        timeScheduleRepository.getEffectiveTimeSlotsOnce(tableId, sourceDate)
                    }
                    val origStart = (if (originalCourse.isCustomTime) originalCourse.customStartTime
                        else sourceSlots.firstOrNull { it.number == originalCourse.startSection }?.startTime)
                        ?.let { LocalTime.parse(it) } ?: return@launch
                    val origEnd = (if (originalCourse.isCustomTime) originalCourse.customEndTime
                        else sourceSlots.firstOrNull { it.number == originalCourse.endSection }?.endTime)
                        ?.let { LocalTime.parse(it) } ?: return@launch
                    val originalDurationMinutes = ((origEnd.toSecondOfDay() - origStart.toSecondOfDay()) / 60).coerceAtLeast(1)
                    val newStartTime = baseStartTime
                    val startMinutesFromMidnight = newStartTime.hour * 60 + newStartTime.minute
                    val rawEndMinutes = startMinutesFromMidnight + originalDurationMinutes

                    val (finalEndTime, isTruncatedToMidnight) = if (rawEndMinutes >= 1440) {
                        LocalTime(23, 59) to true
                    } else {
                        val endSec = (newStartTime.toSecondOfDay() + originalDurationMinutes * 60) % (24 * 3600)
                        LocalTime(endSec / 3600, (endSec % 3600) / 60) to false
                    }
                    if (finalEndTime <= newStartTime) return@launch
                    val calcStartSection = newStartTime.hour + 1

                    val finalEndSection = if (isTruncatedToMidnight) {
                        24
                    } else {
                        val calcEndSection = if (finalEndTime.minute > 0) finalEndTime.hour + 1 else finalEndTime.hour
                        if (calcEndSection == 0) 24 else calcEndSection
                    }

                    originalCourse.copy(
                        day = targetDay,
                        isCustomTime = true,
                        customStartTime = newStartTime.formatToHHmm(),
                        customEndTime = finalEndTime.formatToHHmm(),
                        startSection = calcStartSection.coerceIn(1, 24),
                        endSection = finalEndSection.coerceIn(1, 24)
                    )
                } else {
                    val targetDate = config.courseDate(targetWeek, targetDay) ?: return@launch
                    val slots = timeScheduleRepository.getEffectiveTimeSlotsOnce(tableId, targetDate)
                    val range = sectionDropRange(slots, startSection, endSection, floating = true)
                        ?: return@launch

                    originalCourse.copy(
                        day = targetDay,
                        isCustomTime = false,
                        customStartTime = null,
                        customEndTime = null,
                        startSection = range.first,
                        endSection = range.last
                    )
                }

                val isNoPositionChange = originalCourse.day == updatedCourseForTime.day &&
                        originalCourse.startSection == updatedCourseForTime.startSection &&
                        originalCourse.endSection == updatedCourseForTime.endSection &&
                        originalCourse.customStartTime == updatedCourseForTime.customStartTime &&
                        originalCourse.customEndTime == updatedCourseForTime.customEndTime

                if (sourceWeek == targetWeek && isNoPositionChange) {
                    return@launch
                }

                if (_uiState.value.floatingCourse?.course?.id != originalCourse.id ||
                    appSettingsRepository.getAppSettingsOnce().currentCourseTableId != tableId) return@launch
                val isSingleWeek = courseWrapper.weeks.size <= 1

                if (isSingleWeek) {
                    val weekNumbers = listOf(targetWeek)
                    courseTableRepository.upsertCourse(updatedCourseForTime, weekNumbers)
                } else {
                    val remainingWeeks = courseWrapper.weeks
                        .map { it.weekNumber }
                        .filter { it != sourceWeek }
                    val finalClonedCourse = updatedCourseForTime.copy(id = Uuid.random().toString())
                    courseTableRepository.saveCourseSchemes(emptyList(), listOf(
                        originalCourse to remainingWeeks, finalClonedCourse to listOf(targetWeek)
                    ))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ToastManager.show(getString(Res.string.toast_operation_failed, error.message.orEmpty()))
            } finally {
                _uiState.update {
                    it.copy(
                        floatingCourse = null,
                        floatingSourceWeek = null
                    )
                }
                onComplete()
            }
        }
    }

    /**
     * 统一持久化调度手势调课方法（拆分并更新单周/多周周次逻辑）
     */
    fun updateCourseTimeByGesture(
        courseId: String,
        sourceTableId: String,
        currentWeek: Int,
        targetDay: Int,
        startSection: Float,
        endSection: Float,
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                val state = _uiState.value
                val mode = state.style.scheduleMode

                val currentSettings = appSettingsRepository.getAppSettingsOnce()
                val tableId = currentSettings.currentCourseTableId
                if (targetDay !in 1..7 || tableId.isBlank() || tableId != state.tableId ||
                    tableId != sourceTableId) return@launch
                val config = appSettingsRepository.getCourseConfigOnce(tableId) ?: return@launch
                if (currentWeek !in 1..config.semesterTotalWeeks) return@launch

                val allCoursesWithWeeks = courseTableRepository.getCoursesWithWeeksByTableId(tableId).firstOrNull() ?: return@launch
                val targetWrapper = allCoursesWithWeeks.find {
                    it.course.id == courseId && it.course.courseTableId == sourceTableId
                } ?: return@launch
                if (targetWrapper.weeks.none { it.weekNumber == currentWeek }) return@launch
                val originalCourse = targetWrapper.course

                val updatedCourseForTime = if (mode == ScheduleModeProto.TIME_24H_MODE) {
                    val newStartTime = hourToGridTime(startSection)
                    val newEndTime = hourToGridTime(endSection)
                    if (newEndTime <= newStartTime) return@launch

                    originalCourse.copy(
                        day = targetDay,
                        isCustomTime = true,
                        customStartTime = newStartTime.formatToHHmm(),
                        customEndTime = newEndTime.formatToHHmm(),
                        startSection = (startSection.toInt() + 1).coerceIn(1, 24),
                        endSection = (endSection.toInt() + 1).coerceIn(1, 24)
                    )
                } else {
                    val targetDate = config.courseDate(currentWeek, targetDay) ?: return@launch
                    val slots = timeScheduleRepository.getEffectiveTimeSlotsOnce(tableId, targetDate)
                    val range = sectionDropRange(slots, startSection, endSection, floating = false)
                        ?: return@launch

                    originalCourse.copy(
                        day = targetDay,
                        isCustomTime = false,
                        customStartTime = null,
                        customEndTime = null,
                        startSection = range.first,
                        endSection = range.last
                    )
                }
                val isNoPositionChange = originalCourse.day == updatedCourseForTime.day &&
                        originalCourse.startSection == updatedCourseForTime.startSection &&
                        originalCourse.endSection == updatedCourseForTime.endSection &&
                        originalCourse.customStartTime == updatedCourseForTime.customStartTime &&
                        originalCourse.customEndTime == updatedCourseForTime.customEndTime

                if (isNoPositionChange) {
                    return@launch
                }

                if (appSettingsRepository.getAppSettingsOnce().currentCourseTableId != tableId) return@launch
                val isSingleWeek = targetWrapper.weeks.size <= 1

                if (isSingleWeek) {
                    val weekNumbers = targetWrapper.weeks.map { it.weekNumber }
                    courseTableRepository.upsertCourse(updatedCourseForTime, weekNumbers)
                } else {
                    val remainingWeeks = targetWrapper.weeks
                        .map { it.weekNumber }
                        .filter { it != currentWeek }
                    val finalClonedCourse = updatedCourseForTime.copy(id = Uuid.random().toString())
                    courseTableRepository.saveCourseSchemes(emptyList(), listOf(
                        originalCourse to remainingWeeks, finalClonedCourse to listOf(currentWeek)
                    ))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ToastManager.show(getString(Res.string.toast_operation_failed, error.message.orEmpty()))
            } finally {
                onComplete()
            }
        }
    }
}

internal data class ScheduleWeekContext(
    val config: CourseTableConfig?,
    val calendar: ScheduleWeekCalendar
)

private data class DisplayedScheduleWeek(
    val config: CourseTableConfig?,
    val calendar: ScheduleWeekCalendar,
    val start: LocalDate
)

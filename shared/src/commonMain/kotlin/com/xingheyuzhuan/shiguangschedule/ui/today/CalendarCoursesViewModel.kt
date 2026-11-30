package com.xingheyuzhuan.shiguangschedule.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeScheduleRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import org.koin.core.annotation.KoinViewModel

@KoinViewModel
class CalendarCoursesViewModel(
    private val appSettingsRepository: AppSettingsRepository,
    private val courseTableRepository: CourseTableRepository,
    styleSettingsRepository: StyleSettingsRepository,
    private val timeScheduleRepository: TimeScheduleRepository
) : ViewModel() {
    val gridStyle = styleSettingsRepository.styleFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ScheduleGridStyle())

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeCourses(date: LocalDate): Flow<List<CourseDisplayModel>> = appSettingsRepository.getAppSettings()
        .map { settings ->
            settings.currentCourseTableId.takeUnless { date.toString() in settings.skippedDates }
        }
        .distinctUntilChanged()
        .flatMapLatest { tableId ->
            if (tableId.isNullOrEmpty()) return@flatMapLatest flowOf(emptyList())

            appSettingsRepository.getCourseTableConfigFlow(tableId)
                .map { config ->
                    val start = config?.semesterStartDate?.let {
                        runCatching { LocalDate.parse(it) }.getOrNull()
                    }
                    if (config == null || start == null || date < start) {
                        null
                    } else {
                        appSettingsRepository.getWeekIndexAtDate(
                            date, config.semesterStartDate, config.firstDayOfWeek
                        )?.takeIf { it in 1..config.semesterTotalWeeks }
                    }
                }
                .distinctUntilChanged()
                .flatMapLatest { week ->
                    if (week == null) {
                        flowOf(emptyList())
                    } else {
                        combine(
                            courseTableRepository.getCoursesForDay(tableId, week, date.dayOfWeek.isoDayNumber),
                            timeScheduleRepository.observeEffectiveTimeSlots(tableId, date)
                        ) { courses, slots ->
                            val slotsByNumber = slots.associateBy { it.number }
                            courses.map { (course) ->
                                CourseDisplayModel(
                                    course = course,
                                    startTime = course.customStartTime
                                        ?: slotsByNumber[course.startSection]?.startTime,
                                    endTime = course.customEndTime
                                        ?: slotsByNumber[course.endSection]?.endTime
                                )
                            }
                        }
                    }
                }
        }
}

data class CourseDisplayModel(val course: Course, val startTime: String?, val endTime: String?)

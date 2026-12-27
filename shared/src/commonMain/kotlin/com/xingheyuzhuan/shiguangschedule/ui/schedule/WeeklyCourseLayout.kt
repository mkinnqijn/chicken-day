package com.xingheyuzhuan.shiguangschedule.ui.schedule

import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWithWeeks
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 课表展示块：封装单次或冲突课程
 * startSection/endSection：逻辑节次偏移量（0.0 代表网格最顶端：第一节课顶部 / 或者是24小时模式下的 00:00）
 */
data class MergedCourseBlock(
    val day: Int,
    val startSection: Float,
    val endSection: Float,
    val courses: List<CourseWithWeeks>,
    val needsProportionalRendering: Boolean = false,
    val isVisualDemoted: Boolean = false,
    val isHoliday: Boolean = false,
    val nonActiveRanges: List<Pair<Float, Float>> = emptyList(),
    val clusterCourses: List<CourseWithWeeks> = emptyList(),
    val courseTimes: Map<String, CourseClock> = emptyMap()
)

/**
 * 规范化课程坐标的中间对象
 */
private data class NormalizedCourse(
    val raw: CourseWithWeeks,
    val start: Float,
    val end: Float,
    val weekDisplayState: CourseWeekDisplayState,
    val date: LocalDate,
    val clock: CourseClock
)

data class CourseClock(val start: LocalTime, val end: LocalTime) {
    val range: String get() = "${start.formatToHHmm()} - ${end.formatToHHmm()}"
}

/** A single section axis is a reference, not the clock for every day in a mixed week. */
internal fun courseTimeLabel(
    course: Course,
    resolved: CourseClock?,
    axis: List<TimeSlot>,
    hourly: Boolean,
    showStartTime: Boolean
): String? {
    if (course.isCustomTime) {
        val start = course.customStartTime ?: return null
        val end = course.customEndTime ?: return null
        return resolved?.range ?: "$start - $end"
    }
    val axisStart = axis.firstOrNull { it.number == course.startSection }?.startTime
    val axisEnd = axis.firstOrNull { it.number == course.endSection }?.endTime
    val start = resolved?.start?.formatToHHmm() ?: axisStart ?: return null
    val end = resolved?.end?.formatToHHmm() ?: axisEnd ?: return null
    return when {
        hourly || start != axisStart?.take(5) || end != axisEnd?.take(5) -> "$start - $end"
        showStartTime -> start
        else -> null
    }
}

internal fun LocalTime.formatToHHmm(): String =
    "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

internal fun hourToGridTime(hour: Float): LocalTime =
    LocalTime.fromSecondOfDay((hour * 60).roundToInt().coerceIn(0, 1439) * 60)

internal fun CourseTableConfig.courseDate(week: Int, day: Int): LocalDate? =
    resolveCourseDateForWeek(semesterStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, week, day, firstDayOfWeek)

/**
 * A tap while moving across weeks gives a one-based section number. A drag/resize gives
 * zero-based grid edges. Never clamp a missing period into an unrelated target slot.
 */
internal fun sectionDropRange(
    slots: List<TimeSlot>,
    start: Float,
    end: Float,
    floating: Boolean
): IntRange? {
    if (!start.isFinite() || !end.isFinite()) return null
    val first = if (floating) start.toInt() else start.toInt() + 1
    val last = ceil(end).toInt()
    if (start < 0f || first !in 1..last || last > slots.size) return null
    val from = slots.firstOrNull { it.number == first }?.startTime?.asClockTime() ?: return null
    val until = slots.firstOrNull { it.number == last }?.endTime?.asClockTime() ?: return null
    return if (until > from) first..last else null
}

private fun LocalTime.hourOffset() = hour + minute / 60f

internal fun LocalDate.dateOfScheduleDay(day: Int): LocalDate =
    plus((day - dayOfWeek.isoDayNumber + 7) % 7, DateTimeUnit.DAY)

/** Three cached pages plus the last page's next-week preview. */
internal fun scheduleWindowDates(pageStart: LocalDate, today: LocalDate): Set<LocalDate> =
    (-7..20).mapTo(mutableSetOf(today)) { pageStart.plus(it, DateTimeUnit.DAY) }

internal fun currentScheduleSection(slots: List<TimeSlot>, now: LocalTime): Int =
    slots.firstOrNull { slot ->
        val start = slot.startTime.asClockTime() ?: return@firstOrNull false
        val end = slot.endTime.asClockTime() ?: return@firstOrNull false
        now >= start && now < end
    }?.number ?: -1

private fun String.asClockTime(): LocalTime? = try {
    LocalTime.parse(this)
} catch (_: IllegalArgumentException) {
    null
}

private class DayGrid(slots: List<TimeSlot>) {
    val size = slots.size
    private val periods = buildMap {
        for (slot in slots) {
            val start = slot.startTime.asClockTime() ?: continue
            val end = slot.endTime.asClockTime() ?: continue
            if (end > start) put(slot.number, CourseClock(start, end))
        }
    }

    fun clock(course: Course): CourseClock? {
        val start = if (course.isCustomTime) course.customStartTime?.asClockTime()
            else periods[course.startSection]?.start
        val end = if (course.isCustomTime) course.customEndTime?.asClockTime()
            else periods[course.endSection]?.end
        return if (start != null && end != null && end > start) CourseClock(start, end) else null
    }

    // Section coordinates are zero-based. Gaps map to the next period's top edge.
    fun sectionOffset(time: LocalTime): Float {
        for ((number, period) in periods) {
            if (time <= period.start) return number - 1f
            if (time <= period.end) {
                val duration = period.end.toSecondOfDay() - period.start.toSecondOfDay()
                val elapsed = time.toSecondOfDay() - period.start.toSecondOfDay()
                return number - 1f + elapsed.toFloat() / duration
            }
        }
        return size.toFloat()
    }
}

/** Resolve the clock of each occurrence before assigning conflict columns. */
internal class WeeklyCourseLayout(private val slotsByDate: Map<LocalDate, List<TimeSlot>>) {
    private val grids = run {
        val cache = mutableMapOf<List<TimeSlot>, DayGrid>()
        slotsByDate.mapValues { (_, slots) -> cache.getOrPut(slots) { DayGrid(slots) } }
    }

    fun axis(weekStart: LocalDate, today: LocalDate): List<TimeSlot> {
        val reference = if (today.startOfScheduleWeek(weekStart.dayOfWeek) == weekStart) today else weekStart
        return slotsByDate[reference].orEmpty().ifEmpty {
            // A missing base table can still leave dates with their own valid timetable.
            (0..6).map { slotsByDate[weekStart.plus(it, DateTimeUnit.DAY)].orEmpty() }
                .maxByOrNull { it.size }.orEmpty()
        }
    }

    fun mergeCourses(
        courses: List<CourseWithWeeks>,
        weekStart: LocalDate,
        currentWeek: Int,
        hourly: Boolean,
        showNextWeek: Boolean,
        skippedDates: Set<String>
    ): List<MergedCourseBlock> {
        val normalizedList = courses.mapNotNull { cw ->
            val c = cw.course
            if (c.day !in 1..7) return@mapNotNull null
            val state = resolveCourseWeekDisplayState(cw.weeks.map { it.weekNumber }, currentWeek)
            val date = when (state) {
                CourseWeekDisplayState.CURRENT_WEEK -> weekStart.dateOfScheduleDay(c.day)
                CourseWeekDisplayState.NEXT_WEEK_PREVIEW -> if (showNextWeek) {
                    weekStart.dateOfScheduleDay(c.day).plus(1, DateTimeUnit.WEEK)
                } else return@mapNotNull null
                CourseWeekDisplayState.HIDDEN -> return@mapNotNull null
            }
            val grid = grids[date] ?: return@mapNotNull null
            val clock = grid.clock(c) ?: return@mapNotNull null
            val start: Float
            val end: Float
            when {
                hourly -> {
                    start = clock.start.hourOffset()
                    end = clock.end.hourOffset()
                }
                grid.size == 0 -> return@mapNotNull null
                !c.isCustomTime -> {
                    start = (c.startSection ?: return@mapNotNull null) - 1f
                    end = (c.endSection ?: return@mapNotNull null).toFloat()
                    if (start < 0 || end > grid.size) return@mapNotNull null
                }
                else -> {
                    // A very short custom course in a break must still have a visible hit target.
                    start = grid.sectionOffset(clock.start).coerceIn(0f, grid.size - 0.3f)
                    end = grid.sectionOffset(clock.end).coerceIn(start + 0.3f, grid.size.toFloat())
                }
            }
            if (end <= start) return@mapNotNull null
            NormalizedCourse(cw, start, end, state, date, clock)
        }

        val result = mutableListOf<MergedCourseBlock>()

        normalizedList.groupBy { it.raw.course.day }.forEach { (day, dailyCourses) ->
            if (dailyCourses.isEmpty()) return@forEach

            val sorted = dailyCourses.sortedWith(
                compareBy<NormalizedCourse> { it.start }.thenByDescending { it.end - it.start }
            )

            val currentClusters = mutableListOf<MutableList<NormalizedCourse>>()

            for (item in sorted) {
                val targetCluster = currentClusters.find { cluster ->
                    cluster.any { existing ->
                        item.start < existing.end - 0.01f && item.end > existing.start + 0.01f
                    }
                }
                if (targetCluster != null) {
                    targetCluster.add(item)
                } else {
                    currentClusters.add(mutableListOf(item))
                }
            }

            for (cluster in currentClusters) {
                val columnEnds = mutableListOf<Float>()
                val itemToColumnIndex = mutableMapOf<NormalizedCourse, Int>()

                for (item in cluster) {
                    var assignedIndex = -1
                    for (i in columnEnds.indices) {
                        if (columnEnds[i] <= item.start + 0.01f) {
                            assignedIndex = i
                            columnEnds[i] = item.end
                            break
                        }
                    }
                    if (assignedIndex == -1) {
                        columnEnds.add(item.end)
                        assignedIndex = columnEnds.size - 1
                    }
                    itemToColumnIndex[item] = assignedIndex
                }

                val sortedClusterCourses = cluster.sortedWith(
                    compareBy<NormalizedCourse> { it.start }
                        .thenBy { itemToColumnIndex[it] ?: 0 }
                ).map { it.raw }

                val clusterTimes = cluster.associate { it.raw.course.id to it.clock }
                val totalSubColumns = columnEnds.size

                for (item in cluster) {
                    val cw = item.raw
                    val myColumnIndex = itemToColumnIndex[item] ?: 0

                    result.add(
                        MergedCourseBlock(
                            day = day,
                            startSection = item.start,
                            endSection = item.end,
                            courses = listOf(cw),
                            needsProportionalRendering = hourly || cw.course.isCustomTime,
                            isVisualDemoted = item.weekDisplayState == CourseWeekDisplayState.NEXT_WEEK_PREVIEW,
                            nonActiveRanges = listOf(myColumnIndex.toFloat() to totalSubColumns.toFloat()),
                            clusterCourses = sortedClusterCourses,
                            courseTimes = clusterTimes,
                            isHoliday = item.date.toString() in skippedDates
                        )
                    )
                }
            }
        }
        return result
    }
}

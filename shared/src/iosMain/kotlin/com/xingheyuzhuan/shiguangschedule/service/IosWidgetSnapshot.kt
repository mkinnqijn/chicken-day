package com.xingheyuzhuan.shiguangschedule.service

import androidx.compose.ui.graphics.toArgb
import com.xingheyuzhuan.shiguangschedule.data.db.widget.WidgetAppSettings
import com.xingheyuzhuan.shiguangschedule.data.db.widget.WidgetCourse
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.ui.formatCourseNameForDisplay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val IOS_WIDGET_CACHE_DAYS = com.xingheyuzhuan.shiguangschedule.data.sync.WIDGET_SNAPSHOT_DAYS
internal val iosWidgetJson = Json { encodeDefaults = true }

@Serializable
internal data class IosWidgetSnapshot(
    val semesterStartDate: String?,
    val semesterTotalWeeks: Int,
    val firstDayOfWeek: Int,
    val dataThroughDate: String,
    val courses: List<IosWidgetCourse>,
    val colors: List<IosWidgetColor>
)

@Serializable
internal data class IosWidgetCourse(
    val id: String,
    val name: String,
    val formattedName: String,
    val widgetShortName: String?,
    val teacher: String,
    val position: String,
    val startTime: String,
    val endTime: String,
    val isSkipped: Boolean,
    val date: String,
    val colorIndex: Int
)

@Serializable
internal data class IosWidgetColor(val lightArgb: String, val darkArgb: String)

internal fun buildIosWidgetSnapshot(
    settings: WidgetAppSettings?,
    courses: List<WidgetCourse>,
    style: ScheduleGridStyle,
    dataThroughDate: String
): IosWidgetSnapshot = IosWidgetSnapshot(
    semesterStartDate = settings?.semesterStartDate,
    semesterTotalWeeks = settings?.semesterTotalWeeks ?: 0,
    firstDayOfWeek = settings?.firstDayOfWeek ?: 1,
    dataThroughDate = dataThroughDate,
    courses = courses.sortedWith(compareBy<WidgetCourse> { it.date }.thenBy { it.startTime }.thenBy { it.id })
        .map { course ->
            IosWidgetCourse(
                id = course.id,
                name = course.name,
                formattedName = formatCourseNameForDisplay(course.name),
                widgetShortName = course.widgetShortName,
                teacher = course.teacher,
                position = course.position,
                startTime = course.startTime,
                endTime = course.endTime,
                isSkipped = course.isSkipped,
                date = course.date,
                colorIndex = course.colorInt
            )
        },
    colors = style.courseColorMaps.map {
        IosWidgetColor(it.light.toArgb().toHexArgb(), it.dark.toArgb().toHexArgb())
    }
)

private fun Int.toHexArgb(): String = toUInt().toString(16).padStart(8, '0')

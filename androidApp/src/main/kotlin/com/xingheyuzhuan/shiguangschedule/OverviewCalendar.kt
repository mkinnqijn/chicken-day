package com.xingheyuzhuan.shiguangschedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nevoit.cresto.data.todo.TodoViewModel
import com.nevoit.cresto.feature.calendar.CalendarCourse
import com.nevoit.cresto.feature.calendar.CalendarScreen
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.ui.formatCourseNameForDisplay
import com.xingheyuzhuan.shiguangschedule.ui.theme.LocalIsDarkTheme
import com.xingheyuzhuan.shiguangschedule.ui.today.CalendarCoursesViewModel
import com.xingheyuzhuan.shiguangschedule.ui.today.CourseDisplayModel
import org.koin.compose.viewmodel.koinViewModel
import java.time.LocalTime

@Composable
fun OverviewCalendar(
    todoViewModel: TodoViewModel,
    onBack: () -> Unit,
    onOpenCourse: (String) -> Unit
) {
    val viewModel: CalendarCoursesViewModel = koinViewModel()
    val gridStyle by viewModel.gridStyle.collectAsStateWithLifecycle()

    CalendarScreen(onBack = onBack, viewModel = todoViewModel) { date ->
        val courses by key(date) {
            remember(viewModel, date) {
                viewModel.observeCourses(kotlinx.datetime.LocalDate(date.year, date.monthValue, date.dayOfMonth))
            }.collectAsStateWithLifecycle(initialValue = null)
        }
        remember(courses, gridStyle, onOpenCourse) {
            courses?.map { model ->
                CalendarCourse(
                    id = model.course.id,
                    startTime = model.startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                ) {
                    CalendarCourseCard(model, gridStyle) { onOpenCourse(model.course.id) }
                }
            }
        }
    }
}

@Composable
private fun CalendarCourseCard(
    model: CourseDisplayModel,
    style: ScheduleGridStyle,
    onClick: () -> Unit
) {
    val course = model.course
    val colors = style.courseColorMaps.getOrElse(course.colorInt) { ScheduleGridStyle.DEFAULT_COLOR_MAPS[0] }
    val accent = if (LocalIsDarkTheme.current) colors.dark else colors.light
    val time = listOfNotNull(model.startTime, model.endTime).joinToString("–")
    val details = listOf(course.position, course.teacher).filter(String::isNotBlank).joinToString(" · ")

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.width(4.dp).height(32.dp).background(accent, RoundedCornerShape(2.dp)))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(formatCourseNameForDisplay(course.name), style = MaterialTheme.typography.bodyLarge)
                if (time.isNotEmpty()) {
                    Text(time, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                if (details.isNotEmpty()) {
                    Text(details, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                course.remark?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

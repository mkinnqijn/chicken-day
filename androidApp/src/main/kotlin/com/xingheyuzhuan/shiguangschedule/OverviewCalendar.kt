package com.xingheyuzhuan.shiguangschedule

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nevoit.cresto.data.todo.TodoViewModel
import com.nevoit.cresto.feature.calendar.CalendarCourse
import com.nevoit.cresto.feature.calendar.CalendarScreen
import com.xingheyuzhuan.shiguangschedule.ui.today.CalendarCourseCard
import com.xingheyuzhuan.shiguangschedule.ui.today.CalendarCoursesViewModel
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

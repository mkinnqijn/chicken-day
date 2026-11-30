package com.xingheyuzhuan.shiguangschedule

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nevoit.cresto.data.todo.EXTRA_TODO_ID
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.todo.TodoViewModel
import com.nevoit.cresto.feature.detail.DetailActivity
import com.xingheyuzhuan.shiguangschedule.ui.theme.LocalIsDarkTheme
import com.xingheyuzhuan.shiguangschedule.ui.today.CourseDisplayModel
import com.xingheyuzhuan.shiguangschedule.ui.today.CourseTimelineItem
import com.xingheyuzhuan.shiguangschedule.ui.today.TodayScheduleViewModel
import com.xingheyuzhuan.shiguangschedule.ui.today.TodayUiState
import kotlinx.coroutines.flow.combine
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val agendaClockFormat = DateTimeFormatter.ofPattern("HH:mm")

private sealed interface AgendaItem {
    val time: LocalTime?
    val id: String

    data class Course(val model: CourseDisplayModel) : AgendaItem {
        override val id = "course:${model.course.id}"
        override val time = model.startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    }

    data class Todo(val model: TodoItem, val date: LocalDate) : AgendaItem {
        override val id = "todo:${model.id}"
        override val time = (if (model.dueDate == date) model.startTime else null)
            ?: (if ((model.endDate ?: model.dueDate) == date) model.endTime else null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgendaScreen(onOpenCourse: (String) -> Unit) {
    val courseViewModel: TodayScheduleViewModel = koinViewModel()
    val courseState by courseViewModel.uiState.collectAsStateWithLifecycle()
    val style by courseViewModel.gridStyle.collectAsStateWithLifecycle()
    val todoViewModel: TodoViewModel = koinViewModel()
    val todoRepository: TodoRepository = koinInject()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.agenda_home_title)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { insets ->
        val state = courseState as? TodayUiState.Success
        if (state == null) {
            Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val date = LocalDate.parse(state.today.toString())
            val todoFlow = remember(todoRepository, date) {
                combine(todoRepository.getTodosByDate(date), todoRepository.allTodos) { dated, all ->
                    val undated = all.filter {
                        val todo = it.todoItem
                        todo.dueDate == null &&
                            (!todo.isCompleted || todo.completedDateTime?.toLocalDate() == date)
                    }
                    (dated + undated).map { AgendaItem.Todo(it.todoItem, date) }
                }
            }
            val todos by todoFlow.collectAsStateWithLifecycle(initialValue = null)
            val rows = remember(state.courses, todos) {
                (state.courses.map { AgendaItem.Course(it) } + todos.orEmpty())
                    .sortedWith(compareBy { it.time })
            }
            val dateText = date.format(
                DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
                    .withLocale(context.resources.configuration.locales[0])
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(insets),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        text = dateText,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                if (rows.isEmpty() && todos != null) {
                    item {
                        Text(
                            text = stringResource(R.string.agenda_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(rows, key = { it.id }) { row ->
                    when (row) {
                        is AgendaItem.Course -> CourseTimelineItem(
                            model = row.model,
                            gridStyle = style,
                            isDark = LocalIsDarkTheme.current,
                            modifier = Modifier.clickable {
                                onOpenCourse(row.model.course.id)
                            }
                        )
                        is AgendaItem.Todo -> AgendaTodoRow(
                            item = row,
                            onOpen = {
                                context.startActivity(Intent(context, DetailActivity::class.java)
                                    .putExtra(EXTRA_TODO_ID, row.model.id))
                            },
                            onChecked = { checked ->
                                todoViewModel.update(row.model.copy(isCompleted = checked))
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AgendaTodoRow(item: AgendaItem.Todo, onOpen: () -> Unit, onChecked: (Boolean) -> Unit) {
    val todo = item.model
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = item.time?.format(agendaClockFormat).orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.width(77.dp).padding(top = 4.dp, end = 12.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
        Card(
            onClick = onOpen,
            modifier = Modifier.weight(1f),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = todo.isCompleted, onCheckedChange = onChecked)
                Column(Modifier.padding(vertical = 10.dp)) {
                    Text(
                        text = todo.title,
                        style = MaterialTheme.typography.titleMedium,
                        textDecoration = if (todo.isCompleted) TextDecoration.LineThrough else null
                    )
                    if (todo.location.isNotBlank()) {
                        Text(
                            text = todo.location,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

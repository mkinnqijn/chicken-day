package com.xingheyuzhuan.shiguangschedule

import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.nevoit.cresto.data.todo.showLibraryProblemIfNeeded
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.nevoit.cresto.EXTRA_OPEN_TODO
import com.nevoit.cresto.feature.main.MainScreen
import com.nevoit.cresto.feature.settings.OverdueWidgetCountMenuHost
import com.nevoit.cresto.feature.recognition.AiExtractSource
import com.nevoit.cresto.feature.recognition.RecognitionEvents
import com.nevoit.cresto.feature.widget.EXTRA_WIDGET_ADD_TODO
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.xingheyuzhuan.shiguangschedule.service.CourseAlarmReceiver
import com.xingheyuzhuan.shiguangschedule.cloud.AndroidCloudSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    companion object { const val OPEN_COURSE_SCHEDULE = "com.xingheyuzhuan.shiguangschedule.OPEN_COURSE_SCHEDULE" }
    private var requestedCourseId by mutableStateOf<String?>(null)
    private var openCourseSchedule by mutableStateOf(false)
    private var openAgenda by mutableStateOf(false)
    private var widgetAddRequested by mutableStateOf(false)
    private var recognitionError by mutableStateOf<String?>(null)
    private var lastHandledShareBatchIds: Set<String> = emptySet()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (showLibraryProblemIfNeeded()) return
        readTodoIntent(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    RecognitionEvents.restoreSharedReviews(applicationContext)
                    RecognitionEvents.pendingTodos.collect { batches ->
                        val shareBatchIds = batches
                            .filter { it.source == AiExtractSource.Share }
                            .map { it.id }
                            .toSet()
                        if (shareBatchIds.isEmpty()) {
                            lastHandledShareBatchIds = emptySet()
                        } else if (!lastHandledShareBatchIds.containsAll(shareBatchIds)) {
                            lastHandledShareBatchIds = shareBatchIds
                            // Review is available even when Android notifications are disabled.
                            // A direct course or widget request takes priority over opening review.
                            if (!openCourseSchedule && !widgetAddRequested) openAgenda = true
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("MainActivity", "Could not restore shared to-do reviews", failure)
                }
            }
        }

        setContent {
            ChickenDayTheme {
                OverdueWidgetCountMenuHost { openOverdueCountMenu ->
                    App(
                        requestedDestination = requestedCourseId?.let { Destination.AddEditCourse(it) }
                            ?: if (openCourseSchedule) Destination.CourseSchedule else if (openAgenda) Destination.TodaySchedule else null,
                        onDestinationOpened = {
                            requestedCourseId = null
                            intent.removeExtra(CourseAlarmReceiver.EXTRA_COURSE_ID)
                            openCourseSchedule = false
                            if (intent.action == OPEN_COURSE_SCHEDULE) intent.action = null
                            openAgenda = false
                            intent.removeExtra(EXTRA_OPEN_TODO)
                        },
                        agenda = { onSelectionModeChanged ->
                            MainScreen(
                                widgetAddRequested = widgetAddRequested,
                                recognitionError = recognitionError,
                                onLaunchRequestHandled = ::clearTodoRequest,
                                onSelectionModeChanged = onSelectionModeChanged
                            )
                        },
                        overview = { onOpenCourse, onBack, onSelectionModeChanged ->
                            MainScreen(onSelectionModeChanged = onSelectionModeChanged) { viewModel ->
                                OverviewCalendar(viewModel, onBack, onOpenCourse)
                            }
                        },
                        todoSettings = {
                            AndroidCloudSettings((application as MyApplication).cloudSync)
                            TodoSettingsSection(openOverdueCountMenu)
                        },
                        settingsSwitch = { checked, onChange -> SettingsToggle(checked, onChange) }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readTodoIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        TodayTodoWidgetRefresh.request(applicationContext, "main_activity_stopped")
    }

    private fun readTodoIntent(intent: Intent) {
        openCourseSchedule = intent.action == OPEN_COURSE_SCHEDULE
        requestedCourseId = if (openCourseSchedule) {
            intent.getStringExtra(CourseAlarmReceiver.EXTRA_COURSE_ID)?.takeIf(String::isNotBlank)
        } else null
        openAgenda = intent.getBooleanExtra(EXTRA_OPEN_TODO, false)
        widgetAddRequested = intent.getBooleanExtra(EXTRA_WIDGET_ADD_TODO, false)
        recognitionError = intent.getStringExtra(RecognitionEvents.EXTRA_ERROR_MESSAGE)
    }

    private fun clearTodoRequest() {
        widgetAddRequested = false
        recognitionError = null
        intent.removeExtra(EXTRA_WIDGET_ADD_TODO)
        intent.removeExtra(RecognitionEvents.EXTRA_ERROR_MESSAGE)
    }
}

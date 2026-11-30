package com.xingheyuzhuan.shiguangschedule

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.nevoit.cresto.util.NotificationPermissionCompat
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nevoit.cresto.EXTRA_OPEN_TODO
import com.nevoit.cresto.feature.main.MainScreen
import com.nevoit.cresto.feature.recognition.RecognitionEvents
import com.nevoit.cresto.feature.widget.EXTRA_WIDGET_ADD_TODO
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.nevoit.cresto.theme.GlasenseTheme
import com.xingheyuzhuan.shiguangschedule.ui.theme.LocalIsDarkTheme

class MainActivity : AppCompatActivity() {
    private var openDayPlan by mutableStateOf(false)
    private var widgetAddRequested by mutableStateOf(false)
    private var recognitionError by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        readTodoIntent(intent)

        if (savedInstanceState == null && NotificationPermissionCompat.shouldRequestPostNotificationsPermission()
            && !NotificationPermissionCompat.hasPostNotificationsPermission(this)
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(NotificationPermissionCompat.POST_NOTIFICATIONS), 1001
            )
        }

        setContent {
            App(
                openDayPlan = openDayPlan,
                onDayPlanOpened = {
                    openDayPlan = false
                    intent.removeExtra(EXTRA_OPEN_TODO)
                },
                agenda = { onOpenCourse -> AgendaScreen(onOpenCourse) },
                dayPlan = { onNavHideFractionChanged ->
                    GlasenseTheme(
                        darkThemeOverride = LocalIsDarkTheme.current,
                        primaryOverride = MaterialTheme.colorScheme.primary,
                        pageBackgroundOverride = MaterialTheme.colorScheme.surface
                    ) {
                        MainScreen(
                            widgetAddRequested = widgetAddRequested,
                            recognitionError = recognitionError,
                            onLaunchRequestHandled = ::clearTodoRequest,
                            onSelectionModeChanged = { selecting ->
                                onNavHideFractionChanged(if (selecting) 1f else 0f)
                            }
                        )
                    }
                },
                todoSettings = { TodoSettingsSection() }
            )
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
        openDayPlan = intent.getBooleanExtra(EXTRA_OPEN_TODO, false)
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

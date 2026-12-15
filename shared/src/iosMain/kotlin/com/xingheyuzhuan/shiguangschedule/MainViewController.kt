package com.xingheyuzhuan.shiguangschedule

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import com.xingheyuzhuan.shiguangschedule.agenda.IosAgendaScreen
import com.xingheyuzhuan.shiguangschedule.agenda.IosAgendaSettings
import com.xingheyuzhuan.shiguangschedule.agenda.IosOverviewActions
import com.xingheyuzhuan.shiguangschedule.cloud.CloudSettings
import com.xingheyuzhuan.shiguangschedule.cloud.IosCloudSync
import com.xingheyuzhuan.shiguangschedule.cloud.IosCourseSyncResult
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoStore
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoWidgetSnapshot
import com.xingheyuzhuan.shiguangschedule.cloud.writeAtomically
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import com.xingheyuzhuan.shiguangschedule.data.model.AppThemeMode
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.ui.components.platformShareFile
import com.xingheyuzhuan.shiguangschedule.ui.theme.ShiguangScheduleTheme
import com.xingheyuzhuan.shiguangschedule.ui.theme.ChickenDaySettingsToggle
import com.xingheyuzhuan.shiguangschedule.ui.theme.iosChickenDayColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.SYSTEM
import org.koin.mp.KoinPlatform

private val dayCloud by lazy {
    val storage = KoinPlatform.getKoin().get<AppStorage>()
    IosCloudSync(IosTodoStore(storage.getDatabasePath("todo_database")), IosTodoWidgetSnapshot())
}

private val requestedDestination = MutableStateFlow<Destination?>(null)
private val agendaTodoToOpen = MutableStateFlow<Long?>(null)
private val agendaAddRequested = MutableStateFlow(false)

fun openTodayTodoPage() {
    agendaTodoToOpen.value = null
    agendaAddRequested.value = false
    requestedDestination.value = Destination.TodaySchedule
}

fun openTodayTodoAdd() {
    agendaTodoToOpen.value = null
    agendaAddRequested.value = true
    requestedDestination.value = Destination.TodaySchedule
}

fun openTodayTodoItem(id: Long) {
    agendaTodoToOpen.value = id.takeIf { it > 0 }
    agendaAddRequested.value = false
    requestedDestination.value = Destination.TodaySchedule
}

fun openCourseSchedulePage() {
    agendaTodoToOpen.value = null
    agendaAddRequested.value = false
    requestedDestination.value = Destination.CourseSchedule
}

fun openCourseReminder(id: String) {
    agendaTodoToOpen.value = null
    agendaAddRequested.value = false
    requestedDestination.value = if (id.isNotBlank()) Destination.AddEditCourse(id) else Destination.CourseSchedule
}

fun requestCloudSync() {
    initKoin()
    dayCloud.requestSync()
}

suspend fun changeWidgetTodoCompletion(id: Long, completed: Boolean, token: String) {
    try {
        initKoin()
        dayCloud.changeWidgetCompletion(id, completed, token)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Keep the existing snapshot when storage is unavailable.
    }
}

suspend fun snoozeAgendaReminder(id: Long) {
    try {
        initKoin()
        dayCloud.snoozeAgendaReminder(id)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A deleted task or unavailable database cannot be snoozed.
    }
}

// Invoked on the main actor, including a cold start without a Compose view.
suspend fun refreshCourseWidget(): String = try {
    initKoin()
    dayCloud.refreshCourseWidget().wireValue
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    IosCourseSyncResult.Failed.wireValue
}

suspend fun runBackgroundCloudSync(): Boolean {
    initKoin()
    return dayCloud.runBackgroundRefresh()
}

fun endBackgroundCloudSync() {
    dayCloud.endBackgroundRefresh()
}

fun MainViewController() = run {
    initKoin()
    val repository = KoinPlatform.getKoin().get<AppSettingsRepository>()
    val storage = KoinPlatform.getKoin().get<AppStorage>()
    val cloud = dayCloud
    ComposeUIViewController {
        val settings by remember { repository.getAppSettings() }.collectAsState(AppSettingsModel())
        val status by cloud.status.collectAsState()
        val lastSuccess by cloud.lastSuccess.collectAsState()
        val destination by requestedDestination.collectAsState()
        val requestedTodo by agendaTodoToOpen.collectAsState()
        val addRequested by agendaAddRequested.collectAsState()
        val dark = when (settings.themeMode) {
            AppThemeMode.FOLLOW_SYSTEM -> isSystemInDarkTheme()
            AppThemeMode.LIGHT -> false
            AppThemeMode.DARK -> true
        }
        val scheme = remember(dark, settings.customDarkPrimary, settings.customLightPrimary) {
            iosChickenDayColors(dark, if (dark) settings.customDarkPrimary else settings.customLightPrimary)
        }
        ShiguangScheduleTheme(scheme, dark) {
            App(requestedDestination = destination, onDestinationOpened = { requestedDestination.value = null },
                agenda = { selection ->
                    IosAgendaScreen(cloud, onSelectionModeChanged = selection, requestedTodoId = requestedTodo,
                        onRequestedTodoOpened = { agendaTodoToOpen.value = null },
                        addRequested = addRequested, onAddOpened = { agendaAddRequested.value = false })
                },
                overview = { course, back, selection ->
                    IosAgendaScreen(cloud, onSelectionModeChanged = selection, overview = IosOverviewActions(course, back))
                },
                todoSettings = {
                    CloudSettings(cloud.account, status, cloud::syncNow, cloud::logout,
                        lastSuccess = lastSuccess,
                        backupAvailable = { cloud.backupAvailable }, exportBackup = {
                            platformShareFile(cloud.backupPath.toString(), "application/zip")
                        }, exportConflicts = { bytes ->
                            val file = storage.cacheDir / "chicken-day-sync-conflicts.json"
                            withContext(Dispatchers.IO) { FileSystem.SYSTEM.writeAtomically(file, bytes) }
                            platformShareFile(file.toString(), "application/json")
                        })
                    IosAgendaSettings(cloud)
                }, settingsSwitch = { checked, toggle -> ChickenDaySettingsToggle(checked, toggle) })
        }
    }
}

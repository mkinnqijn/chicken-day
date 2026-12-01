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

private val openAgenda = MutableStateFlow(false)
private val agendaTodoToOpen = MutableStateFlow<Long?>(null)
private val agendaAddRequested = MutableStateFlow(false)

fun openTodayTodoPage() {
    agendaTodoToOpen.value = null
    openAgenda.value = true
}

fun openTodayTodoAdd() {
    agendaTodoToOpen.value = null
    agendaAddRequested.value = true
    openAgenda.value = true
}

fun openTodayTodoItem(id: Long) {
    agendaTodoToOpen.value = id.takeIf { it > 0 }
    openAgenda.value = true
}

fun MainViewController() = run {
    initKoin()
    val repository = KoinPlatform.getKoin().get<AppSettingsRepository>()
    val storage = KoinPlatform.getKoin().get<AppStorage>()
    val cloud = dayCloud
    ComposeUIViewController {
        val settings by remember { repository.getAppSettings() }.collectAsState(AppSettingsModel())
        val status by cloud.status.collectAsState()
        val agendaRequested by openAgenda.collectAsState()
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
            App(openAgenda = agendaRequested, onAgendaOpened = { openAgenda.value = false },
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

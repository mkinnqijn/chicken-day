package com.xingheyuzhuan.shiguangschedule

import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.get
import androidx.navigation3.runtime.metadata
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.koin.mp.KoinPlatform
import com.xingheyuzhuan.shiguangschedule.data.model.StartScreen
import com.xingheyuzhuan.shiguangschedule.ui.components.AdaptiveNavigationScaffold
import com.xingheyuzhuan.shiguangschedule.ui.schedule.WeeklyScheduleScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.SettingsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.SettingsViewModel
import com.xingheyuzhuan.shiguangschedule.ui.settings.additional.LanguageSettingScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.additional.MoreOptionsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.additional.OpenSourceLicensesScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.backup.BackupScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.conversion.CourseTableConversionScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.course.AddEditCourseScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.coursemanagement.CourseInstanceListScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.coursemanagement.CourseNameListScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.coursetables.ManageCourseTablesScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.holiday.HolidayDateSettingsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.notification.NotificationSettingsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.quickactions.QuickActionsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.quickactions.delete.QuickDeleteScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.quickactions.tweaks.TweakScheduleScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.style.StyleSettingsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.themesettings.ThemeSettingsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.time.ComboScheduleEditScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.time.SingleScheduleEditScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.time.TimeScheduleManagementScreen
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun App(
    requestedDestination: Destination?,
    onDestinationOpened: () -> Unit,
    agenda: @Composable (onSelectionModeChanged: (Boolean) -> Unit) -> Unit,
    overview: @Composable (onOpenCourse: (String) -> Unit, onBack: () -> Unit, onSelectionModeChanged: (Boolean) -> Unit) -> Unit,
    todoSettings: @Composable () -> Unit,
    settingsSwitch: @Composable (Boolean, (Boolean) -> Unit) -> Unit
) {
    val viewModel: SettingsViewModel = koinViewModel()
    val state by viewModel.uiState.collectAsState()

    if (state.isReady) {
        val startDest = remember(state.appSettings.startScreen) {
            when (state.appSettings.startScreen) {
                StartScreen.COURSE_SCHEDULE -> Destination.CourseSchedule
                StartScreen.TODAY_SCHEDULE -> Destination.TodaySchedule
            }
        }
        AppNavigation(startDest, requestedDestination, onDestinationOpened, agenda, overview, todoSettings, settingsSwitch)
    } else {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
    }
}

@Composable
private fun AppNavigation(
    startDestination: Destination,
    requestedDestination: Destination?,
    onDestinationOpened: () -> Unit,
    agenda: @Composable (onSelectionModeChanged: (Boolean) -> Unit) -> Unit,
    overview: @Composable (onOpenCourse: (String) -> Unit, onBack: () -> Unit, onSelectionModeChanged: (Boolean) -> Unit) -> Unit,
    todoSettings: @Composable () -> Unit,
    settingsSwitch: @Composable (Boolean, (Boolean) -> Unit) -> Unit
) {
    val mainScreenViewModelStoreOwner = LocalViewModelStoreOwner.current
        ?: error("Main screen ViewModelStoreOwner is unavailable")
    val backStack = rememberNavBackStack(
        configuration = navSavedStateConfig,
        startDestination
    )

    val currentDestination = backStack.lastOrNull() as? Destination ?: startDestination
    val tabState = rememberSaveableStateHolder()

    var courseNavHideFraction by remember { mutableFloatStateOf(0f) }
    var agendaSelecting by remember { mutableStateOf(false) }
    var overviewSelecting by remember { mutableStateOf(false) }

    val onNavigate: (Destination) -> Unit = remember(backStack) {
        { dest ->
            if (dest.isMainScreen) {
                if (backStack.lastOrNull() != dest) {
                    Snapshot.withMutableSnapshot {
                        backStack.clear()
                        backStack.add(dest)
                    }
                }
            } else {
                if (backStack.lastOrNull() != dest) {
                    backStack.add(dest)
                }
            }
        }
    }

    LaunchedEffect(requestedDestination) {
        if (requestedDestination != null) {
            // A notification can outlive a deleted course or a switch of the active table.
            val target = if (requestedDestination is Destination.AddEditCourse && requestedDestination.courseId != null) {
                val found = try {
                    val koin = KoinPlatform.getKoin()
                    val table = koin.get<AppSettingsRepository>().getAppSettingsOnce().currentCourseTableId
                    koin.get<CourseTableRepository>().getCoursesWithWeeksByTableId(table).first()
                        .any { it.course.id == requestedDestination.courseId }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (found) requestedDestination else Destination.CourseSchedule
            } else requestedDestination
            onNavigate(target)
            onDestinationOpened()
        }
    }

    val onBack: () -> Unit = remember(backStack) {
        {
            if (backStack.size > 1) {
                backStack.removeAt(backStack.lastIndex)
            }
        }
    }

    val animSpec = tween<IntOffset>(300)
    val tabAnimSpec = tween<IntOffset>(220)
    val layoutDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1

    AdaptiveNavigationScaffold(
        currentDestination = currentDestination,
        onTabSelected = onNavigate,
        modifier = Modifier.background(MaterialTheme.colorScheme.background),
        showNavigation = currentDestination.isMainScreen,
        navHideFractionProvider = {
            when (currentDestination) {
                Destination.CourseSchedule -> courseNavHideFraction
                Destination.TodaySchedule -> if (agendaSelecting) 1f else 0f
                Destination.DayPlan -> if (overviewSelecting) 1f else 0f
                else -> 0f
            }
        }
    ) { _ ->
        NavDisplay(
            backStack = backStack,
            onBack = onBack,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val from = initialState.metadata[ShiguangNavMetadata.MainTabIndex]
                val to = targetState.metadata[ShiguangNavMetadata.MainTabIndex]
                if (from != null && to != null && from != to) {
                    val direction = if (to > from) layoutDirection else -layoutDirection
                    slideInHorizontally(initialOffsetX = { direction * it / 18 }, animationSpec = tabAnimSpec) togetherWith
                        ExitTransition.None
                } else {
                    slideInHorizontally(initialOffsetX = { it }, animationSpec = animSpec) togetherWith
                        slideOutHorizontally(targetOffsetX = { -it / 3 }, animationSpec = animSpec) + fadeOut()
                }
            },
            popTransitionSpec = {
                slideInHorizontally(initialOffsetX = { -it / 3 }, animationSpec = animSpec) + fadeIn() togetherWith
                        slideOutHorizontally(targetOffsetX = { it }, animationSpec = animSpec)
            },
            predictivePopTransitionSpec = {
                slideInHorizontally(initialOffsetX = { -it / 3 }, animationSpec = animSpec) + fadeIn() togetherWith
                        slideOutHorizontally(targetOffsetX = { it }, animationSpec = animSpec)
            },
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator()
            )
        ) { key ->
            val destination = key as Destination

            NavEntry(
                key = key,
                metadata = metadata {
                    destination.mainTabIndex?.let { put(ShiguangNavMetadata.MainTabIndex, it) }
                }
            ) {
                val content: @Composable () -> Unit = {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        ScreenContent(
                            targetDest = destination,
                            onNavigate = onNavigate,
                            onBack = onBack,
                            mainScreenViewModelStoreOwner = mainScreenViewModelStoreOwner,
                            onNavHideFractionChanged = { courseNavHideFraction = it },
                            agenda = { agenda { agendaSelecting = it } },
                            overview = {
                                overview(
                                    { onNavigate(Destination.AddEditCourse(it)) },
                                    { onNavigate(Destination.TodaySchedule) },
                                    { overviewSelecting = it }
                                )
                            },
                            todoSettings = todoSettings,
                            settingsSwitch = settingsSwitch
                        )
                    }
                }
                if (destination.isMainScreen) {
                    // Tab state outlives its entry in the detail back stack.
                    tabState.SaveableStateProvider(destination.toString(), content)
                } else content()
            }
        }
    }
}

@Composable
internal fun ScreenContent(
    targetDest: Destination,
    onNavigate: (Destination) -> Unit,
    onBack: () -> Unit,
    mainScreenViewModelStoreOwner: ViewModelStoreOwner,
    onNavHideFractionChanged: (Float) -> Unit,
    agenda: @Composable () -> Unit,
    overview: @Composable () -> Unit,
    todoSettings: @Composable () -> Unit,
    settingsSwitch: @Composable (Boolean, (Boolean) -> Unit) -> Unit,
    calendarIcsPath: String? = null
) {
    when (targetDest) {
        Destination.CourseSchedule -> WeeklyScheduleScreen(
            onNavigate = onNavigate,
            onBack = onBack,
            onNavHideFractionChanged = onNavHideFractionChanged,
            viewModel = koinViewModel(viewModelStoreOwner = mainScreenViewModelStoreOwner)
        )
        Destination.Settings -> SettingsScreen(
            onNavigate = onNavigate,
            onBack = onBack,
            todoSettings = todoSettings,
            settingsSwitch = settingsSwitch,
            viewModel = koinViewModel(viewModelStoreOwner = mainScreenViewModelStoreOwner)
        )
        Destination.TodaySchedule -> androidx.compose.runtime.CompositionLocalProvider(
            LocalViewModelStoreOwner provides mainScreenViewModelStoreOwner
        ) { agenda() }
        Destination.DayPlan -> overview()
        Destination.ManageCourseTables -> ManageCourseTablesScreen(onBack)
        Destination.CourseTableConversion -> CourseTableConversionScreen(onNavigate, onBack, calendarIcsPath = calendarIcsPath)
        Destination.NotificationSettings -> NotificationSettingsScreen(onBack)
        Destination.HolidayDateSettings -> HolidayDateSettingsScreen(onBack)
        Destination.MoreOptions -> MoreOptionsScreen(onNavigate, onBack)
        Destination.OpenSourceLicenses -> OpenSourceLicensesScreen(onBack)
        Destination.QuickActions -> QuickActionsScreen(onNavigate, onBack)
        Destination.TweakSchedule -> TweakScheduleScreen(onBack)
        Destination.CourseManagementList -> CourseNameListScreen(onNavigate, onBack)
        Destination.StyleSettings -> StyleSettingsScreen(onBack)
        Destination.QuickDelete -> QuickDeleteScreen(onBack)
        Destination.ThemeSettings -> ThemeSettingsScreen(onBack)
        Destination.BackupAndRestore -> BackupScreen(onBack)
        Destination.LanguageSettings -> LanguageSettingScreen(onBack)

        Destination.TimeScheduleManagement -> TimeScheduleManagementScreen(
            onBack = onBack,
            onEditSingleSchedule = { tableId, isPublic, copyFromId ->
                onNavigate(Destination.SingleScheduleEdit(tableId, isPublic, copyFromId))
            },
            onEditComboSchedule = { comboId, copyFromId ->
                onNavigate(Destination.ComboScheduleEdit(comboId, copyFromId))
            }
        )

        // 单一/公共作息编辑页面路由
        is Destination.SingleScheduleEdit -> SingleScheduleEditScreen(
            tableId = targetDest.tableId,
            isPublic = targetDest.isPublic,
            copyFromId = targetDest.copyFromId,
            onBack = onBack
        )

        // 组合作息编辑页面路由
        is Destination.ComboScheduleEdit -> ComboScheduleEditScreen(
            comboId = targetDest.comboId,
            copyFromId = targetDest.copyFromId,
            onBack = onBack
        )

        is Destination.AddEditCourse -> AddEditCourseScreen(
            onBack, targetDest.courseId
        )
        is Destination.CourseManagementDetail -> CourseInstanceListScreen(
            targetDest.courseName, onBack, onNavigate
        )
    }
}

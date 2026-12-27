package com.xingheyuzhuan.shiguangschedule

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xingheyuzhuan.shiguangschedule.agenda.*
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.data.db.widget.WidgetCourse
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.*
import com.xingheyuzhuan.shiguangschedule.data.repository.*
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
import com.xingheyuzhuan.shiguangschedule.ui.theme.*
import com.xingheyuzhuan.shiguangschedule.windows.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.koin.mp.KoinPlatform
import org.koin.compose.viewmodel.koinViewModel
import com.xingheyuzhuan.shiguangschedule.ui.settings.course.AddEditCourseViewModel
import org.jetbrains.skia.Image
import java.awt.Frame
import java.awt.Dimension
import java.awt.SystemTray
import java.awt.EventQueue
import java.awt.TrayIcon
import java.awt.PopupMenu
import java.awt.MenuItem
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.io.File
import java.nio.file.Files
import java.time.*
import java.util.Locale
import javax.swing.Timer

internal val windowsTabs = linkedMapOf(
    Destination.TodaySchedule to "日程", Destination.CourseSchedule to "课程表",
    Destination.DayPlan to "总览", Destination.Settings to "设置"
)
private val tabKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four)
internal fun windowsTabForKey(key: Key): Destination? =
    windowsTabs.keys.elementAtOrNull(tabKeys.indexOf(key))

internal fun windowsStartupPage(setting: String?) =
    if (setting == StartScreen.COURSE_SCHEDULE.value) Destination.CourseSchedule else Destination.TodaySchedule

internal fun windowsRowDestination(key: String): Destination? = when {
    key.startsWith("t-") && key.drop(2).toLongOrNull()?.let { it > 0 } == true -> Destination.TodaySchedule
    key.startsWith("c-") && key.length > 2 -> Destination.AddEditCourse(key.drop(2))
    else -> null
}

internal fun windowsWindowShortcut(
    event: KeyEvent, add: () -> Unit, search: () -> Unit, select: (Destination) -> Unit
): Boolean {
    if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed) return false
    when (event.key) {
        Key.N -> add()
        Key.F -> search()
        else -> select(windowsTabForKey(event.key) ?: return false)
    }
    return true
}

fun runWindows(args: Array<String>) {
    val command = args.firstOrNull() ?: "open"
    val instance = SingleInstance.acquire(command) ?: return
    try {
        val language = WindowsPrefs.get("language","")
        if (language.isNotBlank()) Locale.setDefault(Locale.forLanguageTag(language))
        com.sun.jna.platform.win32.Shell32.INSTANCE.SetCurrentProcessExplicitAppUserModelID(com.sun.jna.WString("ChickenDay.Desktop"))
        initKoin()
        val koin = KoinPlatform.getKoin()
        val recovery = DesktopImportRecovery(dataRoot)
        // A native import may contain a course-only import. Replay that inner journal first.
        val cloud = if (recovery.recoverCourses { koin.recoverCourseImports() }) {
            DesktopCloudSync(DesktopTodoStore(koin.get<AppStorage>().getDatabasePath("todo_database")), recovery)
        } else null
        try {
        if (recovery.available) koin.get<WidgetDataSynchronizer>().startSync()
        val commands = Channel<String>(Channel.UNLIMITED)
        instance.listen { commands.trySend(it) }
        val iconUrl = requireNotNull(WindowsPrefs::class.java.getResource("/chicken.png"))
        val logo = Image.makeFromEncoded(iconUrl.readBytes()).toComposeImageBitmap()
        application {
            val warning by recovery.warning.collectAsState()
            if (cloud == null || warning != null) {
                // Never start the tray, widget, command handlers or mutating screens in safe mode.
                Window(onCloseRequest = ::exitApplication, title = "鸡的一日 · 数据恢复",
                    icon = BitmapPainter(logo), state = rememberWindowState(width = 640.dp, height = 520.dp)) {
                    val frame = window
                    LaunchedEffect(frame) {
                        for (ignored in commands) {
                            frame.extendedState = Frame.NORMAL
                            frame.toFront()
                        }
                    }
                    DesktopRecoveryNotice(checkNotNull(warning), dataRoot, ::exitApplication)
                }
                return@application
            }
            DisposableEffect(cloud) {
                val events = WindowsSyncEvents(cloud::setAwake, cloud::requestSync)
                onDispose { events.close() }
            }
            val loadedSettings by remember { koin.get<AppSettingsRepository>().getAppSettings() }.collectAsState(null)
            val appSettings = loadedSettings ?: AppSettingsModel()
            val prefVersion by WindowsPrefs.changes.collectAsState()
            val scope = rememberCoroutineScope()
            val stack = remember { mutableStateListOf<Destination>(Destination.TodaySchedule) }
            val courseExit = remember { DesktopCourseExit() }
            fun navigate(target: Destination) {
                if (target.isMainScreen) stack.clear()
                if (stack.lastOrNull()!=target) stack.add(target)
            }
            fun go(target: Destination) = courseExit.leave { navigate(target) }
            fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
            fun backFromWindow() = courseExit.leave(::pop)
            var day by remember { mutableStateOf(LocalDate.now()) }
            var today by remember { mutableStateOf(LocalDate.now()) }
            var systemDark by remember { mutableStateOf(NativeWindow.systemDark()) }
            var systemAccent by remember { mutableLongStateOf(NativeWindow.accent(appSettings.customLightPrimary)) }
            val dark = when(appSettings.themeMode) { AppThemeMode.DARK -> true; AppThemeMode.LIGHT -> false; else -> systemDark }
            val scheme = desktopChickenDayColors(dark,if(appSettings.useDynamicColor) systemAccent else if(dark) appSettings.customDarkPrimary else appSettings.customLightPrimary)
            val trayAvailable = SystemTray.isSupported()
            var visible by remember { mutableStateOf(command!="--tray" || !trayAvailable) }
            var widget by remember { mutableStateOf(WindowsPrefs.getBoolean("widget.open",false)) }
            fun showWidget(show: Boolean) { widget = show; WindowsPrefs.putBoolean("widget.open",show) }
            var newTask by remember { mutableStateOf(false) }
            var newDate by remember { mutableStateOf<String?>(null) }
            var taskId by remember { mutableStateOf<Long?>(null) }
            var searchRequested by remember { mutableStateOf(false) }
            var pendingCompletion by remember { mutableStateOf<Long?>(null) }
            var file by remember { mutableStateOf<File?>(null) }
            var bring by remember { mutableIntStateOf(0) }
            var options by remember { mutableStateOf(false) }
            var mainWindow: Frame? by remember { mutableStateOf(null) }
            fun show() { visible = true; bring++ }
            val quit: () -> Unit = {
                if (courseExit.dirty()) show()
                courseExit.leave { mainWindow?.let { NativeWindow.save(it,"main") }; exitApplication() }
            }
            fun openRow(key: String, fromOverview: Boolean = false) {
                val target = windowsRowDestination(key) ?: return
                show()
                courseExit.leave {
                    if (target == Destination.TodaySchedule) {
                        if (fromOverview && stack.last() == Destination.DayPlan) stack.add(target)
                        else navigate(target)
                        taskId = key.drop(2).toLong()
                    } else navigate(target)
                }
            }
            fun add(date: LocalDate) {
                show()
                courseExit.leave {
                    newDate = date.toString()
                    navigate(Destination.TodaySchedule)
                    newTask = true
                }
            }
            fun addFromPage() = add(if (stack.last() == Destination.DayPlan) day else today)
            fun search() {
                show()
                courseExit.leave {
                    navigate(Destination.TodaySchedule)
                    searchRequested = true
                }
            }
            val dispatch: (String)->Unit = { value ->
                when(value) {
                    "open" -> show()
                    "--tray" -> Unit
                    "toggle" -> if(visible) visible=false else show()
                    "today" -> { show(); go(Destination.TodaySchedule) }
                    "add" -> add(LocalDate.now())
                    "widget" -> showWidget(!widget)
                    "pause" -> WindowsPrefs.putBoolean("paused",!WindowsPrefs.getBoolean("paused",false))
                    "quit" -> quit()
                    else -> if(value.startsWith("chickenday://")) {
                        val fields=value.removePrefix("chickenday://").trimEnd('/').split('/')
                        if(fields.size==3 && fields[1] in setOf("todo","course") && fields[2].matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
                            val id=fields[2]
                            when(fields[0]) {
                                "open" -> if(fields[1]=="todo") openRow("t-$id") else openRow("c-"+id.removeSuffix("-"+id.takeLast(10)))
                                "complete" -> if(fields[1]=="todo") id.toLongOrNull()?.let { pendingCompletion = it; show() }
                                "snooze" -> WindowsPrefs.put("snooze."+fields[1]+"/"+id,Instant.now().plusSeconds(600).epochSecond.toString())
                            }
                        }
                    } else File(value).takeIf { it.isFile }?.let { show(); file=it }
                }
            }
            val currentDispatch by rememberUpdatedState(dispatch)
            DisposableEffect(Unit) {
                val tray = if(trayAvailable) makeTray(iconUrl) { currentDispatch(it) } else null
                Hotkeys.start { currentDispatch(it) }
                onDispose { tray?.let { SystemTray.getSystemTray().remove(it) }; Hotkeys.stop() }
            }
            LaunchedEffect(Unit) {
                if(command=="open" || command=="--tray") {
                    val stored = koin.get<androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>>(
                        org.koin.core.qualifier.named("AppSettings")).data.first()[AppSettingsModel.KEY_START_SCREEN]
                    go(windowsStartupPage(stored))
                }
                if (command !in setOf("open","--tray")) currentDispatch(command)
                for (cmd in commands) currentDispatch(cmd)
            }
            val currentAccentFallback by rememberUpdatedState(appSettings.customLightPrimary)
            LaunchedEffect(visible, widget) {
                while(true) {
                    today=LocalDate.now()
                    if (visible || widget) {
                        val fallback = currentAccentFallback
                        withContext(Dispatchers.IO) {
                            systemDark=NativeWindow.systemDark()
                            systemAccent=NativeWindow.accent(fallback)
                        }
                    }
                    delay(15000)
                }
            }
            val snap by cloud.todos.snapshot.collectAsState()
            LaunchedEffect(pendingCompletion, snap) {
                val id = pendingCompletion ?: return@LaunchedEffect
                if (snap.loaded && snap.visibleTodos().none { it.id == id }) {
                    pendingCompletion = null
                }
            }
            LaunchedEffect(taskId, snap) {
                val id = taskId ?: return@LaunchedEffect
                if (snap.loaded && snap.visibleTodos().none { it.id == id }) {
                    taskId = null
                }
            }
            val courses by key(today) {
                val date = today
                remember(date) {
                    flow<List<WidgetCourse>?> {
                        cloud.exclusive {
                            if (cloud.todos.prepareCalendar(kotlinx.datetime.LocalDate.parse(date.toString()))) {
                                cloud.afterTodoEdit()
                            }
                        }
                        koin.get<WidgetDataSynchronizer>().syncNow()
                        emitAll(koin.get<WidgetRepository>().getWidgetCoursesByDateRange(
                            date.minusDays(1).toString(), date.plusDays(32).toString()))
                    }.retryWhen { cause, _ ->
                        emit(null)
                        Reminders.error.value = cause.message.orEmpty()
                        delay(60_000)
                        true
                    }.flowOn(Dispatchers.IO)
                }.collectAsState(null)
            }
            val zone = java.time.ZoneId.systemDefault()
            val reminders = remember(snap, courses, loadedSettings, prefVersion, today, zone) {
                Reminders.whenLoaded(snap, courses, loadedSettings, zone)
            }
            LaunchedEffect(reminders) {
                if (reminders == null) return@LaunchedEffect
                delay(650)
                withContext(Dispatchers.IO) {
                    do {
                        val result=runCatching { Reminders.apply(reminders) }
                        Reminders.error.value=result.exceptionOrNull()?.message.orEmpty()
                        if(result.isFailure) delay(60000)
                    } while(result.isFailure)
                }
            }
            val lastFocusSyncMs = remember { java.util.concurrent.atomic.AtomicLong(0L) }
            val requestFocusSync: () -> Unit = {
                val now = System.currentTimeMillis()
                val prev = lastFocusSyncMs.get()
                if (now - prev >= 5_000L && lastFocusSyncMs.compareAndSet(prev, now)) {
                    cloud.requestSync()
                }
            }
            val state= rememberWindowState(width=1120.dp,height=740.dp)
            Window(onCloseRequest={ if(trayAvailable && WindowsPrefs.getBoolean("close.tray",true)) { mainWindow?.let { NativeWindow.save(it,"main") }; visible=false } else quit() },
                state=state,title="鸡的一日",icon=BitmapPainter(logo),visible=visible,onPreviewKeyEvent={ event ->
                    if (windowsWindowShortcut(event, ::addFromPage, ::search, ::go)) true
                    else if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && stack.size > 1) {
                        if (courseExit.awaitingConfirmation) courseExit.stay() else backFromWindow()
                        true
                    } else false
                }) {
                val frame=window
                DisposableEffect(frame) {
                    mainWindow=frame
                    frame.minimumSize=Dimension(620,450)
                    NativeWindow.restore(frame,"main")
                    val cleanup = trackWindow(frame, "main", requestFocusSync) { picked -> file = picked }
                    onDispose { cleanup() }
                }
                LaunchedEffect(bring) { if(visible) { frame.extendedState=frame.extendedState and Frame.ICONIFIED.inv(); frame.toFront();frame.requestFocus() } }
                ShiguangScheduleTheme(scheme,dark) {
                    val dest=stack.last()
                    Surface(color=scheme.background) {
                        BoxWithConstraints {
                            val narrow=maxWidth<800.dp
                            Row(Modifier.fillMaxSize()) {
                                Column(Modifier.fillMaxHeight().width(if(narrow) 116.dp else 167.dp).background(scheme.surface).padding(10.dp),
                                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(vertical=12.dp)) {
                                        androidx.compose.foundation.Image(logo,"鸡的一日",Modifier.size(if(narrow) 28.dp else 40.dp))
                                        Text("鸡的一日",fontWeight=FontWeight.Bold,fontSize=if(narrow) 15.sp else 21.sp)
                                    }
                                    windowsTabs.entries.forEachIndexed { i,(page,label) ->
                                        Surface(Modifier.fillMaxWidth().clickable { go(page) },shape=RoundedCornerShape(10.dp),
                                            color=if(page==stack.first()) scheme.primary.copy(alpha=.14f) else scheme.surface) {
                                            Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                                                Text(label,Modifier.weight(1f),fontWeight=if(page==stack.first()) FontWeight.Bold else FontWeight.Normal)
                                                if(!narrow) Text("⌃${i+1}",fontSize=11.sp,color=scheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    TextButton({showWidget(!widget)}) { Text(if(widget)"隐藏小组件" else "桌面小组件") }
                                    TextButton({options=true}) { Text("桌面选项") }
                                }
                                Column(Modifier.weight(1f)) {
                                    Row(Modifier.fillMaxWidth().background(scheme.surface).padding(horizontal=14.dp,vertical=5.dp),
                                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                        if(stack.size>1) TextButton(::backFromWindow) { Text("‹ 返回") }
                                        Text(windowsTabs[stack.first()] ?: "鸡的一日",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=19.sp)
                                        TextButton({search()}) { Text("搜索") }
                                        Button(::addFromPage) { Text("＋ 新增事项") }
                                    }
                                    CompositionLocalProvider(LocalDesktopCourseExit provides courseExit) {
                                        DesktopPage(dest, cloud, day, { day = it }, "", { openRow(it, fromOverview = true) },
                                            ::addFromPage, ::go, ::pop, // in-screen back already checks unsaved edits
                                            newTask, newDate, { newTask = false }, taskId, { taskId = null },
                                            if (searchRequested) 1L else 0L, { options = true }, { searchRequested = false })
                                    }
                                    DesktopCourseExitDialog(courseExit)
                                }
                            }
                        }
                    }
                    if(options) DesktopOptions(cloud,{options=false},{Hotkeys.start { currentDispatch(it) }},{showWidget(true)})
                    pendingCompletion?.let { id ->
                        val item = cloud.todos.snapshot.collectAsState().value.visibleTodos().firstOrNull { it.id == id }
                        if (item != null) androidx.compose.material3.AlertDialog(
                            onDismissRequest = { pendingCompletion = null },
                            title = { androidx.compose.material3.Text("完成待办？") },
                            text = { androidx.compose.material3.Text(item.title) },
                            confirmButton = { androidx.compose.material3.TextButton(onClick = {
                                pendingCompletion = null
                                scope.launch { cloud.exclusive { cloud.todos.complete(id, true); cloud.afterTodoEdit() } }
                            }) { androidx.compose.material3.Text("确认") } },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingCompletion = null }) {
                                androidx.compose.material3.Text("取消")
                            } }
                        )
                    }
                    file?.let { selected-> ImportPrompt(selected,cloud){file=null} }
                }
            }
            if(widget) Window(onCloseRequest={showWidget(false)},title="今日安排 · 鸡的一日",icon=BitmapPainter(logo),
                state=rememberWindowState(width=360.dp,height=450.dp),alwaysOnTop=WindowsPrefs.getBoolean("widget.top",false)) {
                DisposableEffect(window) { window.minimumSize=Dimension(260,200); NativeWindow.restore(window,"widget")
                    val cleanup=trackWindow(window, "widget", requestFocusSync) { file=it;show() };onDispose { cleanup() } }
                ShiguangScheduleTheme(scheme,dark) {
                    Surface { WidgetView(cloud,today,{ openRow(it) },{ add(today) }) }
                }
            }
        }
        } finally { cloud?.close() }
    } finally { instance.close() }
}

@Composable internal fun DesktopPage(dest: Destination,cloud:DesktopCloudSync,day:LocalDate,setDay:(LocalDate)->Unit,
    query:String,open:(String)->Unit,add:()->Unit,go:(Destination)->Unit,back:()->Unit,newTask:Boolean,newDate:String?,
    added:()->Unit,id:Long?,opened:()->Unit,searchSignal:Long,options:()->Unit, onSearchOpened: () -> Unit = {}) {
    val host = LocalViewModelStoreOwner.current
    val root = host ?: remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(root) { onDispose { if (host == null) root.viewModelStore.clear() } }
    val overviewState = rememberSaveableStateHolder()
    key(dest) {
        val child=remember { object : ViewModelStoreOwner { override val viewModelStore=ViewModelStore() } }
        DisposableEffect(child) { onDispose { child.viewModelStore.clear() } }
        CompositionLocalProvider(LocalViewModelStoreOwner provides child) {
            val exit = LocalDesktopCourseExit.current
            if (dest is Destination.AddEditCourse && exit != null) {
                // Resolve against the same keyed owner as AddEditCourseScreen.
                val editor = koinViewModel<AddEditCourseViewModel>()
                DisposableEffect(exit, editor) {
                    exit.dirty = editor::hasUnsavedChanges
                    onDispose { exit.dirty = { false }; exit.stay() }
                }
            }
            ScreenContent(dest,go,back,root,{},agenda={
                DesktopAgendaScreen(cloud,{},requestedTodoId=id,onRequestedTodoOpened=opened,addRequested=newTask,requestedDate=newDate,
                    onAddOpened=added,searchRequested=searchSignal, onSearchOpened=onSearchOpened)
            },overview={
                overviewState.SaveableStateProvider("overview") { DayOverview(cloud,day,setDay,query,open,add) }
            },todoSettings={
                Column {
                    TextButton(options){Text("Windows 桌面与同步配置")}
                    val status by cloud.status.collectAsState()
                    val lastSuccess by cloud.lastSuccess.collectAsState()
                    CloudSettings(cloud.account,status,cloud::syncNow,cloud::logout,{cloud.backupAvailable},
                        {com.xingheyuzhuan.shiguangschedule.tool.exportCopy(cloud.backupPath.toString())},{ bytes ->
                            val f=dataRoot.resolve("cache/conflicts.json");atomicWrite(f){Files.write(it,bytes)}
                            com.xingheyuzhuan.shiguangschedule.tool.exportCopy(f.toString())
                        }, lastSuccess = lastSuccess)
                    DesktopAgendaSettings(cloud)
                }
            },settingsSwitch={checked,change->ChickenDaySettingsToggle(checked,change)},
                calendarIcsPath=dataRoot.resolve("课程表.ics").toString())
        }
    }
}

internal fun makeTray(url:java.net.URL,handle:(String)->Unit):TrayIcon {
    val menu=PopupMenu()
    listOf("打开鸡的一日" to "open","查看今日安排" to "today","快速新增事项" to "add","显示或隐藏主窗口" to "toggle",
        "显示或隐藏小组件" to "widget","暂停或恢复提醒" to "pause","退出应用" to "quit").forEach { (label,action)->
        menu.add(MenuItem(label).apply { addActionListener { handle(action) } })
    }
    return TrayIcon(requireNotNull(javax.imageio.ImageIO.read(url)),"鸡的一日",menu).apply {
        isImageAutoSize=true;addActionListener {handle("open")};SystemTray.getSystemTray().add(this)
    }
}

private fun trackWindow(frame:Frame,key:String,onForeground:()->Unit,pick:(File)->Unit):()->Unit {
    val timer=Timer(380){if(frame.isShowing) NativeWindow.save(frame,key)}.apply {isRepeats=false}
    val listener=object:ComponentAdapter(){override fun componentMoved(e:ComponentEvent){timer.restart()};override fun componentResized(e:ComponentEvent){timer.restart()}}
    frame.addComponentListener(listener)
    val focus = object : java.awt.event.WindowAdapter() {
        override fun windowGainedFocus(event: java.awt.event.WindowEvent) = onForeground()
    }
    frame.addWindowFocusListener(focus)
    val drop=DropTarget(frame,DnDConstants.ACTION_COPY,object:DropTargetAdapter(){
        override fun drop(event:DropTargetDropEvent) {
            if(!event.isDataFlavorSupported(DataFlavor.javaFileListFlavor)){event.rejectDrop();return}
            event.acceptDrop(DnDConstants.ACTION_COPY)
            val file=(event.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)?.filterIsInstance<File>()?.singleOrNull()
            event.dropComplete(file?.isFile==true)
            if(file?.isFile==true)EventQueue.invokeLater { pick(file) }
        }
    },true)
    return {
        timer.stop()
        frame.removeWindowFocusListener(focus)
        frame.removeComponentListener(listener)
        drop.isActive = false
    }
}

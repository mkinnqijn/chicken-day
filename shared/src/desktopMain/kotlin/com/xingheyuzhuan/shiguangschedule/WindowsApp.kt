package com.xingheyuzhuan.shiguangschedule

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xingheyuzhuan.shiguangschedule.agenda.*
import com.xingheyuzhuan.shiguangschedule.cloud.*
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

private val tabs = linkedMapOf(Destination.DayPlan to "日程首页", Destination.CourseSchedule to "课程表",
    Destination.TodaySchedule to "一日安排", Destination.Settings to "设置")

fun runWindows(args: Array<String>) {
    val command = args.firstOrNull() ?: "open"
    val instance = SingleInstance.acquire(command) ?: return
    try {
        val language = WindowsPrefs.get("language","")
        if (language.isNotBlank()) Locale.setDefault(Locale.forLanguageTag(language))
        com.sun.jna.platform.win32.Shell32.INSTANCE.SetCurrentProcessExplicitAppUserModelID(com.sun.jna.WString("ChickenDay.Desktop"))
        initKoin()
        val koin = KoinPlatform.getKoin()
        val cloud = DesktopCloudSync(DesktopTodoStore(koin.get<AppStorage>().getDatabasePath("todo_database")))
        koin.get<WidgetDataSynchronizer>().startSync()
        val commands = Channel<String>(Channel.UNLIMITED)
        instance.listen { commands.trySend(it) }
        val iconUrl = requireNotNull(WindowsPrefs::class.java.getResource("/chicken.png"))
        val logo = Image.makeFromEncoded(iconUrl.readBytes()).toComposeImageBitmap()
        application {
            DisposableEffect(cloud) {
                val events = WindowsSyncEvents(cloud::setAwake, cloud::requestSync)
                onDispose { events.close() }
            }
            val appSettings by remember { koin.get<AppSettingsRepository>().getAppSettings() }.collectAsState(AppSettingsModel())
            val prefVersion by WindowsPrefs.changes.collectAsState()
            val scope = rememberCoroutineScope()
            val stack = remember { mutableStateListOf<Destination>(Destination.DayPlan) }
            fun go(target: Destination) {
                if (target.isMainScreen) stack.clear()
                if (stack.lastOrNull()!=target) stack.add(target)
            }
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
            var searchSignal by remember { mutableLongStateOf(0L) }
            var searchBox by remember { mutableStateOf(false) }
            var query by remember { mutableStateOf("") }
            var file by remember { mutableStateOf<File?>(null) }
            var bring by remember { mutableIntStateOf(0) }
            var options by remember { mutableStateOf(false) }
            var mainWindow: Frame? by remember { mutableStateOf(null) }
            val quit = { mainWindow?.let { NativeWindow.save(it,"main") }; exitApplication() }
            fun show() { visible = true; bring++ }
            fun openRow(key:String) {
                show()
                if (key.startsWith("t-")) { go(Destination.TodaySchedule); taskId = key.drop(2).toLongOrNull() }
                if (key.startsWith("c-")) go(Destination.AddEditCourse(key.drop(2)))
            }
            fun add() { newDate=if(stack.lastOrNull()==Destination.DayPlan) day.toString() else LocalDate.now().toString(); show(); go(Destination.TodaySchedule); newTask=true }
            fun search() {
                if(stack.lastOrNull()==Destination.DayPlan) searchBox=true
                else { go(Destination.TodaySchedule); searchSignal++ }
            }
            val dispatch: (String)->Unit = { value ->
                when(value) {
                    "open" -> show()
                    "--tray" -> Unit
                    "toggle" -> if(visible) visible=false else show()
                    "today" -> { show(); go(Destination.DayPlan); day=LocalDate.now() }
                    "add" -> add()
                    "widget" -> showWidget(!widget)
                    "pause" -> WindowsPrefs.putBoolean("paused",!WindowsPrefs.getBoolean("paused",false))
                    "quit" -> quit()
                    else -> if(value.startsWith("chickenday://")) {
                        val fields=value.removePrefix("chickenday://").trimEnd('/').split('/')
                        if(fields.size==3 && fields[1] in setOf("todo","course") && fields[2].matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
                            val id=fields[2]
                            when(fields[0]) {
                                "open" -> if(fields[1]=="todo") openRow("t-$id") else openRow("c-"+id.removeSuffix("-"+id.takeLast(10)))
                                "complete" -> if(fields[1]=="todo") id.toLongOrNull()?.let { scope.launch { cloud.exclusive { cloud.todos.complete(it,true); cloud.afterTodoEdit() } } }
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
                    if(stored!=null) go(if(stored==StartScreen.COURSE_SCHEDULE.value) Destination.CourseSchedule else Destination.TodaySchedule)
                }
                if (command !in setOf("open","--tray")) currentDispatch(command)
                for (cmd in commands) currentDispatch(cmd)
            }
            LaunchedEffect(Unit) {
                while(true) {
                    today=LocalDate.now()
                    withContext(Dispatchers.IO) { systemDark=NativeWindow.systemDark(); systemAccent=NativeWindow.accent(appSettings.customLightPrimary) }
                    delay(15000)
                }
            }
            val snap by cloud.todos.snapshot.collectAsState()
            val courses by remember(today) { koin.get<WidgetRepository>().getWidgetCoursesByDateRange(today.minusDays(1).toString(),today.plusDays(32).toString()) }.collectAsState(emptyList())
            LaunchedEffect(today) { withContext(Dispatchers.IO) { cloud.todos.prepareCalendar(kotlinx.datetime.LocalDate.parse(today.toString())); koin.get<WidgetDataSynchronizer>().syncNow() } }
            val zone = java.time.ZoneId.systemDefault()
            val reminders = remember(snap,courses,appSettings,prefVersion,today,zone) {
                Reminders.wanted(snap.visibleTodos(),courses,appSettings,zone=zone)
            }
            LaunchedEffect(reminders) {
                delay(650)
                withContext(Dispatchers.IO) {
                    do {
                        val result=runCatching { Reminders.apply(reminders) }
                        Reminders.error.value=result.exceptionOrNull()?.message.orEmpty()
                        if(result.isFailure) delay(60000)
                    } while(result.isFailure)
                }
            }
            val state= rememberWindowState(width=1120.dp,height=740.dp)
            Window(onCloseRequest={ if(trayAvailable && WindowsPrefs.getBoolean("close.tray",true)) { mainWindow?.let { NativeWindow.save(it,"main") }; visible=false } else quit() },
                state=state,title="鸡的一日",icon=BitmapPainter(logo),visible=visible,onPreviewKeyEvent={ event ->
                    if(event.type!=KeyEventType.KeyDown) false
                    else if(event.isCtrlPressed) when(event.key) {
                        Key.N -> {add();true}; Key.F -> {search();true}
                        Key.One,Key.Two,Key.Three,Key.Four -> {go(tabs.keys.elementAt(listOf(Key.One,Key.Two,Key.Three,Key.Four).indexOf(event.key)));true}
                        else -> false
                    } else if(event.key==Key.Escape && (searchBox || stack.size>1)) {
                        if(searchBox){searchBox=false;query=""} else stack.removeAt(stack.lastIndex)
                        true
                    } else false
                }) {
                val frame=window
                DisposableEffect(frame) {
                    mainWindow=frame
                    frame.minimumSize=Dimension(620,450)
                    NativeWindow.restore(frame,"main")
                    val cleanup = trackWindow(frame,"main") { picked->file=picked }
                    val focus = object : java.awt.event.WindowAdapter() {
                        override fun windowGainedFocus(event: java.awt.event.WindowEvent) = cloud.requestSync()
                    }
                    frame.addWindowFocusListener(focus)
                    onDispose {
                        frame.removeWindowFocusListener(focus)
                        cleanup()
                    }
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
                                    tabs.entries.forEachIndexed { i,(page,label) ->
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
                                        if(stack.size>1) TextButton({stack.removeAt(stack.lastIndex)}) { Text("‹ 返回") }
                                        Text(tabs[stack.first()] ?: "鸡的一日",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=19.sp)
                                        TextButton({search()}) { Text("搜索") }
                                        Button({add()}) { Text("＋ 新增事项") }
                                    }
                                    if(searchBox && dest==Destination.DayPlan) {
                                        val focus=remember { FocusRequester() }
                                        OutlinedTextField(query,{query=it},Modifier.fillMaxWidth().padding(horizontal=16.dp).focusRequester(focus),singleLine=true,
                                            placeholder={Text("搜索当天的标题、地点或分组")},trailingIcon={TextButton({searchBox=false;query=""}){Text("关闭")}})
                                        LaunchedEffect(Unit){focus.requestFocus()}
                                    }
                                    DesktopPage(dest, cloud, day, {day=it}, query, ::openRow, ::add, ::go,
                                        { if(stack.size>1)stack.removeAt(stack.lastIndex) },newTask,newDate,{newTask=false},taskId,{taskId=null},searchSignal,{options=true})
                                }
                            }
                        }
                    }
                    if(options) DesktopOptions(cloud,{options=false},{Hotkeys.start { currentDispatch(it) }},{showWidget(true)})
                    file?.let { selected-> ImportPrompt(selected,cloud){file=null} }
                }
            }
            if(widget) Window(onCloseRequest={showWidget(false)},title="今日安排 · 鸡的一日",icon=BitmapPainter(logo),
                state=rememberWindowState(width=360.dp,height=450.dp),alwaysOnTop=WindowsPrefs.getBoolean("widget.top",false)) {
                DisposableEffect(window) { window.minimumSize=Dimension(260,200); NativeWindow.restore(window,"widget")
                    val cleanup=trackWindow(window,"widget"){ file=it;show() };onDispose { cleanup() } }
                ShiguangScheduleTheme(scheme,dark) {
                    Surface { WidgetView(cloud,today,::openRow,::add) }
                }
            }
        }
    } finally { instance.close() }
}

@Composable internal fun DesktopPage(dest: Destination,cloud:DesktopCloudSync,day:LocalDate,setDay:(LocalDate)->Unit,
    query:String,open:(String)->Unit,add:()->Unit,go:(Destination)->Unit,back:()->Unit,newTask:Boolean,newDate:String?,
    added:()->Unit,id:Long?,opened:()->Unit,searchSignal:Long,options:()->Unit) {
    val host = LocalViewModelStoreOwner.current
    val root = host ?: remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(root) { onDispose { if (host == null) root.viewModelStore.clear() } }
    key(dest) {
        val child=remember { object : ViewModelStoreOwner { override val viewModelStore=ViewModelStore() } }
        DisposableEffect(child) { onDispose { child.viewModelStore.clear() } }
        CompositionLocalProvider(LocalViewModelStoreOwner provides child) {
            ScreenContent(dest,go,back,root,{},agenda={
                DesktopAgendaScreen(cloud,{},requestedTodoId=id,onRequestedTodoOpened=opened,addRequested=newTask,requestedDate=newDate,
                    onAddOpened=added,searchRequested=searchSignal)
            },overview={DayOverview(cloud,day,setDay,query,open,add)},todoSettings={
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
            },settingsSwitch={checked,change->ChickenDaySettingsToggle(checked,change)})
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

private fun trackWindow(frame:Frame,key:String,pick:(File)->Unit):()->Unit {
    val timer=Timer(380){if(frame.isShowing) NativeWindow.save(frame,key)}.apply {isRepeats=false}
    val listener=object:ComponentAdapter(){override fun componentMoved(e:ComponentEvent){timer.restart()};override fun componentResized(e:ComponentEvent){timer.restart()}}
    frame.addComponentListener(listener)
    val drop=DropTarget(frame,DnDConstants.ACTION_COPY,object:DropTargetAdapter(){
        override fun drop(event:DropTargetDropEvent) {
            if(!event.isDataFlavorSupported(DataFlavor.javaFileListFlavor)){event.rejectDrop();return}
            event.acceptDrop(DnDConstants.ACTION_COPY)
            val file=(event.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)?.filterIsInstance<File>()?.singleOrNull()
            event.dropComplete(file?.isFile==true)
            if(file?.isFile==true)EventQueue.invokeLater { pick(file) }
        }
    },true)
    return {timer.stop();frame.removeComponentListener(listener);drop.isActive=false}
}

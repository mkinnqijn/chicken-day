package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaCompletionQueue
import androidx.sqlite.driver.NativeSQLiteDriver
import androidx.sqlite.execSQL
import com.xingheyuzhuan.shiguangschedule.agenda.IosAgendaCalendarExporter
import com.xingheyuzhuan.shiguangschedule.agenda.IosAgendaPreferences
import com.xingheyuzhuan.shiguangschedule.agenda.IosAgendaNotifications
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.BackupModule
import com.xingheyuzhuan.shiguangschedule.data.repository.BackupRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.SCHEDULE_STYLE_DATASTORE_FILE_NAME
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.service.IOS_WIDGET_SNAPSHOT_UPDATED
import com.xingheyuzhuan.shiguangschedule.service.IosSyncReceiver
import com.xingheyuzhuan.shiguangschedule.tool.SecureCrypto
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform
import platform.Foundation.NSBundle
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification

internal class IosCloudSync(val todos: IosTodoStore, val todoWidget: IosTodoWidgetSnapshot) {
    private val koin = KoinPlatform.getKoin()
    private val fs = FileSystem.SYSTEM
    private val storage = koin.get<AppStorage>()
    private val root = storage.filesDir / "cloud-v1"
    private val course = CourseRoomSql(koin.get())
    private val style = koin.get<StyleSettingsRepository>()
    private val crypto = koin.get<SecureCrypto>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = MutableStateFlow(
        UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive
    )
    private val background = MutableStateFlow(false)
    private val agendaChanges = Channel<Unit>(Channel.CONFLATED)
    private val lock = Mutex()
    private val agendaNotifications = IosAgendaNotifications()
    val agendaPreferences = IosAgendaPreferences()
    val agendaCalendar = IosAgendaCalendarExporter()
    val agendaBackup = IosAgendaBackup(todos)
    private val report = CloudSyncReport(fs, root / "last-success")
    val status = report.status
    val lastSuccess = report.lastSuccess
    private var viewsRefreshed = false
    val backupPath = root / "chicken-day-before-cloud.zip"
    val backupAvailable get() = fs.exists(backupPath)

    private val api = config()?.let(::SupabaseApi)
    val account: CloudAccount? = api?.let {
        CloudAccount(it, object : CloudSessionVault {
            override suspend fun read() = crypto.readCloudSession()?.let { syncJson.decodeFromString<CloudSession>(it) }
            override suspend fun write(session: CloudSession?) =
                crypto.writeCloudSession(session?.let { syncJson.encodeToString(it) })
        }, object : LocalAccountBinding {
            override suspend fun bind(userId: String): Boolean {
                val path = root / "library-owner"
                if (fs.exists(path)) return fs.read(path) { readUtf8() } == userId
                fs.writeAtomically(path, userId.encodeToByteArray())
                return true
            }
        })
    }

    private val engine = SyncEngine(FileSyncCheckpoint(fs, root / "checkpoint.json"), LibrarySyncStore(
        courses = SqlSyncStore.courses(course),
        todos = SqlSyncStore.todos(todos),
        preferences = CoursePreferencesSync(koin.get(named("AppSettings")), style,
            CloudWallpaperFiles(fs, root / "media", storage.filesDir)),
        backup = ::backup,
        refresh = {
            koin.get<AppSettingsRepository>().repairCourseSelectionAfterCloudMerge()
            refreshViews()
        },
        upload = { hash, bytes ->
            val auth = requireNotNull(account)
            val user = requireNotNull(auth.session.value?.user?.id)
            auth.authorized(user) { requireNotNull(api).uploadWallpaper(user, hash, bytes, it) }
        },
        download = { hash ->
            val auth = requireNotNull(account)
            val user = requireNotNull(auth.session.value?.user?.id)
            auth.authorized(user) { requireNotNull(api).downloadWallpaper(user, hash, it) }
        }
    ))

    private val scheduler = CloudSyncScheduler(scope,
        combine(active, background) { visible, refresh -> visible || refresh }.distinctUntilChanged(), ::performSync)

    init {
        scope.launch {
            refreshAgendaOutput("local data") { todos.refresh() }
            publishAgenda()
            for (change in agendaChanges) publishAgenda()
        }
        if (account != null && api != null) start(account, api) else publishWidgetSession(false)
    }

    private fun publishWidgetSession(signedIn: Boolean) {
        val group = NSBundle.mainBundle.objectForInfoDictionaryKey("ScheduleAppGroup") as? String ?: return
        val defaults = platform.Foundation.NSUserDefaults(suiteName = group)
        val key = "chickenday.widget.cloudSignedIn"
        if (defaults.objectForKey(key) != null && defaults.boolForKey(key) == signedIn) return
        defaults.setBool(signedIn, forKey = key)
        NSNotificationCenter.defaultCenter.postNotificationName(IOS_WIDGET_SNAPSHOT_UPDATED, null)
    }

    private fun start(account: CloudAccount, api: SupabaseApi) {
        val notifications = NSNotificationCenter.defaultCenter
        notifications.addObserverForName(UIApplicationDidBecomeActiveNotification, null, null) {
            active.value = true
            requestSync()
            agendaChanges.trySend(Unit)
        }
        notifications.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { active.value = false }
        scope.launch {
            try {
                account.restore()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report.fail(error)
            }
            account.session.map { it?.user?.id }.distinctUntilChanged().collect { user ->
                publishWidgetSession(user != null)
                if (user != null) requestSync()
            }
        }
        scope.launch {
            combine(active, account.session.map { it?.user?.id }.distinctUntilChanged()) { visible, user ->
                user.takeIf { visible }
            }.distinctUntilChanged().collectLatest { user ->
                if (user == null) return@collectLatest
                requestSync()
                launch {
                    while (true) {
                        delay(CLOUD_SYNC_INTERVAL_MINUTES * 60_000)
                        requestSync()
                    }
                }
                watchCloudRealtime(account, api, user, ::requestSync)
            }
        }
        scope.launch { course.changes().collect { requestSync() } }
        scope.launch { todos.snapshot.collect { requestSync() } }
        scope.launch { style.styleFlow.collect { requestSync() } }
        scope.launch { koin.get<AppSettingsRepository>().getAppSettings().collect { requestSync() } }
    }

    fun requestSync() {
        if (account?.session?.value != null) scheduler.request()
    }

    suspend fun runBackgroundRefresh(): Boolean {
        if (account == null) return false
        background.value = true
        return try {
            withTimeoutOrNull(25_000L) { syncNow() } ?: false
        } finally {
            background.value = false
        }
    }

    fun endBackgroundRefresh() {
        background.value = false
    }

    val completion = AgendaCompletionQueue(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { id, checked ->
        todos.complete(id, checked)
        afterTodoEdit()
    }

    fun afterTodoEdit() {
        agendaChanges.trySend(Unit)
    }

    private suspend fun publishAgenda() {
        val visible = todos.snapshot.value.visibleTodos()
        refreshAgendaOutput("widget") { todoWidget.export(visible) }
        refreshAgendaOutput("reminders") { agendaNotifications.refresh(visible) }
        refreshAgendaOutput("calendar") { agendaCalendar.refresh(visible) }
    }

    private suspend fun refreshAgendaOutput(label: String, refresh: suspend () -> Unit) {
        try {
            refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("iOS agenda $label refresh failed: ${error.message}")
        }
    }

    suspend fun syncNow(): Boolean = account != null && scheduler.awaitSync()

    private suspend fun performSync(): Boolean = lock.withLock {
        val auth = account ?: return@withLock false
        report.restoreSuccessTime()
        try {
            auth.restore()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            report.fail(error)
            return@withLock false
        }
        val uid = auth.session.value?.user?.id ?: return@withLock true
        report.sync {
            viewsRefreshed = false
            val conflicts = engine.sync(auth.transport(uid))
            if (!viewsRefreshed) refreshViews()
            conflicts
        }
    }

    private suspend fun refreshViews() {
        koin.get<IosSyncReceiver>().refreshAfterCloudSync()
        todos.refresh()
        publishAgenda()
        NSNotificationCenter.defaultCenter.postNotificationName(IOS_WIDGET_SNAPSHOT_UPDATED, null)
        viewsRefreshed = true
    }

    suspend fun logout() = lock.withLock {
        account?.logout()
        status.value = CloudStatus.Idle
    }

    private suspend fun backup() {
        if (backupAvailable) return
        fs.createDirectories(root)
        val bundle = requireNotNull(koin.get<BackupRepository>().createFullSoftwareBackup(BackupModule.entries))
        val courseFiles = bundle.payloadMap.mapKeys { "${it.key}.cbor" } +
            ("meta.json" to syncJson.encodeToString(bundle.meta).encodeToByteArray())
        val courseZip = ZipUtils.createZip(courseFiles)
        check(courseZip.isNotEmpty())
        val temporaryCourse = root / "courses.snapshot"
        val temporaryTodo = root / "todo.snapshot"
        try {
            fs.delete(temporaryCourse, mustExist = false)
            fs.delete(temporaryTodo, mustExist = false)
            course.transaction { it.query("SELECT count(*) FROM course_tables") }
            NativeSQLiteDriver().open(storage.getDatabasePath("main_app_database")).use { database ->
                database.execSQL("PRAGMA busy_timeout=5000")
                database.prepare("VACUUM INTO ?").use {
                    it.bindText(1, temporaryCourse.toString())
                    it.step()
                }
            }
            NativeSQLiteDriver().open(temporaryCourse.toString()).use { database ->
                database.prepare("PRAGMA integrity_check").use { check(it.step() && it.getText(0) == "ok") }
            }
            todos.backupTo(temporaryTodo.toString())
            val entries = mutableMapOf("courses.zip" to courseZip, "todos.json" to agendaBackup.export(),
                "exact/main_app_database" to readBytes(temporaryCourse), "exact/todo_database" to readBytes(temporaryTodo))
            val dayFiles = listOf(SCHEDULE_STYLE_DATASTORE_FILE_NAME, "datastore/app_settings.preferences_pb") +
                fs.list(storage.filesDir).map { it.name }.filter { it.startsWith("wallpaper_") }
            for (name in dayFiles) {
                val file = storage.filesDir / name
                if (fs.metadataOrNull(file)?.isRegularFile == true) entries["exact/files/$name"] = readBytes(file)
            }
            val zip = ZipUtils.createZip(entries)
            check(zip.isNotEmpty())
            fs.writeAtomically(backupPath, zip)
        } finally {
            fs.delete(temporaryCourse, mustExist = false)
            fs.delete(temporaryTodo, mustExist = false)
        }
    }

    private fun readBytes(path: Path) = fs.read(path) { readByteArray() }

    private fun config(): SupabaseConfig? {
        val bundle = NSBundle.mainBundle
        val url = bundle.objectForInfoDictionaryKey("ChickenSupabaseUrl") as? String ?: return null
        val key = bundle.objectForInfoDictionaryKey("ChickenSupabasePublishableKey") as? String ?: return null
        return if (key.startsWith("sb_publishable_") && url.isNotBlank()) SupabaseConfig(url, key) else null
    }
}

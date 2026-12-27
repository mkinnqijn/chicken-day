package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaCompletionQueue
import androidx.sqlite.SQLiteException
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
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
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
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSNotificationCenter
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorTimedOut
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification

internal fun iosSyncFailureReason(error: Exception): String? = when (error) {
    is LocalAccountMismatch -> "本机资料已绑定另一账号，请使用原账号登录。"
    is SQLiteException -> "无法读写本机数据库，请检查可用存储空间后重试。"
    is SerializationException -> "无法读取同步数据的格式，请检查应用版本后重试。"
    is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException ->
        "连接同步服务超时，请稍后重试。"
    is DarwinHttpRequestException -> when (error.origin.code) {
        NSURLErrorNotConnectedToInternet, NSURLErrorNetworkConnectionLost ->
            "网络已断开，请恢复连接后重试。"
        NSURLErrorTimedOut -> "连接同步服务超时，请稍后重试。"
        NSURLErrorCannotFindHost, NSURLErrorCannotConnectToHost -> "无法连接同步服务，请检查网络后重试。"
        else -> "同步连接失败，请检查网络后重试。"
    }
    else -> null
}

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
    private val applyingRemote = MutableStateFlow(false)
    private var suppressLocalSyncUntilMs: Long = 0L
    private fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
    private val agendaChanges = Channel<Unit>(Channel.CONFLATED)
    private val lock = Mutex()
    private val agendaNotifications = IosAgendaNotifications()
    val agendaPreferences = IosAgendaPreferences()
    val agendaCalendar = IosAgendaCalendarExporter()
    val agendaBackup = IosAgendaBackup(todos)
    private val report = CloudSyncReport(fs, root / "last-success", ::iosSyncFailureReason)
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
        val notifications = NSNotificationCenter.defaultCenter
        notifications.addObserverForName(UIApplicationDidBecomeActiveNotification, null, null) {
            active.value = true
            agendaChanges.trySend(Unit)
            requestSync()
        }
        notifications.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { active.value = false }
        scope.launch {
            refreshAgendaOutput("local data") { todos.refresh() }
            publishAgenda()
            for (change in agendaChanges) publishAgenda()
        }
        if (account != null && api != null) start(account, api)
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun start(account: CloudAccount, api: SupabaseApi) {
        scope.launch {
            try {
                account.restore()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report.fail(error)
            }
            account.session.map { it?.user?.id }.distinctUntilChanged().collect { user ->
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
        scope.launch {
            kotlinx.coroutines.flow.merge(
                course.changes().drop(1),
                todos.snapshot.drop(1),
                style.styleFlow.drop(1),
                koin.get<AppSettingsRepository>().getAppSettings().drop(1)
            )
                .filter { !applyingRemote.value && nowMs() >= suppressLocalSyncUntilMs }
                .debounce(750L)
                .collect {
                    requestSync()
                }
        }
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

    suspend fun snoozeAgendaReminder(id: Long) {
        todos.refresh()
        todos.snapshot.value.todos.firstOrNull { it.id == id }?.let { agendaNotifications.snooze(it) }
    }

    suspend fun changeWidgetCompletion(id: Long, complete: Boolean, token: String): IosWidgetTodoResult {
        val result = applyIosWidgetTodoAction(
            write = {
                if (!complete && token.isBlank()) false
                else todos.updateCompletion(id, complete, token.takeUnless { complete })
            },
            enqueueSync = ::requestSync,
            readback = { refreshAgendaOutput("local data") { todos.refresh() } },
            publish = ::publishAgenda,
            onInterrupted = {
                scope.launch {
                    if (refreshAgendaOutput("local data") { todos.refresh() }) afterTodoEdit()
                }
            }
        )
        // Widget & notification completions run in the background where active == false;
        // perform a bounded sync attempt in the current intent window so the change uploads promptly.
        if (result != IosWidgetTodoResult.StaleRequest && result != IosWidgetTodoResult.Failed && account != null) {
            withTimeoutOrNull(10_000L) {
                lock.withLock { syncLocked() }
            }
        }
        return result
    }

    fun afterTodoEdit() {
        agendaChanges.trySend(Unit)
    }

    private suspend fun publishAgenda(): Boolean {
        val snapshot = todos.snapshot.value
        // A failed database open must not be reconciled as an empty library.
        if (!snapshot.loaded) return false
        val visible = snapshot.visibleTodos()
        return publishIosWidgetAgenda(
            exportWidget = { todoWidget.export(visible) },
            refreshReminders = { agendaNotifications.refresh(visible) },
            refreshCalendar = { agendaCalendar.refresh(snapshot) }
        )
    }

    suspend fun syncNow(): Boolean = account != null && scheduler.awaitSync()

    // A widget action already has its own execution window. It must not flip the
    // BGAppRefresh flag or wait for the foreground-only scheduler to wake up.
    suspend fun refreshCourseWidget(): IosCourseSyncResult = withContext(Dispatchers.IO) {
        refreshIosCourseWidget(lock, ::syncLocked) {
            koin.get<IosSyncReceiver>().refreshAfterCloudSync()
        }
    }

    private suspend fun performSync(): Boolean = account != null && lock.withLock {
        // Keep the scheduler's existing signed-out no-op semantics.
        syncLocked() != IosCourseSyncResult.Failed
    }

    private suspend fun syncLocked(): IosCourseSyncResult {
        val auth = account ?: return IosCourseSyncResult.LocalOnly
        report.restoreSuccessTime()
        try {
            auth.restore()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            report.fail(error)
            return IosCourseSyncResult.Failed
        }
        val uid = auth.session.value?.user?.id ?: return IosCourseSyncResult.LocalOnly
        val synced = report.sync {
            viewsRefreshed = false
            applyingRemote.value = true
            try {
                engine.sync(auth.transport(uid))
            } finally {
                if (viewsRefreshed) suppressLocalSyncUntilMs = nowMs() + 400L
                applyingRemote.value = false
            }
        }
        return if (synced) IosCourseSyncResult.Synced else IosCourseSyncResult.Failed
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

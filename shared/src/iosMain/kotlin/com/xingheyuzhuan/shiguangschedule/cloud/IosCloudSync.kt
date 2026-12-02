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
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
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
    private val active = MutableStateFlow(true)
    private val pending = Channel<Unit>(Channel.CONFLATED)
    private val agendaChanges = Channel<Unit>(Channel.CONFLATED)
    private val lock = Mutex()
    private val agendaNotifications = IosAgendaNotifications()
    val agendaPreferences = IosAgendaPreferences()
    val agendaCalendar = IosAgendaCalendarExporter()
    val agendaBackup = IosAgendaBackup(todos)
    val status = MutableStateFlow<CloudStatus>(CloudStatus.Idle)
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
            koin.get<WidgetDataSynchronizer>().syncNow()
            todos.refresh()
            agendaChanges.trySend(Unit)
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

    init {
        scope.launch {
            refreshAgendaOutput("local data") { todos.refresh() }
            publishAgenda()
            for (change in agendaChanges) publishAgenda()
        }
        if (account != null && api != null) start(account, api)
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
            account.restore()
            combine(active, account.session.map { it?.user?.id }.distinctUntilChanged()) { visible, user ->
                user.takeIf { visible }
            }.distinctUntilChanged().collectLatest { user ->
                if (user == null) return@collectLatest
                requestSync()
                launch {
                    while (true) {
                        delay(30_000)
                        requestSync()
                    }
                }
                launch {
                    while (true) {
                        try {
                            val token = account.accessToken(user)
                            withTimeoutOrNull(5 * 60_000L) { api.realtime(user, token).collect { requestSync() } }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            delay(10_000)
                        }
                    }
                }
                for (ignored in pending) syncNow()
            }
        }
        scope.launch { course.changes().collect { requestSync() } }
        scope.launch { style.styleFlow.collect { requestSync() } }
        scope.launch { koin.get<AppSettingsRepository>().getAppSettings().collect { requestSync() } }
    }

    fun requestSync() { pending.trySend(Unit) }

    val completion = AgendaCompletionQueue(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { id, checked ->
        todos.complete(id, checked)
        afterTodoEdit()
    }

    fun afterTodoEdit() {
        requestSync()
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

    suspend fun syncNow(): Boolean = lock.withLock {
        val auth = account ?: return@withLock false
        val uid = auth.session.value?.user?.id ?: return@withLock false
        status.value = CloudStatus.Working
        try {
            status.value = CloudStatus.Synced(engine.sync(auth.transport(uid)))
            true
        } catch (e: CancellationException) {
            status.value = CloudStatus.Idle
            throw e
        } catch (_: Exception) {
            status.value = CloudStatus.Failed
            false
        }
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

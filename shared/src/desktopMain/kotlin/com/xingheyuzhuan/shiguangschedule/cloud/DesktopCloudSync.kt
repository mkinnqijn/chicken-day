package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaAutoCalendar
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaCalendarExporter
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaPreferences
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.BackupModule
import com.xingheyuzhuan.shiguangschedule.data.repository.BackupRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.SCHEDULE_STYLE_DATASTORE_FILE_NAME
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
import com.xingheyuzhuan.shiguangschedule.tool.SecureCrypto
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import com.xingheyuzhuan.shiguangschedule.windows.DesktopImportRecovery
import com.xingheyuzhuan.shiguangschedule.windows.dataRoot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform

internal class DesktopCloudSync(
    val todos: DesktopTodoStore,
    internal val importRecovery: DesktopImportRecovery = DesktopImportRecovery(dataRoot)
) {
    private val koin = KoinPlatform.getKoin()
    private val fs = FileSystem.SYSTEM
    private val storage = koin.get<AppStorage>()
    private val root = storage.filesDir / "cloud-v1"
    private val course = CourseRoomSql(koin.get())
    private val style = koin.get<StyleSettingsRepository>()
    private val crypto = koin.get<SecureCrypto>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val awake = MutableStateFlow(true)
    private val applyingRemote = MutableStateFlow(false)
    @Volatile
    private var suppressLocalSyncUntilMs: Long = 0L
    private val lock = Mutex()
    val agendaPreferences = DesktopAgendaPreferences()
    val todoWidget = com.xingheyuzhuan.shiguangschedule.windows.WidgetOptions
    val agendaCalendar = DesktopAgendaCalendarExporter()
    val agendaBackup = DesktopAgendaBackup(todos)
    private val autoCalendar = DesktopAgendaAutoCalendar(agendaCalendar::refresh)
    val agendaCalendarWarning = autoCalendar.warning
    private val report = CloudSyncReport(fs, root / "last-success")
    val status = report.status
    val lastSuccess = report.lastSuccess
    private var viewsRefreshed = false
    val backupPath = root / "chicken-day-before-cloud.zip"
    val backupAvailable get() = fs.exists(backupPath)

    private val api = config()?.let(::SupabaseApi)
    val account: CloudAccount? = api?.let {
        CloudAccount(it, object : CloudSessionVault {
            override suspend fun read() = crypto.readCloudSession()?.let { runCatching { syncJson.decodeFromString<CloudSession>(it) }.getOrNull() }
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

    internal val library = LibrarySyncStore(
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
    )
    private val engine = SyncEngine(FileSyncCheckpoint(fs, root / "checkpoint.json"), library)

    private val scheduler by lazy { CloudSyncScheduler(scope, awake, ::performSync) }

    internal suspend fun <T> exclusive(action: suspend () -> T): T = lock.withLock {
        importRecovery.checkWritable()
        action()
    }

    init {
        val recovered = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            com.xingheyuzhuan.shiguangschedule.windows.DesktopBackup.recoverInterrupted(this@DesktopCloudSync) &&
                importRecovery.checkTodoDatabase { todos.refresh() }
        }
        if (recovered) {
            scope.launch { publishAgenda() }
            if (account != null && api != null) start(account, api)
        }
    }

    private fun start(account: CloudAccount, api: SupabaseApi) {
        scope.launch {
            try {
                account.restore()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report.fail(error)
            }
            combine(awake, account.session.map { it?.user?.id }.distinctUntilChanged()) { running, user ->
                user.takeIf { running }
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
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            merge(
                course.changes().drop(1),
                todos.snapshot.drop(1),
                style.styleFlow.drop(1),
                koin.get<AppSettingsRepository>().getAppSettings().drop(1)
            )
                .filter { !applyingRemote.value && System.currentTimeMillis() >= suppressLocalSyncUntilMs }
                .debounce(750L)
                .collect {
                    requestSync()
                }
        }
    }

    fun close() {
        scope.cancel()
        todos.close()
    }

    fun requestSync() {
        if (importRecovery.available && account?.session?.value != null) scheduler.request()
    }

    fun setAwake(value: Boolean) {
        awake.value = value
        if (value) requestSync()
    }

    suspend fun afterTodoEdit(): Boolean = publishAgenda()

    private suspend fun publishAgenda() = autoCalendar.refresh { todos.snapshot.value.visibleTodos() }

    suspend fun syncNow(): Boolean = importRecovery.available && account != null && scheduler.awaitSync()

    private suspend fun performSync(): Boolean = lock.withLock {
        // A request queued before import must recheck after waiting for its mutex.
        if (!importRecovery.available) return@withLock false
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
        val uid = auth.session.value?.user?.id ?: return@withLock false
        report.sync {
            viewsRefreshed = false
            applyingRemote.value = true
            try {
                engine.sync(auth.transport(uid))
            } finally {
                if (viewsRefreshed) suppressLocalSyncUntilMs = System.currentTimeMillis() + 400L
                applyingRemote.value = false
            }
        }
    }

    private suspend fun refreshViews() {
        koin.get<WidgetDataSynchronizer>().syncNow()
        todos.refresh()
        publishAgenda()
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
            BundledSQLiteDriver().open(storage.getDatabasePath("main_app_database")).use { database ->
                database.execSQL("PRAGMA busy_timeout=5000")
                database.prepare("VACUUM INTO ?").use {
                    it.bindText(1, temporaryCourse.toString())
                    it.step()
                }
            }
            BundledSQLiteDriver().open(temporaryCourse.toString()).use { database ->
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
        return com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs.cloudConfig()
    }
}

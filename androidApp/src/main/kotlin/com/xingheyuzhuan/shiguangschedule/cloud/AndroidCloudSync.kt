package com.xingheyuzhuan.shiguangschedule.cloud

import com.nevoit.cresto.data.todo.isLibraryProtected
import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nevoit.cresto.data.todo.TodoDatabase
import com.nevoit.cresto.data.todo.reminder.TodoAlarmScheduler
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.xingheyuzhuan.shiguangschedule.BuildConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.sync.SyncManager
import com.xingheyuzhuan.shiguangschedule.widget.updateAllWidgets
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.koin.core.context.GlobalContext
import org.koin.core.qualifier.named
import java.io.File
import java.util.concurrent.TimeUnit

internal class AndroidCloudSync(private val app: Application, config: SupabaseConfig) {
    private val koin = GlobalContext.get()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val root = File(app.noBackupFilesDir, "cloud-v1")
    private val fs = FileSystem.SYSTEM
    private val appStorage = koin.get<AppStorage>()
    private val courseDb = koin.get<MainAppDatabase>()
    private val courseSql = CourseRoomSql(courseDb)
    private val todoDb = koin.get<TodoDatabase>()
    private val style = koin.get<StyleSettingsRepository>()
    private val vault = AndroidCloudVault(root)
    private val api = SupabaseApi(config)
    private val syncLock = Mutex()
    private val foreground = MutableStateFlow(false)
    private val validated = MutableStateFlow<Network?>(null)
    private val applyingRemote = MutableStateFlow(false)
    @Volatile
    private var suppressLocalSyncUntilMs: Long = 0L
    val account = CloudAccount(api, vault, vault)
    private val report = CloudSyncReport(fs, File(root, "last-success").toOkioPath())
    val status = report.status
    val lastSuccess = report.lastSuccess
    @Volatile
    private var viewsRefreshed = false
    val preMergeBackup = AndroidSyncBackup(app, appStorage, koin.get(), koin.get(), root)
    private val workManager by lazy { WorkManager.getInstance(app) }

    private val engine = SyncEngine(FileSyncCheckpoint(fs, File(root, "checkpoint.json").toOkioPath()),
        LibrarySyncStore(
            courses = SqlSyncStore.courses(courseSql),
            todos = SqlSyncStore.todos(TodoRoomSql(todoDb) { reminders ->
                koin.get<TodoAlarmScheduler>().reconcile(reminders) {
                    todoDb.todoDao().getTodoWithSubTodosByIdSnapshot(it)?.todoItem
                }
            }),
            preferences = CoursePreferencesSync(koin.get(named("AppSettings")), style,
                CloudWallpaperFiles(fs, File(root, "media").toOkioPath(), appStorage.filesDir)),
            backup = preMergeBackup::create,
            refresh = {
                koin.get<AppSettingsRepository>().repairCourseSelectionAfterCloudMerge()
                refreshViews()
            },
            upload = { hash, bytes ->
                val uid = requireNotNull(account.session.value?.user?.id)
                account.authorized(uid) { api.uploadWallpaper(uid, hash, bytes, it) }
            },
            download = { hash ->
                val uid = requireNotNull(account.session.value?.user?.id)
                account.authorized(uid) { api.downloadWallpaper(uid, hash, it) }
            }
        ))

    private val scheduler = CloudSyncScheduler(scope, perform = ::performSync)

    fun start() {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) { foreground.value = ++started > 0 }
            override fun onActivityStopped(activity: Activity) { foreground.value = --started > 0 }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        connectivity.activeNetwork?.let { active ->
            if (connectivity.getNetworkCapabilities(active)
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            ) {
                validated.value = active
            }
        }
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                        if (validated.getAndUpdate { network } != network) requestSync()
                    } else {
                        validated.compareAndSet(network, null)
                    }
                }
                override fun onLost(network: Network) {
                    validated.compareAndSet(network, null)
                }
            })
        scope.launch {
            try {
                account.restore()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report.fail(error)
            }
            account.session.map { it?.user?.id }.distinctUntilChanged().collect { uid ->
                if (uid == null) {
                    workManager.cancelUniqueWork(PERIODIC)
                    workManager.cancelUniqueWork(RECONNECT)
                } else {
                    // Android's minimum periodic WorkManager interval is 15 minutes.
                    val interval = CLOUD_SYNC_INTERVAL_MINUTES.coerceAtLeast(15L)
                    workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                        PeriodicWorkRequestBuilder<CloudSyncWorker>(interval, TimeUnit.MINUTES)
                            .setConstraints(network).build())
                    requestSync()
                }
            }
        }
        scope.launch {
            combine(foreground, account.session.map { it?.user?.id }.distinctUntilChanged()) { active, uid ->
                uid.takeIf { active }
            }.distinctUntilChanged().collectLatest { uid ->
                if (uid == null) return@collectLatest
                requestSync()
                watchCloudRealtime(account, api, uid, ::requestSync)
            }
        }
        scope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            merge(
                courseSql.changes().drop(1),
                todoDb.invalidationTracker.createFlow("todo_items", "sub_todo_items", "repeat_rules", "todo_groups").drop(1),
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

    fun requestSync() {
        if (account.session.value == null) return
        if (validated.value != null) {
            scheduler.request()
        } else {
            workManager.enqueueUniqueWork(RECONNECT, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<CloudSyncWorker>().setConstraints(network).build())
        }
    }

    suspend fun syncNow(): Boolean = scheduler.awaitSync()

    private suspend fun performSync(): Boolean {
        val result = syncForWidget()
        if (result == WidgetCloudResult.Synced && viewsRefreshed) updateAllWidgets(app)
        return result != WidgetCloudResult.Failed
    }

    internal suspend fun syncForWidget(): WidgetCloudResult = syncLock.withLock {
        report.restoreSuccessTime()
        try {
            account.restore()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            report.fail(error)
            return@withLock WidgetCloudResult.Failed
        }
        val uid = account.session.value?.user?.id ?: return@withLock WidgetCloudResult.LocalOnly
        val synced = report.sync {
            viewsRefreshed = false
            applyingRemote.value = true
            try {
                engine.sync(account.transport(uid))
            } finally {
                if (viewsRefreshed) suppressLocalSyncUntilMs = System.currentTimeMillis() + 400L
                applyingRemote.value = false
            }
        }
        if (synced) WidgetCloudResult.Synced else WidgetCloudResult.Failed
    }

    private suspend fun refreshViews() {
        koin.get<WidgetDataSynchronizer>().syncNow(notifyCompletion = false)
        koin.get<SyncManager>().scheduleCourseAlarms()
        TodayTodoWidgetRefresh.request(app, "cloud_sync")
        viewsRefreshed = true
    }

    suspend fun clearLocalStateForDataWipe() = syncLock.withLock {
        account.logout()
        workManager.cancelUniqueWork(PERIODIC)
        workManager.cancelUniqueWork(RECONNECT)
        File(root, "checkpoint.json").delete()
        File(root, "last-success").delete()
        status.value = CloudStatus.Idle
    }

    suspend fun logout() = syncLock.withLock {
        account.logout()
        status.value = CloudStatus.Idle
    }

    companion object {
        private const val RECONNECT = "chicken-cloud-reconnect"
        private const val PERIODIC = "chicken-cloud-catch-up"
        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun create(app: Application): AndroidCloudSync? {
            if (BuildConfig.CHICKEN_SUPABASE_URL.isBlank() || BuildConfig.CHICKEN_SUPABASE_PUBLISHABLE_KEY.isBlank()) return null
            return AndroidCloudSync(app, SupabaseConfig(BuildConfig.CHICKEN_SUPABASE_URL,
                BuildConfig.CHICKEN_SUPABASE_PUBLISHABLE_KEY))
        }
    }
}

class CloudSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (applicationContext.isLibraryProtected()) return Result.retry()
        val cloud = (applicationContext as? com.xingheyuzhuan.shiguangschedule.MyApplication)?.cloudSync
        return if (cloud == null || cloud.syncNow()) {
            Result.success()
        } else if (runAttemptCount >= 3) {
            Result.failure()
        } else {
            Result.retry()
        }
    }
}

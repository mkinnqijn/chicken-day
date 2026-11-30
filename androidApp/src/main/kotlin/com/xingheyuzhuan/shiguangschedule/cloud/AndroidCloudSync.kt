package com.xingheyuzhuan.shiguangschedule.cloud

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.util.Log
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
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.xingheyuzhuan.shiguangschedule.BuildConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    val account = CloudAccount(api, vault, vault)
    val status = MutableStateFlow<CloudStatus>(CloudStatus.Idle)
    val preMergeBackup = AndroidSyncBackup(app, appStorage, koin.get(), koin.get(), root)
    private val workManager by lazy { WorkManager.getInstance(app) }

    private val engine = SyncEngine(FileSyncCheckpoint(fs, File(root, "checkpoint.json").toOkioPath()),
        LibrarySyncStore(
            courses = SqlSyncStore.courses(courseSql),
            todos = SqlSyncStore.todos(TodoRoomSql(todoDb)),
            preferences = CoursePreferencesSync(koin.get(named("AppSettings")), style,
                CloudWallpaperFiles(fs, File(root, "media").toOkioPath(), appStorage.filesDir)),
            backup = preMergeBackup::create,
            refresh = {
                koin.get<WidgetDataSynchronizer>().syncNow()
                TodayTodoWidgetRefresh.request(app, "cloud_sync")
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
        app.getSystemService(ConnectivityManager::class.java)
            .registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = requestSync()
            })
        scope.launch {
            restore()
            account.session.map { it?.user?.id }.distinctUntilChanged().collect { uid ->
                if (uid == null) {
                    workManager.cancelUniqueWork(PERIODIC)
                    workManager.cancelUniqueWork(IMMEDIATE)
                } else {
                    workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                        PeriodicWorkRequestBuilder<CloudSyncWorker>(15, TimeUnit.MINUTES)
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
                var retryDelay = 2_000L
                while (isActive) {
                    try {
                        val token = account.accessToken(uid)
                        withTimeoutOrNull(45_000L) {
                            api.realtime(uid, token).collect {
                                retryDelay = 2_000L
                                requestSync()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Realtime is a hint; the worker still performs the next incremental pull.
                        delay(retryDelay)
                        retryDelay = (retryDelay * 2).coerceAtMost(45_000L)
                    }
                    requestSync()
                }
            }
        }
        scope.launch {
            courseSql.changes().collect { requestSync() }
        }
        scope.launch {
            todoDb.invalidationTracker.createFlow("todo_items", "sub_todo_items", "repeat_rules", "todo_groups")
                .collect { requestSync() }
        }
        scope.launch { style.styleFlow.collect { requestSync() } }
        scope.launch { koin.get<com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository>()
            .getAppSettings().collect { requestSync() } }
    }

    suspend fun restore() = withContext(Dispatchers.IO) { account.restore() }

    fun requestSync() {
        if (account.session.value == null) return
        workManager.enqueueUniqueWork(IMMEDIATE, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<CloudSyncWorker>().setConstraints(network).build())
    }

    suspend fun syncNow(): Boolean = withContext(Dispatchers.IO) {
        syncLock.withLock {
            try {
                restore()
                val uid = account.session.value?.user?.id ?: return@withLock true
                status.value = CloudStatus.Working
                val cloud = object : CloudTransport {
                    override suspend fun pull(after: Long, limit: Int) = account.authorized(uid) { token ->
                        api.transport { token }.pull(after, limit)
                    }

                    override suspend fun push(deviceId: String, batch: CloudBatch) = account.authorized(uid) { token ->
                        api.transport { token }.push(deviceId, batch)
                    }
                }
                status.value = CloudStatus.Synced(engine.sync(cloud))
                true
            } catch (e: CancellationException) {
                status.value = CloudStatus.Idle
                throw e
            } catch (e: Exception) {
                Log.w("ChickenCloud", "Cloud sync paused (${e::class.simpleName})")
                status.value = CloudStatus.Failed
                false
            }
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        syncLock.withLock {
            account.logout()
            status.value = CloudStatus.Idle
        }
    }

    companion object {
        private const val IMMEDIATE = "chicken-cloud-sync"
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
        val cloud = (applicationContext as? com.xingheyuzhuan.shiguangschedule.MyApplication)?.cloudSync
        return if (cloud == null || cloud.syncNow()) Result.success() else Result.retry()
    }
}

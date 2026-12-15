package com.xingheyuzhuan.shiguangschedule.cloud

import com.nevoit.cresto.data.todo.isLibraryProtected
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xingheyuzhuan.shiguangschedule.MyApplication
import com.xingheyuzhuan.shiguangschedule.data.sync.SyncManager
import com.xingheyuzhuan.shiguangschedule.widget.updateAllWidgets
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
import com.xingheyuzhuan.shiguangschedule.widget.WidgetSyncFeedback
import com.xingheyuzhuan.shiguangschedule.widget.WidgetSyncPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext

class CloudSyncWidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (app.isLibraryProtected()) return
        if (!WidgetSyncFeedback.markQueued(app)) return
        val pending = goAsync()
        try {
            val operation = WorkManager.getInstance(app).enqueueUniqueWork(
                "chicken-course-widget-refresh", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<CourseWidgetSyncWorker>().build()
            )
            val future = operation.result
            future.addListener({
                try {
                    future.get()
                } catch (_: Exception) {
                    WidgetSyncFeedback.publish(app, WidgetSyncPhase.Failed)
                } finally {
                    pending.finish()
                }
            }, { it.run() })
        } catch (_: Exception) {
            WidgetSyncFeedback.publish(app, WidgetSyncPhase.Failed)
            pending.finish()
        }
    }
}

class CourseWidgetSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        if (app.isLibraryProtected()) return Result.retry()
        WidgetSyncFeedback.publish(app, WidgetSyncPhase.Working)
        val cloud = (app as? MyApplication)?.cloudSync
        return try {
            val online = app.getSystemService(ConnectivityManager::class.java)?.let { network ->
                network.getNetworkCapabilities(network.activeNetwork)
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
            val sync: (suspend () -> WidgetCloudResult)? = if (online && cloud != null) {
                { withTimeoutOrNull(30_000L) { cloud.syncForWidget() } ?: WidgetCloudResult.Failed }
            } else null
            val outcome = refreshWidget(sync, render = { updateAllWidgets(app) }) {
                val koin = GlobalContext.get()
                koin.get<WidgetDataSynchronizer>().syncNow(notifyCompletion = false)
                koin.get<SyncManager>().scheduleCourseAlarms()
            }
            WidgetSyncFeedback.publish(app, when (outcome) {
                WidgetCloudResult.Synced -> WidgetSyncPhase.Synced
                WidgetCloudResult.LocalOnly -> WidgetSyncPhase.LocalOnly
                WidgetCloudResult.Failed -> WidgetSyncPhase.Failed
            })
            // A finished attempt (even a reported sync error) must not cancel the next tap.
            Result.success()
        } catch (cancelled: CancellationException) {
            WidgetSyncFeedback.publish(app, WidgetSyncPhase.Failed)
            throw cancelled
        } catch (_: Exception) {
            WidgetSyncFeedback.publish(app, WidgetSyncPhase.Failed)
            Result.success()
        }
    }
}

// WorkManagerHelper.kt
package com.xingheyuzhuan.shiguangschedule.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import com.xingheyuzhuan.shiguangschedule.widget.compact.CompactNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.double_days.DoubleDaysNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.list_vertical.ListVerticalNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.tiny.TinyNativeProvider
import android.content.Context
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.xingheyuzhuan.shiguangschedule.service.CourseNotificationWorker
import com.xingheyuzhuan.shiguangschedule.service.needsCourseCoverage
import java.util.concurrent.TimeUnit

/**
 * 负责调度和取消小组件相关定期任务的通用帮助类。
 */
object WorkManagerHelper {

    private const val UI_UPDATE_WORK_NAME = "WidgetUiUpdateWorker_Periodic"
    private const val FULL_DATA_SYNC_WORK_NAME = "FullDataSyncWorker_Periodic"

    fun schedulePeriodicWork(context: Context) {
        Log.d("WidgetWorkManager", "正在调度小组件定期任务...")

        // 调度小组件UI更新任务 (每15分钟)
        val uiUpdateWorkRequest = PeriodicWorkRequestBuilder<WidgetUiUpdateWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UI_UPDATE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            uiUpdateWorkRequest
        )

        enqueueDaily(context)
    }

    private fun enqueueDaily(context: Context) {
        // KEEP preserves the next run when a frequently edited table emits again.
        val daily = PeriodicWorkRequestBuilder<FullDataSyncWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            FULL_DATA_SYNC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, daily
        )
    }

    internal fun updateDailyCoverage(context: Context, reminders: Boolean) {
        val manager = AppWidgetManager.getInstance(context)
        val widgets = hasActiveProvider { manager.getAppWidgetIds(ComponentName(context, it)) }
        if (needsCourseCoverage(reminders, widgets)) enqueueDaily(context)
        else WorkManager.getInstance(context).cancelUniqueWork(FULL_DATA_SYNC_WORK_NAME)
    }

    internal fun hasActiveProvider(instances: (Class<*>) -> IntArray): Boolean =
        listOf(CompactNativeProvider::class.java, TinyNativeProvider::class.java,
            DoubleDaysNativeProvider::class.java, ListVerticalNativeProvider::class.java)
            .any { instances(it).isNotEmpty() }

    fun cancelAllWork(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        if (hasActiveProvider { manager.getAppWidgetIds(ComponentName(context, it)) }) return
        Log.d("WidgetWorkManager", "正在取消小组件界面定期任务...")
        WorkManager.getInstance(context).cancelUniqueWork(UI_UPDATE_WORK_NAME)
        // The daily data task may still be needed for reminders without widgets.
        CourseNotificationWorker.enqueue(context)
    }
}
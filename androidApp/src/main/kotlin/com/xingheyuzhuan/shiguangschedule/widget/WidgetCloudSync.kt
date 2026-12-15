package com.xingheyuzhuan.shiguangschedule.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.util.Log
import kotlin.math.roundToInt
import com.xingheyuzhuan.shiguangschedule.R
import com.xingheyuzhuan.shiguangschedule.cloud.CloudSyncWidgetReceiver
import com.xingheyuzhuan.shiguangschedule.widget.compact.CompactNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.double_days.DoubleDaysNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.list_vertical.ListVerticalNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.tiny.TinyNativeProvider

internal fun RemoteViews.bindWidgetCloudSync(context: Context, compactHeight: Boolean = false) {
    if (compactHeight) {
        val density = context.resources.displayMetrics.density
        val horizontal = (11 * density).roundToInt()
        val vertical = (5 * density).roundToInt()
        setViewPadding(R.id.widget_cloud_sync, horizontal, vertical, horizontal, vertical)
    }
    WidgetSyncFeedback.bind(context, this, WidgetSyncFeedback.read(context))
    val intent = Intent(context, CloudSyncWidgetReceiver::class.java)
    setOnClickPendingIntent(
        R.id.widget_cloud_sync,
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    )
}


internal enum class WidgetSyncPhase(val icon: Int, val description: Int) {
    Idle(R.drawable.ic_course_widget_sync_idle, R.string.course_widget_sync_idle),
    Queued(R.drawable.ic_widget_sync_pending, R.string.widget_sync_queued),
    Working(R.drawable.ic_widget_sync_pending, R.string.widget_sync_working),
    Synced(R.drawable.ic_widget_sync_done, R.string.widget_sync_done),
    LocalOnly(R.drawable.ic_widget_sync_local, R.string.widget_sync_local),
    Failed(R.drawable.ic_widget_sync_failed, R.string.widget_sync_failed),
}

internal object WidgetSyncFeedback {
    private const val PHASE = "phase"
    private const val UPDATED_AT = "updated_at"
    private val providers = listOf(CompactNativeProvider::class.java, TinyNativeProvider::class.java,
        DoubleDaysNativeProvider::class.java, ListVerticalNativeProvider::class.java)

    private fun preferences(context: Context) =
        context.getSharedPreferences("course_widget_refresh", Context.MODE_PRIVATE)

    @Synchronized
    fun read(context: Context): WidgetSyncPhase {
        val saved = preferences(context)
        val phase = WidgetSyncPhase.entries.firstOrNull { it.name == saved.getString(PHASE, null) }
            ?: return WidgetSyncPhase.Idle
        val busy = phase == WidgetSyncPhase.Queued || phase == WidgetSyncPhase.Working
        val age = System.currentTimeMillis() - saved.getLong(UPDATED_AT, 0)
        return when {
            age !in 0L until 300_000L -> WidgetSyncPhase.Idle
            busy && age >= 120_000L -> WidgetSyncPhase.Failed
            else -> phase
        }
    }

    @Synchronized
    fun markQueued(context: Context): Boolean {
        val current = read(context)
        if (current == WidgetSyncPhase.Working || current == WidgetSyncPhase.Queued) return false
        publish(context, WidgetSyncPhase.Queued)
        return true
    }

    fun bind(context: Context, views: RemoteViews, state: WidgetSyncPhase) {
        views.setImageViewResource(R.id.widget_cloud_sync, state.icon)
        views.setContentDescription(R.id.widget_cloud_sync, context.getString(state.description))
    }

    @Synchronized
    fun publish(context: Context, state: WidgetSyncPhase) {
        preferences(context).edit().putString(PHASE, state.name).putLong(UPDATED_AT, System.currentTimeMillis()).apply()
        try {
            val manager = AppWidgetManager.getInstance(context)
            val ids = providers.flatMap { manager.getAppWidgetIds(ComponentName(context, it)).toList() }.toIntArray()
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.widget_cloud_sync_button)
            bind(context, views, state)
            manager.partiallyUpdateAppWidget(ids, views)
        } catch (failure: Exception) {
            // A launcher may no longer host this instance. Full renders read the persisted status.
            Log.w("CourseWidgetRefresh", "Could not update widget feedback", failure)
        }
    }
}

package com.xingheyuzhuan.shiguangschedule.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.nevoit.cresto.feature.widget.WidgetCloudSession
import com.xingheyuzhuan.shiguangschedule.widget.compact.CompactNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.double_days.DoubleDaysNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.list_vertical.ListVerticalNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.tiny.TinyNativeProvider
import com.xingheyuzhuan.shiguangschedule.R
import com.xingheyuzhuan.shiguangschedule.cloud.CloudSyncWidgetReceiver

internal fun refreshWidgetCloudSync(context: Context) {
    val manager = AppWidgetManager.getInstance(context)
    val layouts = listOf(
        TinyNativeProvider::class.java to R.layout.widget_tiny_native,
        CompactNativeProvider::class.java to R.layout.widget_today_compact_native,
        ListVerticalNativeProvider::class.java to R.layout.widget_list_vertical_native,
        DoubleDaysNativeProvider::class.java to R.layout.widget_double_days_courses_fixed
    )
    for ((provider, layout) in layouts) {
        val ids = manager.getAppWidgetIds(ComponentName(context, provider))
        if (ids.isNotEmpty()) {
            val update = RemoteViews(context.packageName, layout)
            update.bindWidgetCloudSync(context)
            manager.partiallyUpdateAppWidget(ids, update)
        }
    }
}

internal fun RemoteViews.bindWidgetCloudSync(context: Context) {
    val visible = WidgetCloudSession.visible.value
    setViewVisibility(R.id.widget_cloud_sync, if (visible) View.VISIBLE else View.GONE)
    if (!visible) {
        setOnClickPendingIntent(R.id.widget_cloud_sync, null)
        return
    }
    val intent = Intent(context, CloudSyncWidgetReceiver::class.java)
    setOnClickPendingIntent(
        R.id.widget_cloud_sync,
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    )
}

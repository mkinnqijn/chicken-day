package com.xingheyuzhuan.shiguangschedule.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.xingheyuzhuan.shiguangschedule.R
import com.xingheyuzhuan.shiguangschedule.cloud.CloudSyncWidgetReceiver

internal fun RemoteViews.bindWidgetCloudSync(context: Context) {
    val intent = Intent(context, CloudSyncWidgetReceiver::class.java)
    setOnClickPendingIntent(
        R.id.widget_cloud_sync,
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    )
}

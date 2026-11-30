package com.nevoit.cresto.feature.widget

import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

class TodayTodoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayTodoWidget

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        TodayTodoWidgetRefresh.scheduleMidnight(context)
        TodayTodoWidgetRefresh.request(context, "receiver_enabled")
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        TodayTodoWidgetRefresh.cancel(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            TodayTodoWidgetRefresh.ACTION_MIDNIGHT,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                TodayTodoWidgetRefresh.request(context, "receiver_${intent.action}")
                TodayTodoWidgetRefresh.scheduleMidnight(context)
            }
            else -> super.onReceive(context, intent)
        }
    }
}


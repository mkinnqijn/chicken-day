package com.nevoit.cresto.feature.widget

import android.appwidget.AppWidgetManager
import android.content.res.Configuration
import android.os.Bundle

internal data class WidgetLauncherOptions(
    val minWidthDp: Int,
    val maxWidthDp: Int,
    val minHeightDp: Int,
    val maxHeightDp: Int
) {
    fun widthForOrientation(orientation: Int): Int = when (orientation) {
        Configuration.ORIENTATION_LANDSCAPE -> maxWidthDp.takeIf { it > 0 } ?: minWidthDp
        else -> minWidthDp.takeIf { it > 0 } ?: maxWidthDp
    }

    fun heightForOrientation(orientation: Int): Int = when (orientation) {
        Configuration.ORIENTATION_LANDSCAPE -> minHeightDp.takeIf { it > 0 } ?: maxHeightDp
        else -> maxHeightDp.takeIf { it > 0 } ?: minHeightDp
    }
}

internal fun Bundle.toLauncherOptions(): WidgetLauncherOptions = WidgetLauncherOptions(
    minWidthDp = getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
    maxWidthDp = getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
    minHeightDp = getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
    maxHeightDp = getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
)

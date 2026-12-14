package com.xingheyuzhuan.shiguangschedule.cloud

internal enum class WidgetCloudResult { Synced, LocalOnly, Failed }

internal suspend fun refreshWidget(
    sync: (suspend () -> WidgetCloudResult)?,
    refreshLocal: suspend () -> Unit,
): WidgetCloudResult {
    val result = sync?.invoke() ?: WidgetCloudResult.LocalOnly
    if (result != WidgetCloudResult.Synced) refreshLocal()
    return result
}

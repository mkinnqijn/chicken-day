package com.xingheyuzhuan.shiguangschedule.widget

import kotlinx.coroutines.withTimeoutOrNull

// A successfully read empty collection is valid. A timeout must preserve the old RemoteViews.
internal suspend fun <T : Any> readWidgetValue(timeoutMillis: Long, read: suspend () -> T): T? =
    withTimeoutOrNull(timeoutMillis) { read() }

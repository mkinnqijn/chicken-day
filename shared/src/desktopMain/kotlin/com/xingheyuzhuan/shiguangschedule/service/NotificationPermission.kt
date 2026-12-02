package com.xingheyuzhuan.shiguangschedule.service
import com.xingheyuzhuan.shiguangschedule.windows.WindowsRuntime
import kotlinx.coroutines.*
internal suspend fun requestCourseNotificationPermission() = withContext(Dispatchers.IO) {
    runCatching { WindowsRuntime.invoke("permission") in setOf("Enabled", "Unspecified") }.getOrDefault(false)
}

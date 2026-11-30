package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.service.IOS_WIDGET_SNAPSHOT_UPDATED
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.create

@Serializable
private data class WidgetTodo(val id: Long, val title: String, val dueDate: String, val endDate: String,
                             val startTime: String?, val completed: Boolean)

internal class IosTodoWidgetSnapshot {
    private val lock = Mutex()
    private var lastSnapshot: String? = null

    @OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
    suspend fun export(todos: List<IosTodo>) = lock.withLock {
        val group = NSBundle.mainBundle.objectForInfoDictionaryKey("ScheduleAppGroup") as? String ?: return@withLock
        val files = NSFileManager.defaultManager
        val target = files.containerURLForSecurityApplicationGroupIdentifier(group)
            ?.URLByAppendingPathComponent("todo-widget.json") ?: return@withLock
        val items = todos.filter { !it.deleted && it.dueDate != null }.map {
            val dueDate = requireNotNull(it.dueDate)
            WidgetTodo(it.id, it.title, dueDate, it.endDate ?: dueDate, it.startTime, it.completed)
        }
        val snapshot = syncJson.encodeToString(items)
        if (lastSnapshot == snapshot && target.path?.let(files::fileExistsAtPath) == true) return@withLock
        val bytes = snapshot.encodeToByteArray()
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        if (data.writeToURL(target, atomically = true)) {
            lastSnapshot = snapshot
            NSNotificationCenter.defaultCenter.postNotificationName(IOS_WIDGET_SNAPSHOT_UPDATED, null)
        }
    }
}

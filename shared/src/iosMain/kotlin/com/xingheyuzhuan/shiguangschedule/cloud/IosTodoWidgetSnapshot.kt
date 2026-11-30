package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.service.IOS_WIDGET_SNAPSHOT_UPDATED
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter

@Serializable
private data class WidgetTodo(val id: Long, val title: String, val dueDate: String, val endDate: String,
                             val startTime: String?, val completed: Boolean)

internal class IosTodoWidgetSnapshot {
    private val lock = Mutex()
    private var lastSnapshot: String? = null

    @OptIn(ExperimentalForeignApi::class)
    suspend fun export(todos: List<IosTodo>) = lock.withLock {
        val group = NSBundle.mainBundle.objectForInfoDictionaryKey("ScheduleAppGroup") as? String ?: return@withLock
        val groupPath = NSFileManager.defaultManager
            .containerURLForSecurityApplicationGroupIdentifier(group)?.path?.toPath() ?: return@withLock
        val target = groupPath / "todo-widget.json"
        val files = FileSystem.SYSTEM
        val items = todos.filter { !it.deleted && it.dueDate != null }.map {
            val dueDate = requireNotNull(it.dueDate)
            WidgetTodo(it.id, it.title, dueDate, it.endDate ?: dueDate, it.startTime, it.completed)
        }
        val snapshot = syncJson.encodeToString(items)
        if (lastSnapshot == snapshot && files.exists(target)) return@withLock
        files.writeAtomically(target, snapshot.encodeToByteArray())
        lastSnapshot = snapshot
        NSNotificationCenter.defaultCenter.postNotificationName(aName = IOS_WIDGET_SNAPSHOT_UPDATED, `object` = null)
    }
}

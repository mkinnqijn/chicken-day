package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.service.IOS_WIDGET_SNAPSHOT_UPDATED
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSUserDefaults

@Serializable
private data class WidgetTodo(val id: Long, val title: String, val dueDate: String, val endDate: String,
                             val startTime: String?, val endTime: String?, val completed: Boolean,
                             val completedAt: String?, val location: String?, val createdAt: String)

@Serializable
internal data class AgendaWidgetPreferences(val showOverdue: Boolean = false, val overdueLimit: Int = 2)

@Serializable
private data class TodoWidgetPayload(val items: List<WidgetTodo>, val showOverdue: Boolean, val overdueLimit: Int)

internal class IosTodoWidgetSnapshot {
    private val lock = Mutex()
    private var lastSnapshot: String? = null
    private val defaults = NSUserDefaults.standardUserDefaults

    fun widgetPreferences() = AgendaWidgetPreferences(
        defaults.boolForKey("chicken-agenda.widget-overdue"),
        defaults.integerForKey("chicken-agenda.widget-overdue-limit").toInt().takeIf { it in 1..8 } ?: 2
    )

    fun setWidgetPreferences(value: AgendaWidgetPreferences) {
        defaults.setBool(value.showOverdue, forKey = "chicken-agenda.widget-overdue")
        defaults.setInteger(value.overdueLimit.coerceIn(1, 8).toLong(), forKey = "chicken-agenda.widget-overdue-limit")
    }

    @OptIn(ExperimentalForeignApi::class)
    suspend fun export(todos: List<IosTodo>): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val group = NSBundle.mainBundle.objectForInfoDictionaryKey("ScheduleAppGroup") as? String ?: return@withLock false
            val groupPath = NSFileManager.defaultManager
                .containerURLForSecurityApplicationGroupIdentifier(group)?.path?.toPath() ?: return@withLock false
            val target = groupPath / "todo-widget.json"
            val files = FileSystem.SYSTEM
            val cutoff = (kotlin.time.Clock.System.now() - kotlin.time.Duration.parse("3m")).toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault())
            val items = todos.mapNotNull {
                val dueDate = it.dueDate ?: return@mapNotNull null
                if (it.deleted) return@mapNotNull null
                if (it.completed && it.completedAt?.let { stamp ->
                        runCatching { kotlinx.datetime.LocalDateTime.parse(stamp) >= cutoff }.getOrDefault(false)
                    } != true) return@mapNotNull null
                WidgetTodo(it.id, it.title, dueDate, it.endDate ?: dueDate, it.startTime, it.endTime, it.completed, it.completedAt, it.location.takeIf(String::isNotBlank), it.createdAt)
            }
            val settings = widgetPreferences()
            val snapshot = syncJson.encodeToString(TodoWidgetPayload(items, settings.showOverdue, settings.overdueLimit))
            if (lastSnapshot == snapshot && files.exists(target)) return@withLock true
            files.writeAtomically(target, snapshot.encodeToByteArray())
            lastSnapshot = snapshot
            NSNotificationCenter.defaultCenter.postNotificationName(
                aName = IOS_WIDGET_SNAPSHOT_UPDATED,
                `object` = "TodayTodoWidget"
            )
            true
        }
    }
}

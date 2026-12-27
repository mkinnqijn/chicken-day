package com.nevoit.cresto.data.todo.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.feature.detail.DetailActivity
import kotlinx.coroutines.CancellationException
import com.nevoit.cresto.util.NotificationPermissionCompat
import java.time.ZoneId

class TodoAlarmScheduler(
    context: Context
) {
    private val appContext = context.applicationContext
    private val alarmManager = requireNotNull(appContext.getSystemService(AlarmManager::class.java))

    fun schedule(todo: TodoItem) {
        val reminderDateTime = todo.activeReminderTime() ?: return
        val triggerAtMillis = reminderDateTime
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        // The same PendingIntent replaces a previously scheduled trigger, including after an upgrade.
        scheduleAt(todo, triggerAtMillis)
    }

    fun snooze(todo: TodoItem, delayMillis: Long = DEFAULT_SNOOZE_DELAY_MILLIS) {
        if (todo.activeReminderTime() == null) return
        scheduleAt(todo, System.currentTimeMillis() + delayMillis)
    }

    /**
     * Reconcile only reminders changed by a committed write. Unrelated edits and
     * empty cloud merges must not replace an already snoozed alarm.
     */
    suspend fun reconcile(changes: List<TodoReminderChange>, loadTodo: suspend (Int) -> TodoItem?) {
        for (change in changes) {
            try {
                val todo = loadTodo(change.id)
                // Another write can win after the original transaction has committed.
                if (todo?.activeReminderTime() != change.current) continue
                if (change.previous != null) cancel(change.id)
                todo?.let(::schedule)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("TodoAlarmScheduler", "Could not update a stored reminder", failure)
            }
        }
    }

    private fun scheduleAt(todo: TodoItem, triggerAtMillis: Long) {

        if (triggerAtMillis <= System.currentTimeMillis()) return

        val pendingIntent = createPendingIntent(todo)

        // canScheduleExactAlarms() is API 31+; on Android 11 (API 30) exact alarms
        // are always permitted, so fall back to setExactAndAllowWhileIdle directly.
        val needsExactAlarmPermissionCheck =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        if (needsExactAlarmPermissionCheck && !alarmManager.canScheduleExactAlarms()) {
            try {
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(
                        triggerAtMillis,
                        createOpenPendingIntent(todo.id)
                    ),
                    pendingIntent
                )
                return
            } catch (_: SecurityException) {
                // Fall back to the best non-exact alarm Android allows without exact alarm access.
            }

            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
            return
        }

        try {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    fun cancel(todo: TodoItem) {
        cancel(todo.id)
    }

    fun cancel(todoId: Int) {
        if (todoId <= 0) return
        findPendingIntent(todoId)?.let { pendingIntent ->
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
        NotificationManagerCompat.from(appContext).cancel(todoId)
    }

    fun cancelAll(todoIds: Iterable<Int>) {
        todoIds.forEach(::cancel)
    }

    fun hasNotificationPermission(): Boolean {
        return NotificationPermissionCompat.canPostNotifications(appContext)
    }

    private fun createPendingIntent(todo: TodoItem): PendingIntent {
        val intent = Intent(appContext, TodoAlarmReceiver::class.java).apply {
            this.action = ACTION_TODO_REMINDER
            putExtra(EXTRA_REMINDER_TODO_ID, todo.id)
            putExtra(EXTRA_REMINDER_BASE_TIME, todo.activeReminderTime()?.toString())
        }

        return PendingIntent.getBroadcast(
            appContext,
            todo.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun findPendingIntent(todoId: Int): PendingIntent? {
        val intent = Intent(appContext, TodoAlarmReceiver::class.java).apply {
            this.action = ACTION_TODO_REMINDER
        }

        return PendingIntent.getBroadcast(
            appContext,
            todoId,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createOpenPendingIntent(todoId: Int): PendingIntent {
        val intent = Intent(appContext, DetailActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(com.nevoit.cresto.data.todo.EXTRA_TODO_ID, todoId)
        }

        return PendingIntent.getActivity(
            appContext,
            todoId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

}

const val ACTION_TODO_REMINDER = "com.nevoit.cresto.action.TODO_REMINDER"
const val EXTRA_REMINDER_TODO_ID = "extra_reminder_todo_id"
internal const val EXTRA_REMINDER_BASE_TIME = "extra_reminder_base_time"

private const val DEFAULT_SNOOZE_DELAY_MILLIS = 10 * 60 * 1000L

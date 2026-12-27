package com.nevoit.cresto.data.todo.reminder

import android.content.BroadcastReceiver
import android.content.Context
import com.nevoit.cresto.data.todo.isLibraryProtected
import android.content.Intent
import com.nevoit.cresto.data.todo.TodoDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

class TodoBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (context.isLibraryProtected()) return
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != Intent.ACTION_TIME_CHANGED &&
            intent.action != Intent.ACTION_TIMEZONE_CHANGED &&
            intent.action != android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val koin = GlobalContext.getOrNull()
                val database = koin?.get<TodoDatabase>() ?: return@launch
                val scheduler = TodoAlarmScheduler(context)

                database.todoDao()
                    .getReminderTodosSnapshot()
                    .forEach(scheduler::schedule)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep receiver resilient against transient DB/Alarm errors.
            } finally {
                pendingResult.finish()
            }
        }
    }
}

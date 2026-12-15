package com.nevoit.cresto.util

import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.nevoit.cresto.R
import com.nevoit.cresto.data.todo.TodoDatabase
import com.nevoit.cresto.data.todo.reminder.TodoAlarmScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/** The caller must invoke this only in response to explicitly choosing a reminder. */
@Composable
internal fun rememberRequestTodoNotificationPermission(): () -> Unit {
    val context = LocalContext.current.applicationContext
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            // Existing reminders may not have been scheduled while permission was absent.
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val dao = GlobalContext.getOrNull()?.get<TodoDatabase>()?.todoDao() ?: return@launch
                    val scheduler = TodoAlarmScheduler(context)
                    dao.getReminderTodosSnapshot().forEach(scheduler::schedule)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("TodoNotification", "Could not resume reminders", failure)
                }
            }
        } else {
            Toast.makeText(context, R.string.reminder_notification_permission_description, Toast.LENGTH_LONG).show()
        }
    }
    return {
        if (NotificationPermissionCompat.shouldRequestPostNotificationsPermission() &&
            !NotificationPermissionCompat.hasPostNotificationsPermission(context)
        ) launcher.launch(NotificationPermissionCompat.POST_NOTIFICATIONS)
    }
}

package com.xingheyuzhuan.shiguangschedule.service

import com.nevoit.cresto.data.todo.isLibraryProtected
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.toBitmap
import com.xingheyuzhuan.shiguangschedule.MainActivity
import com.xingheyuzhuan.shiguangschedule.R
import com.xingheyuzhuan.shiguangschedule.data.model.AutoControlMode
import com.xingheyuzhuan.shiguangschedule.widget.syncAndUpdateAllWidgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 课程闹钟与模式切换广播接收器。
 */
class CourseAlarmReceiver : BroadcastReceiver(), KoinComponent {

    private val appSettingsRepository: AppSettingsRepository by inject()

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "course_notification_channel"
        const val EXTRA_COURSE_NAME = "course_name"
        const val EXTRA_COURSE_POSITION = "course_position"
        const val EXTRA_COURSE_TEACHER = "extra_course_teacher"
        const val EXTRA_COURSE_ID = "course_id"

        const val EXTRA_DND_ACTION = "extra_dnd_action"
        const val DND_ACTION_START = "dnd_action_start"
        const val DND_ACTION_END = "dnd_action_end"

        const val EXTRA_ALARM_SLOT_ID = "EXTRA_ALARM_SLOT_ID"
        // 覆盖 50001 (DND) 到 50110 (Course Reminders)
        private const val SLOT_START = 50001
        private const val SLOT_END = 50110

        const val ACTION_DISMISS_NOTIFICATION = "com.xingheyuzhuan.shiguangschedule.ACTION_DISMISS_NOTIFICATION"

        private const val ALARM_IDS_PREFS = "alarm_ids_prefs"
        private const val KEY_ACTIVE_ALARM_IDS = "active_alarm_ids"
        private const val TAG = "CourseAlarmReceiver"

        fun toggleMode(context: Context, enableMode: Boolean, modeType: AutoControlMode) {
            val audioManager = context.getSystemService<AudioManager>()
            val notificationManager = context.getSystemService<NotificationManager>()
            if (audioManager == null || notificationManager == null) return
            if (!notificationManager.isNotificationPolicyAccessGranted) return
            val prefs = context.getSharedPreferences("course_mode_owner", Context.MODE_PRIVATE)
            val owned = prefs.getString("mode", null)
            if (owned != null && (!enableMode || owned != modeType.name)) {
                if (owned == AutoControlMode.DND.name &&
                    notificationManager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                if (owned == AutoControlMode.SILENT.name && audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT)
                    audioManager.ringerMode = prefs.getInt("ringer", AudioManager.RINGER_MODE_NORMAL)
                prefs.edit().clear().apply()
            }
            if (!enableMode || owned == modeType.name) return
            when (modeType) {
                AutoControlMode.DND -> {
                    if (notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return
                    notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                }
                AutoControlMode.SILENT -> {
                    val previous = audioManager.ringerMode
                    if (previous == AudioManager.RINGER_MODE_SILENT ||
                        notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return
                    audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
                    prefs.edit().putInt("ringer", previous).apply()
                }
            }
            prefs.edit().putString("mode", modeType.name).apply()
        }
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        context?.let { ctx ->
            if (intent?.action == ACTION_DISMISS_NOTIFICATION) {
                val notifyId = intent.getIntExtra("target_notification_id", -1)
                if (notifyId != -1) {
                    val nm = ctx.getSystemService<NotificationManager>()
                    nm?.cancel(notifyId)
                }
                return
            }

            val slotId = intent?.getIntExtra(EXTRA_ALARM_SLOT_ID, -1) ?: -1
            val dndAction = intent?.getStringExtra(EXTRA_DND_ACTION)

            if (intent?.data != null || (slotId !in SLOT_START..SLOT_END && dndAction.isNullOrEmpty())) {
                Log.d(TAG, "已拦截非法或旧版闹钟。")
                return
            }

            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    if (!dndAction.isNullOrEmpty()) {
                        // The scheduler restores app-owned silence even when a settings read fails.
                        DndSchedulerWorker.enqueueWork(ctx)
                    } else {
                        if (ctx.isLibraryProtected()) return@launch
                        val appSettings = appSettingsRepository.getAppSettingsOnce()
                        if (!appSettings.reminderEnabled) return@launch
                        val isCompatMode = appSettings.compatWearableSync
                        val courseName = intent?.getStringExtra(EXTRA_COURSE_NAME).takeUnless { it.isNullOrEmpty() }
                            ?: ctx.getString(R.string.notification_unknown_course)

                        val position = intent?.getStringExtra(EXTRA_COURSE_POSITION).takeUnless { it.isNullOrEmpty() }
                            ?: ctx.getString(R.string.notification_unknown_position)
                        val teacher = intent?.getStringExtra(EXTRA_COURSE_TEACHER) ?: ""
                        val courseIdString = intent?.getStringExtra(EXTRA_COURSE_ID)

                        if (!courseIdString.isNullOrEmpty()) {
                            showNotification(
                                ctx, slotId, courseIdFromAlarmRow(courseIdString), courseName, position, teacher, isCompatMode
                            )
                            removeAlarmIdFromPrefs(ctx, courseIdString)
                            syncAndUpdateAllWidgets(ctx)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "onReceive 异常", e)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    private fun showNotification(
        context: Context,
        notificationId: Int,
        courseId: String,
        name: String,
        position: String,
        teacher: String,
        isCompatMode: Boolean
    ) {
        val nm = context.getSystemService<NotificationManager>() ?: return

        val alertTitle = context.getString(R.string.notification_title_course_alert)
        val closeActionText = context.getString(R.string.action_close)
        val liveStatusText = context.getString(R.string.notification_live_status_preparing)

        val formattedPosition = context.getString(R.string.course_position_prefix, position)
        val formattedTeacher = if (teacher.isNotBlank()) {
            context.getString(R.string.course_teacher_prefix, teacher)
        } else null

        val bigTextContent = if (formattedTeacher != null) {
            "$formattedPosition\n$formattedTeacher"
        } else {
            formattedPosition
        }

        if (nm.getNotificationChannel(NOTIFICATION_CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                context.getString(R.string.item_course_reminder),
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
        }

        val dismissIntent = Intent(context, CourseAlarmReceiver::class.java).apply {
            action = ACTION_DISMISS_NOTIFICATION
            putExtra("target_notification_id", notificationId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                identifier = notificationId.toString()
            }
        }
        val dismissPI = PendingIntent.getBroadcast(
            context, notificationId, dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bigTextStyle = NotificationCompat.BigTextStyle()
            .setBigContentTitle(name)
            .bigText(bigTextContent)

        val builder = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(ContextCompat.getDrawable(context, R.mipmap.chicken_day_icon)?.toBitmap())
            .setContentTitle(name)
            .setContentText(formattedPosition)
            .setSubText(alertTitle)
            .setStyle(bigTextStyle)

            // 非兼容模式应用
            .setOngoing(!isCompatMode)
            .setAutoCancel(isCompatMode)

            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setShowWhen(true)
            .addAction(0, closeActionText, dismissPI)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, notificationId, Intent(context, MainActivity::class.java).apply {
                        action = MainActivity.OPEN_COURSE_SCHEDULE
                        putExtra(EXTRA_COURSE_ID, courseId)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )

        // Android 16 实时更新特性
        if (Build.VERSION.SDK_INT >= 36) {
            builder.setRequestPromotedOngoing(true)
            builder.setShortCriticalText(liveStatusText)
        }

        nm.notify(notificationId, builder.build())
    }

    private fun removeAlarmIdFromPrefs(context: Context, courseId: String) {
        val sp = context.getSharedPreferences(ALARM_IDS_PREFS, Context.MODE_PRIVATE)
        val currentIds = sp.getStringSet(KEY_ACTIVE_ALARM_IDS, null)?.toMutableSet()
        if (currentIds != null) {
            currentIds.remove(courseId)
            sp.edit { putStringSet(KEY_ACTIVE_ALARM_IDS, currentIds) }
        }
    }
}

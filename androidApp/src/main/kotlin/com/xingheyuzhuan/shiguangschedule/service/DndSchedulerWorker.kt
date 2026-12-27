package com.xingheyuzhuan.shiguangschedule.service

import com.nevoit.cresto.data.todo.isLibraryProtected
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.WorkManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.CoroutineWorker
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkerParameters
import androidx.core.content.getSystemService
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.WidgetRepository
import kotlinx.coroutines.flow.first
import org.koin.android.annotation.KoinWorker
import com.xingheyuzhuan.shiguangschedule.data.model.AutoControlMode
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * WorkManager 用于调度上课时行为模式（勿扰/静音）开启/关闭闹钟的 Worker。
 */
@KoinWorker
class DndSchedulerWorker(
    appContext: Context,
    workerParams: WorkerParameters,
    private val appSettingsRepository: AppSettingsRepository,
    private val widgetRepository: WidgetRepository
) : CoroutineWorker(appContext, workerParams) {

    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val notificationManager = appContext.getSystemService<NotificationManager>()
        ?: throw IllegalStateException("NotificationManager not available")

    companion object {
        const val DND_SCHEDULER_WORK_TAG = "dnd_scheduler_worker_tag"
        private const val TAG = "DndSchedulerWorker"
        private const val DND_SCHEDULER_CHECK_DAYS = 7L
        private val DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

        // 50000 作为基准 ID
        private const val MODE_GUARD = "course-mode-recovery"
        private const val DND_ALARM_ID_BASE = 50000

        fun enqueueWork(context: Context) {
            val workRequest = OneTimeWorkRequestBuilder<DndSchedulerWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .addTag(DND_SCHEDULER_WORK_TAG)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                DND_SCHEDULER_WORK_TAG,
                ExistingWorkPolicy.REPLACE,
                workRequest
            )
            Log.d(TAG, "上课时自动模式调度器已重新排队。")
        }
    }

    override suspend fun doWork(): Result {
        var mode = AutoControlMode.DND
        if (applicationContext.isLibraryProtected()) {
            // A recovery gate must not leave an app-owned silence active after class.
            runCatching { CourseAlarmReceiver.toggleMode(applicationContext, false, mode) }
            return Result.retry()
        }
        return try {
            val settings = appSettingsRepository.getAppSettings().first()
            mode = settings.autoControlMode
            val enabled = canUseCourseMode(
                settings.reminderEnabled, settings.autoModeEnabled,
                notificationManager.isNotificationPolicyAccessGranted,
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            )
            val plan = if (enabled) readPlan() else null
            applyCourseMode(plan, ::scheduleDndAlarm, ::cancelDndAlarms) { active ->
                if (active) {
                    // Access to exact alarms can be revoked during class. Maintain an
                    // independent recovery callback even when no widgets are installed.
                    val end = requireNotNull(plan?.end)
                    val delay = Duration.between(LocalDateTime.now(), end).toMillis().coerceAtLeast(0) + 60_000L
                    val guard = OneTimeWorkRequestBuilder<DndSchedulerWorker>()
                        .setInitialDelay(delay, TimeUnit.MILLISECONDS).build()
                    WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                        MODE_GUARD, ExistingWorkPolicy.REPLACE, guard
                    )
                }
                CourseAlarmReceiver.toggleMode(applicationContext, active, mode)
            }
            if (plan?.end != null && plan.start == null) cancelDndAlarm(1)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A failed database read at the end of class must not strand a silenced phone.
            runCatching { CourseAlarmReceiver.toggleMode(applicationContext, false, mode) }
            Log.w(TAG, "自动模式校准失败", error)
            Result.retry()
        }
    }

    private suspend fun readPlan(): CourseModePlan {
        val today = LocalDateTime.now().toLocalDate()
        val courses = widgetRepository.getWidgetCoursesByDateRange(
            today.format(DATE_FORMATTER), today.plusDays(DND_SCHEDULER_CHECK_DAYS - 1).format(DATE_FORMATTER)
        ).first()
        val intervals = courses.mapNotNull { course ->
            if (course.isSkipped) return@mapNotNull null
            val start = courseAlarmTime(course.date, course.startTime) ?: return@mapNotNull null
            val end = courseAlarmTime(course.date, course.endTime) ?: return@mapNotNull null
            start to end
        }
        return courseModePlan(LocalDateTime.now(), intervals)
    }

    private fun scheduleDndAlarm(dateTime: LocalDateTime, isStartAction: Boolean) {
        val triggerTimeMillis = dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        // 50001 为开启，50002 为关闭
        val dndActionValue = if (isStartAction) CourseAlarmReceiver.DND_ACTION_START else CourseAlarmReceiver.DND_ACTION_END
        val requestCode = DND_ALARM_ID_BASE + if (isStartAction) 1 else 2

        val intent = Intent(applicationContext, CourseAlarmReceiver::class.java).apply {
            this.action = "com.xingheyuzhuan.shiguangschedule.ACTION_COURSE_REMIND"
            putExtra(CourseAlarmReceiver.EXTRA_DND_ACTION, dndActionValue)
            putExtra(CourseAlarmReceiver.EXTRA_ALARM_SLOT_ID, requestCode)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Permission loss between preflight and this operation is handled by applyCourseMode.
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTimeMillis, pendingIntent)
        Log.i(TAG, "已调度模式闹钟 [${if(isStartAction) "开启" else "关闭"}]: $dateTime (ID: $requestCode)")
    }

    /**
     * 取消所有由模式 Scheduler 设置的闹钟。
     */
    private fun cancelDndAlarms() {
        cancelDndAlarm(1)
        cancelDndAlarm(2)
    }

    private fun cancelDndAlarm(offset: Int) {
        val intent = Intent(applicationContext, CourseAlarmReceiver::class.java).apply {
            action = "com.xingheyuzhuan.shiguangschedule.ACTION_COURSE_REMIND"
        }
        val pending = PendingIntent.getBroadcast(
            applicationContext, DND_ALARM_ID_BASE + offset, intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        alarmManager.cancel(pending)
        pending.cancel()
    }
}

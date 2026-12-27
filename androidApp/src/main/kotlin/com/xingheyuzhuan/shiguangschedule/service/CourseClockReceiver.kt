package com.xingheyuzhuan.shiguangschedule.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.xingheyuzhuan.shiguangschedule.widget.FullDataSyncWorker

class CourseClockReceiver : BroadcastReceiver() {
    companion object {
        internal const val RESTORED = "com.xingheyuzhuan.shiguangschedule.COURSE_DATA_RESTORED"
        internal fun shouldRefresh(action: String?) = action in setOf(RESTORED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            android.app.NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (shouldRefresh(intent.action)) {
            WorkManager.getInstance(context).enqueueUniqueWork("course-clock-refresh", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<FullDataSyncWorker>().build())
        }
    }
}

package com.xingheyuzhuan.shiguangschedule.service

import android.app.backup.BackupAgentHelper
import android.content.Intent

class CourseRestoreAgent : BackupAgentHelper() {
    override fun onRestoreFinished() {
        super.onRestoreFinished()
        sendBroadcast(Intent(this, CourseClockReceiver::class.java).setAction(CourseClockReceiver.RESTORED))
    }
}

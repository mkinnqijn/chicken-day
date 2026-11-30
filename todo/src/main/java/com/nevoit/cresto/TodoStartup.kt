package com.nevoit.cresto

import android.app.Application
import com.nevoit.cresto.data.todo.TodoDatabase
import com.nevoit.cresto.data.todo.cleanup.RecentlyDeletedCleanupScheduler
import com.nevoit.cresto.data.todo.reminder.TodoReminderNotifications
import com.nevoit.cresto.feature.shareextract.ShareExtractNotifications
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.tencent.mmkv.MMKV

fun initializeTodoSettings(application: Application) {
    MMKV.initialize(application)
}

fun startTodoServices(application: Application, database: TodoDatabase) {
    TodoReminderNotifications.createChannel(application)
    ShareExtractNotifications.createChannel(application)
    RecentlyDeletedCleanupScheduler.schedule(application)
    TodayTodoWidgetRefresh.observe(application, database)
}

package com.nevoit.cresto.data.todo

import android.content.Context
import androidx.room.Room
import com.nevoit.cresto.data.todo.calendar.TodoCalendarSyncManager
import com.nevoit.cresto.data.todo.reminder.TodoAlarmScheduler
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
@ComponentScan("com.nevoit.cresto.data.todo")
class TodoModule {
    @Single
    fun provideTodoDatabase(context: Context): TodoDatabase = Room.databaseBuilder(
        context,
        TodoDatabase::class.java,
        "todo_database"
    )
        .addMigrations(MIGRATION_25_26)
        .addMigrations(MIGRATION_26_27)
        .addMigrations(MIGRATION_27_28)
        .addMigrations(MIGRATION_28_29)
        .addMigrations(MIGRATION_29_30)
        .addMigrations(MIGRATION_30_31)
        .addMigrations(MIGRATION_31_32)
        .fallbackToDestructiveMigration(true)
        .build()

    @Single
    fun provideTodoDao(database: TodoDatabase): TodoDao = database.todoDao()

    @Single
    fun provideTodoAlarmScheduler(context: Context): TodoAlarmScheduler = TodoAlarmScheduler(context)

    @Single
    fun provideTodoCalendarSyncManager(context: Context): TodoCalendarSyncManager =
        TodoCalendarSyncManager(context)
}

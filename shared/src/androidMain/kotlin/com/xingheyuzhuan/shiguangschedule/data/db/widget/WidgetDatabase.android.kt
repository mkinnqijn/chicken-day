package com.xingheyuzhuan.shiguangschedule.data.db.widget

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import kotlinx.coroutines.asCoroutineDispatcher
import org.koin.mp.KoinPlatform
import java.util.concurrent.Executors

// Room 3's invalidation tracker uses a thread-owned lock during a suspendable transaction.
private val widgetDatabaseDispatcher = Executors.newSingleThreadExecutor { task ->
    Thread(task, "CourseWidgetDatabase")
}.asCoroutineDispatcher()

actual fun createWidgetDatabase(appStorage: AppStorage): WidgetDatabase {
    val context = KoinPlatform.getKoin().get<Context>()
    val dbPath = appStorage.getDatabasePath("widget_database")
    return Room.databaseBuilder<WidgetDatabase>(
        context = context,
        name = dbPath,
        factory = { WidgetDatabaseConstructor.initialize() }
    )
        .addMigrations(WIDGET_MIGRATION_3_4)
        .fallbackToDestructiveMigration(true)
        .setDriver(AndroidSQLiteDriver())
        .setQueryCoroutineContext(widgetDatabaseDispatcher)
        .build()
}
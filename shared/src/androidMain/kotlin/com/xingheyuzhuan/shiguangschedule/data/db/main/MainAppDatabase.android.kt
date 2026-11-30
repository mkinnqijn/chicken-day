package com.xingheyuzhuan.shiguangschedule.data.db.main

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import kotlinx.coroutines.asCoroutineDispatcher
import org.koin.mp.KoinPlatform
import java.util.concurrent.Executors

// Room 3's invalidation tracker uses a thread-owned lock during a suspendable transaction.
private val mainDatabaseDispatcher = Executors.newSingleThreadExecutor { task ->
    Thread(task, "CourseDatabase")
}.asCoroutineDispatcher()

actual fun createMainDatabase(appStorage: AppStorage): MainAppDatabase {
    val context = KoinPlatform.getKoin().get<Context>()
    val dbPath = appStorage.getDatabasePath("main_app_database")
    return Room.databaseBuilder<MainAppDatabase>(
        context = context,
        name = dbPath,
        factory = { MainAppDatabaseConstructor.initialize() }
    )
        .addMigrations(*ALL_MIGRATIONS)
        .setDriver(AndroidSQLiteDriver())
        .setQueryCoroutineContext(mainDatabaseDispatcher)
        .build()
}
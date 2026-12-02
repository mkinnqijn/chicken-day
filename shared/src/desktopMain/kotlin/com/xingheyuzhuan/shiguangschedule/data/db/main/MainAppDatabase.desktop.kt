package com.xingheyuzhuan.shiguangschedule.data.db.main

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage

actual fun createMainDatabase(appStorage: AppStorage): MainAppDatabase {
    val dbPath = appStorage.getDatabasePath("main_app_database")
    val upgrading = com.xingheyuzhuan.shiguangschedule.windows.DatabaseSafety.beforeUpgrade(dbPath,7)
    return Room.databaseBuilder<MainAppDatabase>(
        name = dbPath,
        factory = { MainAppDatabaseConstructor.initialize() }
    )
        .addMigrations(*ALL_MIGRATIONS)
        .apply { if(upgrading) addCallback(com.xingheyuzhuan.shiguangschedule.windows.DatabaseSafety.validateOnOpen) }
        .setDriver(BundledSQLiteDriver())
        .build()
}
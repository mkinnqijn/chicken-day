package com.xingheyuzhuan.shiguangschedule.windows

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

internal object DatabaseSafety {
    fun check(db: SQLiteConnection) {
        db.prepare("PRAGMA integrity_check").use { check(it.step() && it.getText(0)=="ok") {"SQLite 完整性校验失败"} }
        db.prepare("PRAGMA foreign_key_check").use { check(!it.step()) {"数据库包含失效的外键"} }
    }

    /** VACUUM INTO includes committed WAL frames without copying a live database file. */
    fun beforeUpgrade(path: String, target: Int, minimumSourceVersion: Int = 0): Boolean {
        val file=Path.of(path)
        if(!Files.isRegularFile(file) || Files.size(file)==0L)return false
        return BundledSQLiteDriver().open(path).use { db ->
            val version=db.prepare("PRAGMA user_version").use {check(it.step());it.getInt(0)}
            require(version <= target) { "数据库版本 $version 高于此应用支持的 $target" }
            require(version == 0 || version >= minimumSourceVersion) {
                "不支持此数据库版本：$version，原库已保留"
            }
            if (version == target) return@use false
            val backup=file.resolveSibling(file.fileName.toString()+".before-v"+target+"-"+Instant.now().toEpochMilli()+".sqlite")
            db.prepare("VACUUM INTO ?").use { it.bindText(1,backup.toString());it.step() }
            BundledSQLiteDriver().open(backup.toString()).use(::check)
            true
        }
    }
    val validateOnOpen = object : RoomDatabase.Callback() {
        override suspend fun onOpen(connection:SQLiteConnection) = check(connection)
    }
}

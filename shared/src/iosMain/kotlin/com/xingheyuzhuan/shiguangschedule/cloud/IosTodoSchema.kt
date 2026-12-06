package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

internal const val iosTodoSchemaVersion = 1L

internal fun SQLiteConnection.migrateIosTodoSchema() {
    execSQL("BEGIN IMMEDIATE")
    try {
        val version = prepare("PRAGMA user_version").use {
            check(it.step())
            it.getLong(0)
        }
        check(version in 0L..iosTodoSchemaVersion) { "Unsupported iOS todo database version" }
        if (version == 0L) {
            agendaTodoSchema.filter { it.startsWith("CREATE TABLE") }.forEach { execSQL(it) }
            for ((table, additions) in unversionedColumnAdditions) {
                val columns = prepare("PRAGMA table_info($table)").use { statement ->
                    buildSet { while (statement.step()) add(statement.getText(1)) }
                }
                for ((name, definition) in additions) {
                    if (name !in columns) execSQL("ALTER TABLE $table ADD COLUMN $name $definition")
                }
            }
            agendaTodoSchema.filterNot { it.startsWith("CREATE TABLE") }.forEach { execSQL(it) }
            execSQL("PRAGMA user_version=$iosTodoSchemaVersion")
        }
        execSQL("COMMIT")
    } catch (error: Throwable) {
        runCatching { execSQL("ROLLBACK") }.exceptionOrNull()?.let(error::addSuppressed)
        throw error
    }
}

// Previously this database used user_version=0. Add missing fields to early
// layouts in place, leaving row IDs, recurrence links and sync metadata intact.
private val unversionedColumnAdditions = mapOf(
    "todo_items" to mapOf(
        "dueDate" to "TEXT", "endDate" to "TEXT", "isPinned" to "INTEGER NOT NULL DEFAULT 0",
        "flag" to "INTEGER NOT NULL DEFAULT 0", "groupId" to "INTEGER", "completedDateTime" to "TEXT",
        "deletedAt" to "TEXT", "notes" to "TEXT NOT NULL DEFAULT ''", "location" to "TEXT NOT NULL DEFAULT ''",
        "startTime" to "TEXT", "endTime" to "TEXT", "reminderMode" to "TEXT",
        "reminderOffsetMinutes" to "INTEGER", "reminderDayOffset" to "INTEGER", "reminderTime" to "TEXT",
        "reminderPersistent" to "INTEGER NOT NULL DEFAULT 0", "reminderStrong" to "INTEGER NOT NULL DEFAULT 0",
        "calendarEventId" to "INTEGER", "calendarSyncedAt" to "TEXT", "repeatRuleId" to "TEXT",
        "seriesId" to "TEXT", "occurrenceDate" to "TEXT", "generatedFromTodoId" to "INTEGER",
        "occurrenceEditedAt" to "TEXT"
    ),
    "todo_groups" to mapOf("color" to "INTEGER NOT NULL DEFAULT 0", "sortOrder" to "INTEGER NOT NULL DEFAULT 0"),
    "repeat_rules" to mapOf(
        "interval" to "INTEGER NOT NULL DEFAULT 1", "weekdays" to "TEXT", "monthDay" to "INTEGER",
        "monthDays" to "TEXT", "months" to "TEXT", "endDate" to "TEXT", "maxOccurrences" to "INTEGER",
        "createNextOnCompletion" to "INTEGER NOT NULL DEFAULT 1"
    ),
    "sub_todo_items" to mapOf("isCompleted" to "INTEGER NOT NULL DEFAULT 0")
)

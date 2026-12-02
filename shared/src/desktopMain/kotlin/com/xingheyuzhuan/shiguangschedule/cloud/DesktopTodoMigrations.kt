package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

// Same ordered migrations as the mobile TodoDatabase, executed on the bundled SQLite driver.
private val migrations = mapOf(
    25 to listOf(
        """ALTER TABLE todo_items ADD COLUMN repeatRuleId TEXT""",
        """ALTER TABLE todo_items ADD COLUMN seriesId TEXT""",
        """ALTER TABLE todo_items ADD COLUMN occurrenceDate TEXT""",
        """ALTER TABLE todo_items ADD COLUMN generatedFromTodoId INTEGER""",
        """ALTER TABLE todo_items ADD COLUMN occurrenceEditedAt TEXT""",
        """CREATE INDEX IF NOT EXISTS `index_todo_items_repeatRuleId` ON `todo_items` (`repeatRuleId`)""",
        """CREATE UNIQUE INDEX IF NOT EXISTS `index_todo_items_seriesId_occurrenceDate` ON `todo_items` (`seriesId`, `occurrenceDate`)""",
        """CREATE INDEX IF NOT EXISTS `index_todo_items_generatedFromTodoId` ON `todo_items` (`generatedFromTodoId`)""",
        """CREATE TABLE IF NOT EXISTS `repeat_rules` ( `id` TEXT NOT NULL, `anchorDate` TEXT NOT NULL, `createNextOnCompletion` INTEGER NOT NULL, `endDate` TEXT, `frequency` TEXT NOT NULL, `interval` INTEGER NOT NULL, `maxOccurrences` INTEGER, `monthDay` INTEGER, `seriesId` TEXT NOT NULL, `weekdays` TEXT, PRIMARY KEY(`id`) )""",
        """CREATE INDEX IF NOT EXISTS `index_repeat_rules_seriesId` ON `repeat_rules` (`seriesId`)""",
    ),
    26 to listOf(
        """CREATE TABLE IF NOT EXISTS `todo_groups` ( `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL )""",
        """CREATE UNIQUE INDEX IF NOT EXISTS `index_todo_groups_name` ON `todo_groups` (`name`)""",
        """CREATE INDEX IF NOT EXISTS `index_todo_groups_sortOrder` ON `todo_groups` (`sortOrder`)""",
        """ALTER TABLE todo_items ADD COLUMN groupId INTEGER""",
        """CREATE INDEX IF NOT EXISTS `index_todo_items_groupId_isCompleted` ON `todo_items` (`groupId`, `isCompleted`)""",
    ),
    27 to listOf(
        """ALTER TABLE repeat_rules ADD COLUMN monthDays TEXT""",
        """ALTER TABLE repeat_rules ADD COLUMN months TEXT""",
        """UPDATE repeat_rules SET monthDays = CAST(monthDay AS TEXT) WHERE monthDay IS NOT NULL""",
    ),
    28 to listOf(
        """ALTER TABLE todo_items ADD COLUMN deletedAt TEXT""",
        """CREATE INDEX IF NOT EXISTS `index_todo_items_deletedAt` ON `todo_items` (`deletedAt`)""",
    ),
    29 to listOf(
        """ALTER TABLE todo_items ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0""",
    ),
    30 to listOf(
        """ALTER TABLE todo_items ADD COLUMN location TEXT NOT NULL DEFAULT ''""",
    ),
    31 to listOf(
        """ALTER TABLE todo_items ADD COLUMN endDate TEXT""",
        """CREATE INDEX IF NOT EXISTS `index_todo_items_endDate` ON `todo_items` (`endDate`)""",
    ),
)

internal fun migrateDesktopTodos(connection: SQLiteConnection) {
    val version = connection.prepare("PRAGMA user_version").use { check(it.step()); it.getInt(0) }
    if (version == 0) return // Unversioned desktop stores are validated before assigning a version.
    require(version in 25..32) { "不支持此待办数据库版本：$version，原库已保留" }
    for (from in version until 32) migrations.getValue(from).forEach(connection::execSQL)
}

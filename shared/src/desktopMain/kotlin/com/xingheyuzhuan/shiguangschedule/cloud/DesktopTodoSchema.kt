package com.xingheyuzhuan.shiguangschedule.cloud

// Local schema follows the columns and constraints used by the Android v32 store.
internal val desktopTodoSchema = listOf(
    """CREATE TABLE IF NOT EXISTS `todo_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `dueDate` TEXT, `endDate` TEXT, `creationDateTime` TEXT NOT NULL, `isCompleted` INTEGER NOT NULL, `isPinned` INTEGER NOT NULL DEFAULT 0, `flag` INTEGER NOT NULL, `groupId` INTEGER, `completedDateTime` TEXT, `deletedAt` TEXT, `notes` TEXT NOT NULL, `location` TEXT NOT NULL, `startTime` TEXT, `endTime` TEXT, `reminderMode` TEXT, `reminderOffsetMinutes` INTEGER, `reminderDayOffset` INTEGER, `reminderTime` TEXT, `reminderPersistent` INTEGER NOT NULL, `reminderStrong` INTEGER NOT NULL, `calendarEventId` INTEGER, `calendarSyncedAt` TEXT, `repeatRuleId` TEXT, `seriesId` TEXT, `occurrenceDate` TEXT, `generatedFromTodoId` INTEGER, `occurrenceEditedAt` TEXT)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_isCompleted_completedDateTime` ON `todo_items` (`isCompleted`, `completedDateTime`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_dueDate` ON `todo_items` (`dueDate`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_endDate` ON `todo_items` (`endDate`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_isCompleted_dueDate` ON `todo_items` (`isCompleted`, `dueDate`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_creationDateTime` ON `todo_items` (`creationDateTime`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_groupId_isCompleted` ON `todo_items` (`groupId`, `isCompleted`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_deletedAt` ON `todo_items` (`deletedAt`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_repeatRuleId` ON `todo_items` (`repeatRuleId`)""",
    """CREATE UNIQUE INDEX IF NOT EXISTS `index_todo_items_seriesId_occurrenceDate` ON `todo_items` (`seriesId`, `occurrenceDate`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_items_generatedFromTodoId` ON `todo_items` (`generatedFromTodoId`)""",
    """CREATE TABLE IF NOT EXISTS `sub_todo_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `parentId` INTEGER NOT NULL, `description` TEXT NOT NULL, `isCompleted` INTEGER NOT NULL, FOREIGN KEY(`parentId`) REFERENCES `todo_items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )""",
    """CREATE INDEX IF NOT EXISTS `index_sub_todo_items_parentId` ON `sub_todo_items` (`parentId`)""",
    """CREATE TABLE IF NOT EXISTS `repeat_rules` (`id` TEXT NOT NULL, `seriesId` TEXT NOT NULL, `frequency` TEXT NOT NULL, `interval` INTEGER NOT NULL, `weekdays` TEXT, `monthDay` INTEGER, `monthDays` TEXT, `months` TEXT, `endDate` TEXT, `maxOccurrences` INTEGER, `anchorDate` TEXT NOT NULL, `createNextOnCompletion` INTEGER NOT NULL, PRIMARY KEY(`id`))""",
    """CREATE INDEX IF NOT EXISTS `index_repeat_rules_seriesId` ON `repeat_rules` (`seriesId`)""",
    """CREATE TABLE IF NOT EXISTS `todo_groups` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL)""",
    """CREATE UNIQUE INDEX IF NOT EXISTS `index_todo_groups_name` ON `todo_groups` (`name`)""",
    """CREATE INDEX IF NOT EXISTS `index_todo_groups_sortOrder` ON `todo_groups` (`sortOrder`)""",
)

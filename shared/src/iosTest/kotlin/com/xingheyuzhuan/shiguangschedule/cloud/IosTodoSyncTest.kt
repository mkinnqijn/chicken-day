package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import okio.FileSystem
import okio.SYSTEM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class IosTodoSyncTest {
    @Test fun localWidgetCompletionSurvivesAnUnavailableWidgetSnapshot() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "ios-widget-failure-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val db = (dir / "agenda.sqlite").toString()
            val store = IosTodoStore(db)
            val day = LocalDate.parse("2026-12-15")
            val id = store.save(null, IosTodoDraft("Local-only", day.toString(),
                rule = AgendaRecurrence(AgendaFrequency.Daily, day)))
            val untouched = store.save(null, IosTodoDraft("Other item", day.toString()))
            val sideEffects = mutableListOf<String>()
            val result = applyIosWidgetTodoAction(
                write = { store.updateCompletion(id, true) },
                enqueueSync = { sideEffects += "enqueue" },
                readback = { store.refresh(); true },
                publish = {
                    publishIosWidgetAgenda(
                        exportWidget = { error("No writable App Group snapshot") },
                        refreshReminders = {
                            assertTrue(store.snapshot.value.todos.single { it.id == id }.completed)
                            sideEffects += "reminders"
                        },
                        refreshCalendar = { sideEffects += "calendar" }
                    )
                },
                onInterrupted = {}
            )
            assertEquals(IosWidgetTodoResult.SavedWidgetStale, result)
            assertEquals(listOf("enqueue", "reminders", "calendar"), sideEffects)
            val reopened = IosTodoStore(db).also { it.refresh() }.snapshot.value.todos
            assertTrue(reopened.single { it.id == id }.completed)
            assertTrue(!reopened.single { it.id == untouched }.completed)
            assertEquals("2026-12-16", reopened.single { it.id !in setOf(id, untouched) }.dueDate)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test fun deletedSeriesIsDormantAndRestoringItRetainsEditsOnUndo() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "ios-rule-recovery-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val store = IosTodoStore((dir / "agenda.sqlite").toString())
            val day = LocalDate.parse("2026-12-15")
            val weekly = AgendaRecurrence(AgendaFrequency.Weekly, day)
            val id = store.save(null, IosTodoDraft("练习", day.toString(), rule = weekly))
            store.deleteSeries(id)
            assertTrue(!store.prepareCalendar(LocalDate.parse("2026-12-22")))
            assertTrue(store.snapshot.value.visibleTodos().isEmpty())
            store.restore(id)
            assertEquals(weekly, store.snapshot.value.todos.single().rule)
            store.complete(id, true)
            val next = store.snapshot.value.todos.single { it.id != id }
            store.setPinned(next.id, true)
            store.complete(id, false)
            assertTrue(store.snapshot.value.todos.single { it.id == next.id }.draft.pinned)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun singleOccurrenceEditAndDisableLeaveTheSeriesIntactAcrossSync() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-occurrence-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val store = IosTodoStore((dir / "source.sqlite").toString())
            val mirror = IosTodoStore((dir / "mirror.sqlite").toString())
            val date = LocalDate.parse("2026-12-01")
            val original = IosTodoDraft("系列原名", date.toString(), rule = AgendaRecurrence(AgendaFrequency.Daily, date))
            val item = store.save(null, original)
            store.save(item, original.copy(title = "仅此条改名"), repeatScope = RepeatEditScope.OnlyThis)
            val edited = store.snapshot.value.todos
            assertEquals("仅此条改名", edited.single { it.id == item }.title)
            assertEquals("系列原名", edited.single { it.id != item }.title)
            store.complete(item, true)
            store.complete(item, false)
            assertEquals("系列原名", store.snapshot.value.todos.single { it.id != item }.title)

            val source = SqlSyncStore.todos(store)
            val target = SqlSyncStore.todos(mirror)
            val initial = source.snapshot()
            target.apply(emptyMap(), initial)
            store.save(item, original.copy(title = "仅此条改名", rule = null), repeatScope = RepeatEditScope.OnlyThis)
            val disabled = source.snapshot()
            target.apply(initial, (initial.keys + disabled.keys).associateWith { disabled[it] })
            mirror.refresh()
            assertEquals(disabled, target.snapshot())
            val exception = mirror.snapshot.value.todos.single { it.title == "仅此条改名" }
            val next = mirror.snapshot.value.todos.single { it.title == "系列原名" }
            assertEquals(null, exception.rule)
            assertEquals(original.rule, next.rule)
            assertEquals("2026-12-02", next.dueDate)

            val recovered = IosTodoStore((dir / "recovered.sqlite").toString())
            assertEquals(2, IosAgendaBackup(recovered).restore(IosAgendaBackup(store).export()))
            val restoredException = recovered.snapshot.value.todos.single { it.title == "仅此条改名" }
            val restoredSeries = recovered.snapshot.value.todos.single { it.title == "系列原名" }
            assertEquals(null, restoredException.rule)
            assertEquals(restoredSeries.seriesId, restoredException.seriesId)
            assertEquals("2026-12-01", restoredException.occurrenceDate)

            store.save(next.id, next.draft.copy(title = "整个系列改名"), repeatScope = RepeatEditScope.EntireSeries)
            assertEquals(setOf("仅此条改名", "整个系列改名"), store.snapshot.value.todos.map { it.title }.toSet())
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun widgetUndoValidatesCompletionTokenAndExpiryBeforeChangingTheSeries() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-widget-undo-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val store = IosTodoStore((dir / "todos.sqlite").toString())
            val date = LocalDate.parse("2026-12-01")
            val id = store.save(null, IosTodoDraft("日常练习", date.toString(), rule = AgendaRecurrence(AgendaFrequency.Daily, date)))
            store.complete(id, true)
            val completed = store.snapshot.value.todos.single { it.id == id }
            val token = "$id:${completed.completedAt}"
            store.complete(id, true)
            store.complete(id, false, "$id:wrong")
            assertEquals(2, store.snapshot.value.todos.size)
            assertTrue(store.snapshot.value.todos.single { it.id == id }.completed)
            store.complete(id, false, token)
            assertEquals(id, store.snapshot.value.todos.single().id)
            assertTrue(!store.snapshot.value.todos.single().completed)

            store.complete(id, true)
            val expired = "2020-01-01T00:00:00"
            store.transaction {
                it.execute("UPDATE todo_items SET completedDateTime=? WHERE id=?", listOf(expired, id))
            }
            store.complete(id, false, "$id:$expired")
            assertTrue(store.snapshot.value.todos.single { it.id == id }.completed)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun trashRestoreAndBulkFlagKeepOriginalTasksAndSubtasks() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-trash-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val store = IosTodoStore((dir / "tasks.sqlite").toString())
            val first = store.save(null, IosTodoDraft("测试甲"), mapOf(null to listOf("步骤")))
            val second = store.save(null, IosTodoDraft("测试乙"))
            store.delete(second, false)
            store.flagSelected(listOf(first, second), 3L)
            val before = store.snapshot.value.todos.associateBy { it.id }
            assertEquals(3L, before.getValue(first).draft.flag)
            assertEquals(0L, before.getValue(second).draft.flag)
            assertTrue(!before.getValue(second).deletedAt.isNullOrBlank())
            store.restore(second)
            assertEquals(null, store.snapshot.value.visibleTodos().single { it.id == second }.deletedAt)
            assertEquals("步骤", store.snapshot.value.visibleTodos().single { it.id == first }.children.single().description)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun localTodoProjectsToAnotherNativeDatabaseAndKeepsCalendarDateAndCompletion() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-sync-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val source = IosTodoStore((dir / "one.sqlite").toString())
            val destination = IosTodoStore((dir / "two.sqlite").toString())
            val a = SqlSyncStore.todos(source)
            val b = SqlSyncStore.todos(destination)
            source.save(null, IosTodoDraft("课后复习", "2026-11-30", location = "图书馆", notes = "整理笔记"))
            val first = a.snapshot()
            b.apply(emptyMap(), first)
            destination.refresh()
            assertEquals(first, b.snapshot())
            val item = destination.snapshot.value.todos.single()
            destination.complete(item.id, true)
            val changes: Map<String, JsonObject?> = b.snapshot()
            a.apply(first, changes)
            source.refresh()
            assertEquals("2026-11-30", source.snapshot.value.todos.single().dueDate)
            assertTrue(source.snapshot.value.todos.single().completed)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun undoOnlyRemovesAGeneratedOccurrenceWithUntouchedChildren() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-child-undo-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val store = IosTodoStore((dir / "agenda.sqlite").toString())
        try {
            val day = LocalDate.parse("2026-12-01")
            val original = store.save(null, IosTodoDraft("读书", day.toString(),
                rule = AgendaRecurrence(AgendaFrequency.Daily, day)), mapOf(null to listOf("第1章")))
            store.complete(original, true)
            val untouched = store.snapshot.value.todos.single { it.id != original }
            store.completeChild(untouched.children.single().id, false) // Replaying the same value is not an edit.
            store.complete(original, false)
            assertEquals(original, store.snapshot.value.todos.single().id)

            store.complete(original, true)
            val next = store.snapshot.value.todos.single { it.id != original }
            val child = next.children.single().id
            store.completeChild(child, true)
            store.complete(original, false)
            store.complete(original, true)
            val restored = store.snapshot.value.visibleTodos().single { !it.completed }
            assertEquals(next.id, restored.id)
            assertTrue(restored.children.single().completed)

            store.completeChild(child, false)
            store.complete(original, false)
            assertEquals(next.id, store.snapshot.value.todos.single { it.id != original }.id)

            // Simulate a checked child received from an older client without the edit marker.
            store.complete(original, true)
            store.transaction { sql ->
                sql.execute("UPDATE todo_items SET occurrenceEditedAt=NULL WHERE id=?", listOf(next.id))
                sql.execute("UPDATE sub_todo_items SET isCompleted=1 WHERE id=?", listOf(child))
            }
            store.complete(original, false)
            val legacy = store.snapshot.value.todos.single { it.id == next.id }
            assertTrue(legacy.children.single().completed)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun dailySeriesAndCheckedSubtaskSyncTogetherAndReopenUndoesGeneratedOccurrence() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-agenda-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val store = IosTodoStore((dir / "source.sqlite").toString())
            val mirror = IosTodoStore((dir / "mirror.sqlite").toString())
            val source = SqlSyncStore.todos(store)
            val destination = SqlSyncStore.todos(mirror)
            val date = LocalDate.parse("2026-11-30")
            store.saveGroup(null, "学习")
            val group = store.snapshot.value.groups.single()
            val item = store.save(null, IosTodoDraft("日常练习", date.toString(), groupId = group.id,
                rule = AgendaRecurrence(AgendaFrequency.Daily, date)), mapOf(null to listOf("准备资料")))
            store.completeChild(store.snapshot.value.todos.single().children.single().id, true)
            val initial = source.snapshot()
            store.complete(item, true)
            val completed = source.snapshot()
            destination.apply(emptyMap(), completed)
            mirror.refresh()
            assertEquals(completed, destination.snapshot())
            assertEquals(group.name, mirror.snapshot.value.groups.single().name)
            val rows = mirror.snapshot.value.todos
            assertTrue(rows.single { it.completed }.children.single().completed)
            val next = mirror.snapshot.value.visibleTodos().single { !it.completed }
            assertEquals("2026-12-01", next.dueDate)
            assertTrue(!next.children.single().completed)

            store.complete(item, false)
            val reopened = source.snapshot()
            destination.apply(completed, (reopened.keys + completed.keys).associateWith { reopened[it] })
            mirror.refresh()
            assertEquals(initial, destination.snapshot())
            assertEquals("2026-11-30", mirror.snapshot.value.visibleTodos().single().dueDate)
            assertTrue(!store.prepareCalendar(LocalDate.parse("2026-12-08")))
            assertEquals(1, store.snapshot.value.todos.size)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun agendaBackupRestoresRelationshipsAndRepeatedImportSkipsDuplicates() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-backup-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val source = IosTodoStore((dir / "a.sqlite").toString())
            val target = IosTodoStore((dir / "b.sqlite").toString())
            val date = LocalDate.parse("2026-11-29")
            source.saveGroup(null, "个人")
            val id = source.save(null, IosTodoDraft("练琴", date.toString(), notes = "练习第一段",
                groupId = source.snapshot.value.groups.single().id,
                rule = AgendaRecurrence(AgendaFrequency.Daily, date)), mapOf(null to listOf("指法")))
            source.complete(id, true)
            val file = IosAgendaBackup(source).export()
            val restore = IosAgendaBackup(target)
            val preview = restore.preview(file)
            assertEquals(2, preview.todoCount)
            assertEquals(2, preview.childCount)
            assertEquals(0, preview.duplicateCount)
            assertTrue(target.snapshot.value.todos.isEmpty())
            assertEquals(2, restore.restore(file))
            assertEquals(2, restore.preview(file).duplicateCount)
            assertEquals(0, restore.restore(file))
            val rows = target.snapshot.value.todos
            assertTrue(rows.all { it.notes == "练习第一段" && it.group == "个人" })
            assertTrue(rows.all { it.children.single().description == "指法" })
            target.complete(rows.single(IosTodo::completed).id, false)
            assertEquals(1, target.snapshot.value.todos.size)
            assertEquals(2, restore.restore(file, skipDuplicates = false))
            assertEquals(2, target.snapshot.value.todos.groupBy { it.seriesId }.size)
            val legacy = """{"todos":[{"id":99,"title":"旧备份","creationDateTime":"2022-01-01T12:00:00","isCompleted":false}]}"""
                .encodeToByteArray()
            assertEquals(1, restore.preview(legacy).todoCount)
            assertEquals(1, restore.restore(legacy))
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}

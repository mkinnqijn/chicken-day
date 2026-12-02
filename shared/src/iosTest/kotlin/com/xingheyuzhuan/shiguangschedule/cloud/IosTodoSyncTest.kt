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
            assertEquals(2, restore.restore(file))
            assertEquals(0, restore.restore(file))
            val rows = target.snapshot.value.todos
            assertTrue(rows.all { it.notes == "练习第一段" && it.group == "个人" })
            assertTrue(rows.all { it.children.single().description == "指法" })
            target.complete(rows.single(IosTodo::completed).id, false)
            assertEquals(1, target.snapshot.value.todos.size)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}

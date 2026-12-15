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

class DesktopTodoSyncTest {
    @Test
    fun localTodoProjectsToAnotherNativeDatabaseAndKeepsCalendarDateAndCompletion() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-sync-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val stores = mutableListOf<DesktopTodoStore>()
        try {
            val source = DesktopTodoStore((dir / "one.sqlite").toString()).also(stores::add)
            val destination = DesktopTodoStore((dir / "two.sqlite").toString()).also(stores::add)
            val a = SqlSyncStore.todos(source)
            val b = SqlSyncStore.todos(destination)
            source.save(null, DesktopTodoDraft("课后复习", "2026-11-30", location = "图书馆", notes = "整理笔记"))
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
            stores.forEach(DesktopTodoStore::close)
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun undoOnlyRemovesAGeneratedOccurrenceWithUntouchedChildren() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-child-undo-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val store = DesktopTodoStore((dir / "agenda.sqlite").toString())
        try {
            val day = LocalDate.parse("2026-12-01")
            val original = store.save(null, DesktopTodoDraft("读书", day.toString(),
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
            store.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun dailySeriesAndCheckedSubtaskSyncTogetherAndReopenUndoesGeneratedOccurrence() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-agenda-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val stores = mutableListOf<DesktopTodoStore>()
        try {
            val store = DesktopTodoStore((dir / "source.sqlite").toString()).also(stores::add)
            val mirror = DesktopTodoStore((dir / "mirror.sqlite").toString()).also(stores::add)
            val source = SqlSyncStore.todos(store)
            val destination = SqlSyncStore.todos(mirror)
            val date = LocalDate.parse("2026-11-30")
            store.saveGroup(null, "学习")
            val group = store.snapshot.value.groups.single()
            val item = store.save(null, DesktopTodoDraft("日常练习", date.toString(), groupId = group.id,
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
            stores.forEach(DesktopTodoStore::close)
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun agendaBackupRestoresRelationshipsAndRepeatedImportSkipsDuplicates() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-backup-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val stores = mutableListOf<DesktopTodoStore>()
        try {
            val source = DesktopTodoStore((dir / "a.sqlite").toString()).also(stores::add)
            val target = DesktopTodoStore((dir / "b.sqlite").toString()).also(stores::add)
            val date = LocalDate.parse("2026-11-29")
            source.saveGroup(null, "个人")
            val id = source.save(null, DesktopTodoDraft("练琴", date.toString(), notes = "练习第一段",
                groupId = source.snapshot.value.groups.single().id,
                rule = AgendaRecurrence(AgendaFrequency.Daily, date)), mapOf(null to listOf("指法")))
            source.complete(id, true)
            val file = DesktopAgendaBackup(source).export()
            val restore = DesktopAgendaBackup(target)
            assertEquals(2, restore.restore(file))
            assertEquals(0, restore.restore(file))
            val rows = target.snapshot.value.todos
            assertTrue(rows.all { it.notes == "练习第一段" && it.group == "个人" })
            assertTrue(rows.all { it.children.single().description == "指法" })
            target.complete(rows.single(DesktopTodo::completed).id, false)
            assertEquals(1, target.snapshot.value.todos.size)
        } finally {
            stores.forEach(DesktopTodoStore::close)
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}

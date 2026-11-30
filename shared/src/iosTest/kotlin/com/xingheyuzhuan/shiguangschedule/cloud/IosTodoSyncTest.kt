package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okio.FileSystem
import okio.SYSTEM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class IosTodoSyncTest {
    @Test
    fun localTodoProjectsToAnotherNativeDatabaseAndKeepsCalendarDateAndCompletion() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "chicken-sync-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val source = IosTodoStore((dir / "one.sqlite").toString())
            val destination = IosTodoStore((dir / "two.sqlite").toString())
            val a = SqlSyncStore.todos(source)
            val b = SqlSyncStore.todos(destination)
            source.edit(null, "课后复习", "2026-11-30", "图书馆", "整理笔记")
            val first = a.snapshot()
            b.apply(emptyMap(), first)
            destination.refresh()
            assertEquals(first, b.snapshot())
            val item = destination.todos.value.single()
            destination.complete(item.id, true)
            val changes: Map<String, JsonObject?> = b.snapshot()
            a.apply(first, changes)
            source.refresh()
            assertEquals("2026-11-30", source.todos.value.single().dueDate)
            assertTrue(source.todos.value.single().completed)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}

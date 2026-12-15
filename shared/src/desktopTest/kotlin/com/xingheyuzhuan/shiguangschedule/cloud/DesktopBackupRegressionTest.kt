package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopBackupRegressionTest {
    private suspend fun <T> withTempStore(block: suspend (DesktopTodoStore) -> T): T {
        val directory = createTempDirectory("chicken-backup").toFile()
        return try {
            DesktopTodoStore(directory.resolve("todo.sqlite").absolutePath).use { block(it) }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun portableBackupMatchesStatusNotesGroupsAndMissingDefaults() = runBlocking {
        withTempStore { store ->
            val backup = DesktopAgendaBackup(store)
            val old = """{"schemaVersion":8,"todos":[{"id":9,"title":"项目","creationDateTime":"2026-12-13T14:30:00",
                "groupId":88,"startTime":"08:30:00"}],"groups":[{"id":88,"name":"数学"}]}"""
            val bytes = old.encodeToByteArray()
            assertEquals(1, backup.restore(bytes))
            assertEquals("", store.snapshot.value.todos.single().notes)
            assertEquals(1, backup.preview(bytes).duplicates)
            assertEquals(1, backup.preview(old.replace("08:30:00", "08:30").encodeToByteArray()).duplicates)
            assertEquals(0, backup.preview(old.replace("数学", "英语").encodeToByteArray()).duplicates)
            assertEquals(0, backup.preview(old.replace("08:30:00", "09:00").encodeToByteArray()).duplicates)
            val withNotes = old.replace("\"groupId\"", "\"notes\":\"按时复习\",\"groupId\"").encodeToByteArray()
            assertEquals(0, backup.preview(withNotes).duplicates)
            assertEquals(1, backup.restore(withNotes))
            val noted = store.snapshot.value.todos.single { it.notes.isNotEmpty() }
            store.delete(noted.id, hard = false)
            assertEquals(0, backup.preview(withNotes).duplicates)
            assertTrue(store.snapshot.value.todos.single { it.id == noted.id }.deleted)
            assertEquals(1, backup.restore(withNotes))
            assertEquals(0, backup.restore(withNotes))
            assertEquals(1, store.snapshot.value.todos.count { it.notes == "按时复习" && !it.deleted })
            assertEquals(1, store.snapshot.value.todos.count { it.deleted })
            withTempStore { other ->
                val portable = backup.export()
                val imported = DesktopAgendaBackup(other)
                assertEquals(3, imported.restore(portable))
                assertEquals(2, other.snapshot.value.todos.count { it.notes == "按时复习" })
                assertEquals(0, imported.restore(portable))
            }
        }
    }

    @Test
    fun liveOccurrenceRestoresItsOwnTrashedSlotWithoutLosingEdits() = runBlocking {
        withTempStore { store ->
            val backup = DesktopAgendaBackup(store)
            val day = LocalDate.parse("2026-12-13")
            val id = store.save(null, DesktopTodoDraft("系列", day.toString(),
                rule = AgendaRecurrence(AgendaFrequency.Daily, day)), mapOf(null to listOf("原步骤")))
            val live = backup.export()
            store.transaction { it.execute("UPDATE todo_items SET notes='保留修改'") }
            store.delete(id, hard = false)
            val trash = backup.export()
            assertEquals(0, backup.preview(live).duplicates)
            assertTrue(store.snapshot.value.todos.single().deleted)
            assertEquals(1, backup.restore(live))
            assertEquals(0, backup.restore(live))
            assertEquals(0, backup.restore(trash))
            val restored = store.snapshot.value.todos.single()
            assertEquals(id, restored.id)
            assertFalse(restored.deleted)
            assertEquals("保留修改", restored.notes)
            assertEquals("原步骤", restored.children.single().description)
        }
    }
}

package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaChildEdits
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaReviewItem
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaCalendarExporter
import com.xingheyuzhuan.shiguangschedule.agenda.forCalendar
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaFilter
import com.xingheyuzhuan.shiguangschedule.agenda.matchesOverview
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class AgendaEditorTransactionTest {
    private fun fixture(block: suspend (DesktopTodoStore, Path) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("agenda-editor")
        try {
            DesktopTodoStore(dir.resolve("agenda.sqlite").toString()).use { block(it, dir) }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun searchSelectAllAndNewDraftStayWithinTheGroup() = fixture { store, _ ->
        store.saveGroup(null, "math")
        val math = store.snapshot.value.groups.single().id
        val day = "2026-12-14"
        val filter = DesktopAgendaFilter(math, false, "task")
        assertEquals(math, filter.newDraft(day).groupId)
        val matching = store.save(null, filter.newDraft(day).copy(title = "Task 1"))
        store.save(null, filter.newDraft(day).copy(title = "unrelated"))
        val ungrouped = store.save(null, DesktopTodoDraft("Task 2", day))
        val visible = store.snapshot.value.visibleTodos()
        assertEquals(listOf(matching), visible.filter(filter::includes).map { it.id })
        val without = filter.copy(ungrouped = true)
        assertEquals(listOf(ungrouped), visible.filter(without::includes).map { it.id })
        assertNull(without.newDraft(day).groupId)
        assertEquals(2, visible.count { it.matchesOverview(day, "Math") })
        assertEquals(0, visible.count { it.matchesOverview("2026-12-15", "Math") })
    }

    @Test fun commitOnlyFiresAfterSavingTheParentAndAllItsChildren() = fixture { store, _ ->
        val original = DesktopTodoDraft("original")
        val id = store.save(null, original, mapOf(null to listOf("first", "second")))
        val (a, b) = store.snapshot.value.todos.single().children
        val edits = AgendaChildEdits(mapOf(a.id to listOf("promoted"), b.id to listOf("kept"),
            null to listOf("added")), mapOf(a.id to true, b.id to true), setOf(a.id))
        var commits = 0
        val changed = original.copy(title = "changed")
        assertFails { store.saveEditor(id, changed.copy(groupId = 99), edits) { commits++ } }
        assertFails { store.saveEditor(id, changed, edits.copy(promoted = setOf(a.id, 99L))) { commits++ } }
        store.refresh()
        assertEquals(0, commits)
        assertEquals("original", store.snapshot.value.todos.single().title)
        assertEquals(listOf(a, b), store.snapshot.value.todos.single().children)
        store.saveEditor(id, changed, edits) { commits++ }
        assertEquals(1, commits)
        val parent = store.snapshot.value.todos.single { it.id == id }
        assertEquals(listOf("kept", "added"), parent.children.map { it.description })
        assertTrue(parent.children.first().completed)
        assertTrue(store.snapshot.value.todos.single { it.title == "promoted" }.completed)
        assertFails { store.saveEditor(id, changed, edits) { commits++ } }
        assertEquals(1, commits)
    }

    @Test fun reviewRollsBackAllRowsAndCanBeRetriedOnce() = fixture { store, _ ->
        val first = AgendaReviewItem(DesktopTodoDraft("a"), listOf("child"), completed = true)
        val second = AgendaReviewItem(DesktopTodoDraft("b", groupId = 73), emptyList())
        var commits = 0
        assertFails { store.saveReviewed(listOf(first, second)) { commits++ } }
        store.refresh()
        assertTrue(store.snapshot.value.todos.isEmpty())
        assertEquals(0, commits)
        store.saveReviewed(listOf(first, second.copy(draft = second.draft.copy(groupId = null)))) { commits++ }
        assertEquals(1, commits)
        assertEquals(2, store.snapshot.value.todos.size)
        val saved = store.snapshot.value.todos.single { it.title == "a" }
        assertTrue(saved.completed)
        assertNotNull(saved.completedAt)
        assertEquals("child", saved.children.single().description)
    }

    @Test fun calendarUsesUnsavedChangesAndHandlesOneEndpointAtMidnight() = fixture { store, dir ->
        store.save(null, DesktopTodoDraft("old"), mapOf(null to listOf("before", "removed")))
        val row = store.snapshot.value.todos.single()
        val (a,b) = row.children
        val draft = row.draft.copy(title = "new", dueDate = "2026-12-14", endTime = "00:25",
            location = "B,109", notes = "notes")
        val edits = AgendaChildEdits(mapOf(null to listOf("last"), a.id to listOf("after")), promoted = setOf(b.id))
        val projected = row.forCalendar(draft, edits)
        val exporter = DesktopAgendaCalendarExporter(dir) {}
        fun export(item: DesktopTodo) = Files.readString(requireNotNull(exporter.send(listOf(item))).file)
        val endOnly = export(projected)
        assertContains(endOnly, "SUMMARY:new")
        assertContains(endOnly, "LOCATION:B\\,109")
        assertContains(endOnly, "DESCRIPTION:notes\\n\\nTasks:\\n- after\\n- last")
        assertContains(endOnly, "DTSTART:20261213T232500")
        assertContains(endOnly, "DTEND:20261214T002500")
        assertContains(export(projected.copy(draft = draft.copy(startTime = "23:55", endTime = null))), "DTEND:20261215T005500")
        assertContains(export(projected.copy(draft = draft.copy(endTime = null))), "DTEND;VALUE=DATE:20261215")
        assertEquals(row, store.snapshot.value.todos.single())
    }
}

package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopAgendaSortTest {
    @Test
    fun undatedAndUnflaggedStayLastInEitherDirection() {
        val unscheduled = todo(1)
        val first = todo(2, due = "2026-12-02", flag = 1)
        val second = todo(3, due = "2026-12-03", flag = 7)
        val rows = listOf(unscheduled, first, second)
        assertEquals(listOf(2L, 3L, 1L), sortAgendaRows(rows, AgendaSort.Due, false).map(DesktopTodo::id))
        assertEquals(listOf(3L, 2L, 1L), sortAgendaRows(rows, AgendaSort.Due, true).map(DesktopTodo::id))
        assertEquals(listOf(3L, 2L, 1L), sortAgendaRows(rows, AgendaSort.Flag, false).map(DesktopTodo::id))
        assertEquals(listOf(2L, 3L, 1L), sortAgendaRows(rows, AgendaSort.Flag, true).map(DesktopTodo::id))
    }

    @Test
    fun pinnedAndCompletedSectionsFollowTheAndroidOrder() {
        val rows = listOf(
            todo(1, completed = "2026-12-01T10:00"),
            todo(2, completed = "2026-12-01T11:00"),
            todo(3),
            todo(4, pinned = true, completed = "2026-12-01T09:00"),
            todo(5, pinned = true)
        )
        assertEquals(listOf(5L, 4L, 3L, 2L, 1L), sortAgendaRows(rows, AgendaSort.Created, true).map(DesktopTodo::id))
    }

    private fun todo(id: Long, due: String? = null, flag: Long = 0, pinned: Boolean = false, completed: String? = null) =
        DesktopTodo(
            id = id,
            draft = DesktopTodoDraft(title = "待办 $id", dueDate = due, flag = flag, pinned = pinned),
            completed = completed != null, createdAt = "2026-12-01T08:00", completedAt = completed,
            deleted = false, group = null, children = emptyList(), ruleId = null, seriesId = null, occurrenceDate = null
        )
}

package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class IosAgendaWidgetEntryTest {
    @Test
    fun widgetRoutesDoNotConflateRepeatedTaps() {
        assertNotSame(IosAgendaWidgetOpen.Add(), IosAgendaWidgetOpen.Add())
        assertFalse(IosAgendaWidgetOpen.Todo(7) == IosAgendaWidgetOpen.Todo(7))
    }

    @Test
    fun ungroupedWidgetInsertClearsOnlyFiltersThatActuallyHideIt() {
        val task = IosTodoDraft(title = "  Submit report  ")
        val before = IosAgendaListFilter(groupId = 33, onlyUngrouped = false, query = "notes")
        assertFalse(before.includes(task))
        val after = before.revealing(task)
        assertEquals(IosAgendaListFilter(null, false, ""), after)
        assertTrue(after.includes(task))

        val matchingQuery = before.copy(query = " REPORT ")
        assertEquals(matchingQuery.copy(groupId = null), matchingQuery.revealing(task))
        val matchingUngrouped = before.copy(groupId = null, onlyUngrouped = true)
        assertEquals(matchingUngrouped.copy(query = ""), matchingUngrouped.revealing(task))
    }

    @Test
    fun explicitlyChosenGroupDoesNotSilentlyMoveTaskOrResetCompatibleFilters() {
        val task = IosTodoDraft(title = "Submit report", groupId = 33)
        val before = IosAgendaListFilter(33, false, "Report")
        assertEquals(before, before.revealing(task))
        val otherGroup = before.copy(groupId = 34)
        val ungroupedFilter = before.copy(groupId = null, onlyUngrouped = true)
        for (filter in listOf(otherGroup, ungroupedFilter)) {
            assertFalse(filter.includes(task))
            assertTrue(filter.revealing(task).includes(task))
            assertEquals("Report", filter.revealing(task).query)
        }
    }
}

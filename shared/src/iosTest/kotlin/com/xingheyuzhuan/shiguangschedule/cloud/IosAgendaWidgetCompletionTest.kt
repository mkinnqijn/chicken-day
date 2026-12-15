package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class IosAgendaWidgetCompletionTest {
    @Test
    fun committedWidgetChangeStillQueuesSyncAndUpdatesRemindersAndCalendarAfterExportFailure() = runBlocking {
        val calls = mutableListOf<String>()
        val result = applyIosWidgetTodoAction(
            write = { calls += "committed"; true },
            enqueueSync = { calls += "sync" },
            readback = { calls += "readback"; true },
            publish = {
                publishIosWidgetAgenda(
                    exportWidget = { calls += "widget"; error("simulated snapshot write failure") },
                    refreshReminders = { calls += "reminders" },
                    refreshCalendar = { calls += "calendar" }
                )
            },
            onInterrupted = { error("the action did not cancel") }
        )
        assertEquals(IosWidgetTodoResult.SavedWidgetStale, result)
        assertEquals(listOf("committed", "sync", "readback", "widget", "reminders", "calendar"), calls)
    }

    @Test
    fun successfulLocalPublicationDoesNotPretendToBeACloudCommit() = runBlocking {
        val calls = mutableListOf<String>()
        val result = applyIosWidgetTodoAction(
            write = { true },
            enqueueSync = {},
            readback = { true },
            publish = {
                publishIosWidgetAgenda(
                    exportWidget = { calls += "widget"; true },
                    refreshReminders = { calls += "reminders"; error("permission revoked") },
                    refreshCalendar = { calls += "calendar" }
                )
            },
            onInterrupted = { error("the action did not cancel") }
        )
        assertEquals(IosWidgetTodoResult.Updated, result)
        assertEquals(listOf("widget", "reminders", "calendar"), calls)
    }

    @Test
    fun staleUndoDoesNotSendCloudMutationAndRepairsOldWidgetIfReadable() = runBlocking {
        val calls = mutableListOf<String>()
        val result = applyIosWidgetTodoAction(
            write = { false },
            enqueueSync = { error("stale request cannot enqueue a mutation") },
            readback = { calls += "readback"; true },
            publish = { calls += "widget"; true },
            onInterrupted = { error("the action did not cancel") }
        )
        assertEquals(IosWidgetTodoResult.StaleRequest, result)
        assertEquals(listOf("readback", "widget"), calls)
    }

    @Test
    fun failedReadbackNeverPublishesAnUnverifiedOldSnapshot() = runBlocking {
        val result = applyIosWidgetTodoAction(
            write = { true },
            enqueueSync = {},
            readback = { false },
            publish = { error("there is no verified current snapshot") },
            onInterrupted = {}
        )
        assertEquals(IosWidgetTodoResult.SavedWidgetStale, result)
    }

    @Test
    fun interruptionAfterCommitDoesNotGetReportedAsSuccess() = runBlocking {
        val calls = mutableListOf<String>()
        assertFailsWith<CancellationException> {
            applyIosWidgetTodoAction(
                write = { true },
                enqueueSync = { calls += "sync" },
                readback = { true },
                publish = { throw CancellationException("widget execution window closed") },
                onInterrupted = { calls += "queue outputs" }
            )
        }
        assertEquals(listOf("sync", "queue outputs"), calls)
    }
}

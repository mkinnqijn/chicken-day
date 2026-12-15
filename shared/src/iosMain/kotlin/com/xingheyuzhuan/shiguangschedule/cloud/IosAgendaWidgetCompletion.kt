package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.CancellationException

internal enum class IosWidgetTodoResult(val wire: String) {
    Updated("updated"),
    SavedWidgetStale("savedWidgetStale"),
    StaleRequest("staleRequest"),
    Failed("failed")
}

internal suspend fun applyIosWidgetTodoAction(
    write: suspend () -> Boolean,
    enqueueSync: () -> Unit,
    readback: suspend () -> Boolean,
    publish: suspend () -> Boolean,
    onInterrupted: () -> Unit
): IosWidgetTodoResult {
    val accepted = write()
    // A disk or widget error must not prevent cloud reconciliation.
    if (accepted) enqueueSync()
    val widgetUpdated = try {
        readback() && publish()
    } catch (cancelled: CancellationException) {
        if (accepted) onInterrupted()
        throw cancelled
    }
    return when {
        !accepted -> IosWidgetTodoResult.StaleRequest
        widgetUpdated -> IosWidgetTodoResult.Updated
        else -> IosWidgetTodoResult.SavedWidgetStale
    }
}

internal suspend fun publishIosWidgetAgenda(
    exportWidget: suspend () -> Boolean,
    refreshReminders: suspend () -> Unit,
    refreshCalendar: suspend () -> Unit
): Boolean {
    val widgetUpdated = refreshAgendaOutput("widget") { check(exportWidget()) }
    refreshAgendaOutput("reminders", refreshReminders)
    refreshAgendaOutput("calendar", refreshCalendar)
    return widgetUpdated
}

internal suspend fun refreshAgendaOutput(label: String, refresh: suspend () -> Unit): Boolean {
    return try {
        refresh()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        println("iOS agenda $label refresh failed")
        false
    }
}

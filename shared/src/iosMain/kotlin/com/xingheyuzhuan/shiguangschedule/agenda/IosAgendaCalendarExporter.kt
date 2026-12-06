@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.AgendaSnapshot
import com.xingheyuzhuan.shiguangschedule.cloud.AgendaTodo
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import platform.EventKit.EKAuthorizationStatusAuthorized
import platform.EventKit.EKAuthorizationStatusFullAccess
import platform.EventKit.EKAuthorizationStatusNotDetermined
import platform.EventKit.EKEntityType
import platform.EventKit.EKEvent
import platform.EventKit.EKEventStore
import platform.EventKit.EKSpan
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIDevice
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal class IosAgendaCalendarExporter {
    private val events = EKEventStore()
    private val defaults = NSUserDefaults.standardUserDefaults
    private val lock = Mutex()

    val automatic get() = defaults.boolForKey(automaticKey)

    suspend fun setAutomatic(enabled: Boolean): Boolean {
        if (enabled && !canEdit(ask = true)) return false
        defaults.setBool(enabled, forKey = automaticKey)
        return true
    }

    suspend fun send(rows: List<AgendaTodo>): Int? = lock.withLock {
        if (!canEdit(ask = true)) return@withLock null
        withContext(Dispatchers.IO) { reconcile(rows) }
    }

    suspend fun refresh(snapshot: AgendaSnapshot) = lock.withLock {
        if (automatic && canEdit(ask = false)) {
            withContext(Dispatchers.IO) {
                reconcile(snapshot.visibleTodos().filterNot(AgendaTodo::completed), snapshot.calendarRetainedIds())
            }
        }
    }

    private suspend fun canEdit(ask: Boolean): Boolean = withContext(Dispatchers.Main) {
        val status = EKEventStore.authorizationStatusForEntityType(EKEntityType.EKEntityTypeEvent)
        when {
            status == EKAuthorizationStatusAuthorized || status == EKAuthorizationStatusFullAccess -> true
            !ask || status != EKAuthorizationStatusNotDetermined -> false
            else -> suspendCoroutine { continuation ->
                val callback: (Boolean, NSError?) -> Unit = { granted, _ -> continuation.resume(granted) }
                if ((UIDevice.currentDevice.systemVersion.substringBefore('.').toIntOrNull() ?: 16) >= 17) {
                    events.requestFullAccessToEventsWithCompletion(callback)
                } else events.requestAccessToEntityType(EKEntityType.EKEntityTypeEvent, callback)
            }
        }
    }

    private fun reconcile(rows: List<AgendaTodo>, retainedIds: Set<String>? = null): Int? {
        val calendar = events.defaultCalendarForNewEvents ?: return null
        val zone = TimeZone.currentSystemDefault()
        val cached = defaults.dictionaryForKey(eventsKey).orEmpty().entries.mapNotNull { (key, value) ->
            val id = key as? String ?: return@mapNotNull null
            val event = value as? String ?: return@mapNotNull null
            id to event
        }.toMap().toMutableMap()
        if (retainedIds != null) {
            for (id in cached.keys - retainedIds) {
                val previous = cached[id]?.let(events::eventWithIdentifier)
                if (previous == null || events.removeEvent(previous, span = EKSpan.EKSpanThisEvent, commit = true, error = null)) {
                    cached.remove(id)
                }
            }
        }
        var saved = 0
        for (row in rows.distinctBy(AgendaTodo::id)) {
            val entry = row.calendarEntry(zone) ?: continue
            val id = row.id.toString()
            val event = cached[id]?.let(events::eventWithIdentifier) ?: EKEvent.eventWithEventStore(events).apply {
                this.calendar = calendar
            }
            val startDate = entry.start.toAppleDate()
            val endDate = entry.end.toAppleDate()
            val location = entry.location
            val notes = entry.notes
            if (event.eventIdentifier != null && event.title == row.title && event.location == location &&
                event.notes == notes && event.startDate == startDate && event.endDate == endDate &&
                event.allDay == entry.allDay) {
                saved++
                continue
            }
            event.title = row.title
            event.location = location
            event.notes = notes
            event.startDate = startDate
            event.endDate = endDate
            event.allDay = entry.allDay
            if (events.saveEvent(event, span = EKSpan.EKSpanThisEvent, commit = true, error = null)) {
                event.eventIdentifier?.let { cached[id] = it }
                saved++
            }
        }
        defaults.setObject(cached, forKey = eventsKey)
        return saved
    }

    private fun Instant.toAppleDate() = NSDate(timeIntervalSinceReferenceDate = epochSeconds.toDouble() - 978_307_200.0)

    private companion object {
        const val automaticKey = "chicken-agenda.automatic-calendar"
        const val eventsKey = "chicken-agenda.calendar-events"
    }
}

internal fun AgendaSnapshot.calendarRetainedIds(): Set<String> = todos.asSequence()
    .filter { !it.deleted && it.dueDate?.agendaDate() != null }
    .map { it.id.toString() }.toSet()

internal data class IosAgendaCalendarEntry(
    val start: Instant, val end: Instant, val allDay: Boolean, val location: String?, val notes: String?
)

internal fun AgendaTodo.calendarEntry(zone: TimeZone): IosAgendaCalendarEntry? {
    val day = dueDate?.agendaDate()?.takeUnless { deleted } ?: return null
    val last = endDate?.agendaDate()?.takeIf { it >= day } ?: day
    val from = startTime.asClock()
    val until = endTime.asClock()
    val midnight = LocalTime(0, 0)
    val allDay = from == null && until == null
    val end = when {
        allDay -> LocalDateTime(last.plus(1, DateTimeUnit.DAY), midnight).toInstant(zone)
        until == null -> LocalDateTime(last, requireNotNull(from)).toInstant(zone) + 1.hours
        else -> {
            val endDay = if (from != null && day == last && until <= from) last.plus(1, DateTimeUnit.DAY) else last
            LocalDateTime(endDay, until).toInstant(zone)
        }
    }
    val start = if (from == null && until != null) end - 1.hours else LocalDateTime(day, from ?: midnight).toInstant(zone)
    val description = buildString {
        append(notes.trim())
        val tasks = children.map { it.description.trim() }.filter(String::isNotEmpty)
        if (tasks.isNotEmpty()) {
            if (isNotEmpty()) append("\n\n")
            append("Tasks:")
            tasks.forEach { append("\n- ").append(it) }
        }
    }
    return IosAgendaCalendarEntry(start, end, allDay, location.ifBlank { null }, description.ifBlank { null })
}

private fun String?.asClock() = this?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

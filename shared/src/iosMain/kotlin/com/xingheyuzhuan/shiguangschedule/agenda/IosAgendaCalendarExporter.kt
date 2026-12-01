@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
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

    suspend fun send(rows: List<IosTodo>): Int? = lock.withLock {
        if (!canEdit(ask = true)) return@withLock null
        withContext(Dispatchers.IO) { reconcile(rows, wholeLibrary = false) }
    }

    suspend fun refresh(rows: List<IosTodo>) = lock.withLock {
        if (automatic && canEdit(ask = false)) {
            reconcile(rows.filterNot(IosTodo::completed), wholeLibrary = true)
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

    private fun reconcile(rows: List<IosTodo>, wholeLibrary: Boolean): Int? {
        val calendar = events.defaultCalendarForNewEvents ?: return null
        val zone = TimeZone.currentSystemDefault()
        val cached = defaults.dictionaryForKey(eventsKey).orEmpty().entries.mapNotNull { (key, value) ->
            val id = key as? String ?: return@mapNotNull null
            val event = value as? String ?: return@mapNotNull null
            id to event
        }.toMap().toMutableMap()
        val expected = rows.filter { !it.deleted && it.dueDate?.agendaDate() != null }
        val desired = expected.mapTo(mutableSetOf()) { it.id.toString() }
        if (wholeLibrary) {
            for (id in cached.keys - desired) {
                val previous = cached[id]?.let(events::eventWithIdentifier)
                if (previous == null || events.removeEvent(previous, span = EKSpan.EKSpanThisEvent, commit = true, error = null)) {
                    cached.remove(id)
                }
            }
        }
        var saved = 0
        for (row in expected) {
            val day = requireNotNull(row.dueDate?.agendaDate())
            val last = row.endDate?.agendaDate()?.takeIf { it >= day } ?: day
            val time = row.startTime.asClock()
            val allDayEvent = time == null && row.endTime == null
            val start = LocalDateTime(day, time ?: LocalTime(0, 0)).toInstant(zone)
            val end = if (allDayEvent) LocalDateTime(last.plus(1, DateTimeUnit.DAY), LocalTime(0, 0)).toInstant(zone)
            else row.endTime.asClock()?.let { LocalDateTime(last, it).toInstant(zone) }?.takeIf { it > start }
                ?: (LocalDateTime(last, time ?: LocalTime(0, 0)).toInstant(zone) + 1.hours)
            val id = row.id.toString()
            val event = cached[id]?.let(events::eventWithIdentifier) ?: EKEvent.eventWithEventStore(events).apply {
                this.calendar = calendar
            }
            val startDate = start.toAppleDate()
            val endDate = end.toAppleDate()
            val location = row.location.ifBlank { null }
            val notes = row.notes.ifBlank { null }
            if (event.eventIdentifier != null && event.title == row.title && event.location == location &&
                event.notes == notes && event.startDate == startDate && event.endDate == endDate &&
                event.allDay == allDayEvent) {
                saved++
                continue
            }
            event.title = row.title
            event.location = location
            event.notes = notes
            event.startDate = startDate
            event.endDate = endDate
            event.allDay = allDayEvent
            if (events.saveEvent(event, span = EKSpan.EKSpanThisEvent, commit = true, error = null)) {
                event.eventIdentifier?.let { cached[id] = it }
                saved++
            }
        }
        defaults.setObject(cached, forKey = eventsKey)
        return saved
    }

    private fun String?.asClock() = this?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

    private fun Instant.toAppleDate() = NSDate(timeIntervalSinceReferenceDate = epochSeconds.toDouble() - 978_307_200.0)

    private companion object {
        const val automaticKey = "chicken-agenda.automatic-calendar"
        const val eventsKey = "chicken-agenda.calendar-events"
    }
}

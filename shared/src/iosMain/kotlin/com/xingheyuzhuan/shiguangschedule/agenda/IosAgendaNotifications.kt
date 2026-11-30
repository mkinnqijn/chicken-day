package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.NSDateComponents
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

internal class IosAgendaNotifications {
    private val center = UNUserNotificationCenter.currentNotificationCenter()
    private val lock = Mutex()

    suspend fun refresh(rows: List<IosTodo>) = lock.withLock {
        val pending = suspendCoroutine<List<UNNotificationRequest>> { continuation ->
            center.getPendingNotificationRequestsWithCompletionHandler {
                continuation.resume(it.orEmpty().filterIsInstance<UNNotificationRequest>())
            }
        }
        val previous = pending.filter { it.identifier.startsWith(agendaReminderPrefix) }
        val authorized = suspendCoroutine<Boolean> { continuation ->
            center.getNotificationSettingsWithCompletionHandler {
                val status = it?.authorizationStatus
                continuation.resume(status == UNAuthorizationStatusAuthorized || status == UNAuthorizationStatusProvisional)
            }
        }
        val zone = TimeZone.currentSystemDefault()
        val now = Clock.System.now()
        val slots = (64 - (pending.size - previous.size)).coerceIn(0, 32)
        val upcoming = if (authorized) rows.filter { !it.completed && !it.deleted }.mapNotNull { row ->
            row.reminderTime(zone)?.takeIf { it > now }?.let { row to it }
        }.sortedBy { it.second }.take(slots) else emptyList()
        val wanted = upcoming.mapTo(mutableSetOf()) { agendaReminderPrefix + it.first.id }
        val obsolete = previous.map { it.identifier }.filterNot(wanted::contains)
        if (obsolete.isNotEmpty()) center.removePendingNotificationRequestsWithIdentifiers(obsolete)

        for ((todo, instant) in upcoming) {
            val time = instant.toLocalDateTime(zone)
            val date = NSDateComponents().apply {
                year = time.year.toLong()
                month = (time.month.ordinal + 1).toLong()
                day = time.day.toLong()
                hour = time.hour.toLong()
                minute = time.minute.toLong()
                second = time.second.toLong()
            }
            val content = UNMutableNotificationContent().apply {
                setTitle(todo.title)
                setSubtitle("日程提醒")
                setBody(todo.location.ifBlank { todo.notes })
                setSound(UNNotificationSound.defaultSound())
            }
            val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(date, repeats = false)
            val request = UNNotificationRequest.requestWithIdentifier(agendaReminderPrefix + todo.id, content, trigger)
            suspendCoroutine { continuation ->
                center.addNotificationRequest(request) { continuation.resume(Unit) }
            }
        }
    }

    private fun IosTodo.reminderTime(zone: TimeZone) = draft.reminder?.let { reminder ->
        val startDate = dueDate?.agendaDate() ?: return@let null
        when (reminder.mode) {
            "BeforeStart" -> {
                val start = startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: return@let null
                LocalDateTime(startDate, start).toInstant(zone) - (reminder.offsetMinutes ?: 0L).coerceAtLeast(0).minutes
            }
            "BeforeDueDate" -> {
                val date = (endDate?.agendaDate() ?: startDate).plus(
                    -(reminder.dayOffset ?: 0L).coerceIn(0, 366).toInt(), DateTimeUnit.DAY)
                val clock = reminder.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: LocalTime(9, 0)
                LocalDateTime(date, clock).toInstant(zone)
            }
            else -> null
        }
    }
}

private const val agendaReminderPrefix = "chicken-agenda-reminder-"

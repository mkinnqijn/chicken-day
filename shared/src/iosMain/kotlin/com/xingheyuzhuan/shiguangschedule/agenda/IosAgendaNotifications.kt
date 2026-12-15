package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import com.xingheyuzhuan.shiguangschedule.service.iosNotificationQueueLock
import com.xingheyuzhuan.shiguangschedule.service.iosReminderSlots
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
import platform.UserNotifications.UNNotificationInterruptionLevel.UNNotificationInterruptionLevelTimeSensitive
import platform.UserNotifications.UNNotificationSettingEnabled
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

    suspend fun refresh(rows: List<IosTodo>) = iosNotificationQueueLock.withLock {
        val pending = pendingRequests()
        val previous = pending.filter { it.identifier.startsWith(agendaReminderPrefix) }
        val settings = notificationSettings()
        val authorized = settings?.authorizationStatus.let {
            it == UNAuthorizationStatusAuthorized || it == UNAuthorizationStatusProvisional
        }
        val zone = TimeZone.currentSystemDefault()
        val now = Clock.System.now()
        val slots = iosReminderSlots(pending.size - previous.size)
        val eligible = rows.filter { !it.completed && !it.deleted && it.draft.reminder != null }
        val existingSnoozes = if (authorized) previous.filter { request ->
            request.identifier.endsWith("-snooze") && eligible.any { request.identifier == snoozeId(it.id) }
        }.take(slots) else emptyList()
        val snoozed = existingSnoozes.mapTo(mutableSetOf()) { it.identifier }
        val base = if (authorized) eligible.filterNot { snoozeId(it.id) in snoozed }.mapNotNull { row ->
            row.reminderTime(zone)?.let { ScheduledReminder(row, it, id(row.id)) }
        }.sortedBy { it.instant } else emptyList()
        val primary = base.filter { it.instant > now }.take(slots - snoozed.size)
        val remaining = slots - snoozed.size - primary.size
        val followUps = (base.filter { it.instant <= now && it.instant + 10.minutes > now } + primary)
            .filter { it.todo.draft.reminder?.persistent == true }.flatMap { request ->
            listOf(5, 10).map { delay ->
                ScheduledReminder(request.todo, request.instant + delay.minutes, "${request.identifier}-follow-$delay")
            }
        }.filter { it.instant > now }.sortedBy { it.instant }.take(remaining)
        val scheduled = primary + followUps
        val wanted = scheduled.mapTo(snoozed) { it.identifier }
        val obsolete = previous.map { it.identifier }.filterNot(wanted::contains)
        if (obsolete.isNotEmpty()) center.removePendingNotificationRequestsWithIdentifiers(obsolete)
        val timeSensitive = settings?.timeSensitiveSetting == UNNotificationSettingEnabled
        scheduled.forEach { schedule(it, zone, timeSensitive && it in primary) }
    }

    suspend fun snooze(todo: IosTodo) = iosNotificationQueueLock.withLock {
        if (todo.completed || todo.deleted || todo.draft.reminder == null) return@withLock
        val settings = notificationSettings() ?: return@withLock
        if (settings.authorizationStatus != UNAuthorizationStatusAuthorized &&
            settings.authorizationStatus != UNAuthorizationStatusProvisional) return@withLock
        val pending = pendingRequests()
        val prefix = id(todo.id)
        val related = pending.map { it.identifier }.filter { it == prefix || it.startsWith("$prefix-") }
        if (pending.size - related.size >= 64) return@withLock
        center.removePendingNotificationRequestsWithIdentifiers(related)
        schedule(ScheduledReminder(todo, Clock.System.now() + 10.minutes, snoozeId(todo.id)),
            TimeZone.currentSystemDefault(), settings.timeSensitiveSetting == UNNotificationSettingEnabled)
    }

    private suspend fun pendingRequests(): List<UNNotificationRequest> = suspendCoroutine { continuation ->
        center.getPendingNotificationRequestsWithCompletionHandler {
            continuation.resume(it.orEmpty().filterIsInstance<UNNotificationRequest>())
        }
    }

    private suspend fun notificationSettings(): platform.UserNotifications.UNNotificationSettings? =
        suspendCoroutine { continuation ->
            center.getNotificationSettingsWithCompletionHandler { continuation.resume(it) }
        }

    private suspend fun schedule(reminder: ScheduledReminder, zone: TimeZone, timeSensitive: Boolean) {
        val (todo, instant, identifier) = reminder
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
            setCategoryIdentifier("chicken-agenda-reminder")
            setUserInfo(mapOf("todoId" to todo.id.toString()))
            if (timeSensitive && todo.draft.reminder?.strong == true) {
                setInterruptionLevel(UNNotificationInterruptionLevelTimeSensitive)
            }
        }
        val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(date, repeats = false)
        val request = UNNotificationRequest.requestWithIdentifier(identifier, content, trigger)
        suspendCoroutine { continuation ->
            center.addNotificationRequest(request) { error ->
                if (error != null) println("Agenda notification scheduling failed: ${error.code}")
                continuation.resume(Unit)
            }
        }
    }

    private fun id(todo: Long) = agendaReminderPrefix + todo
    private fun snoozeId(todo: Long) = id(todo) + "-snooze"

    private data class ScheduledReminder(val todo: IosTodo, val instant: kotlin.time.Instant, val identifier: String)
}

internal fun IosTodo.reminderTime(zone: TimeZone) = draft.reminder?.let { reminder ->
    val startDate = dueDate?.agendaDate() ?: return@let null
    when (reminder.mode) {
        "BeforeStart" -> {
            val start = startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: return@let null
            LocalDateTime(startDate, start).toInstant(zone) - (reminder.offsetMinutes ?: 0L).coerceAtLeast(0).minutes
        }
        "BeforeDueDate" -> {
            val date = (endDate?.agendaDate() ?: startDate).plus(
                -(reminder.dayOffset ?: 0L).coerceIn(0, 366).toInt(), DateTimeUnit.DAY)
            val clock = runCatching { LocalTime.parse(reminder.time ?: agendaMorningReminderTime) }.getOrNull()
                ?: return@let null
            LocalDateTime(date, clock).toInstant(zone)
        }
        else -> null
    }
}

private const val agendaReminderPrefix = "chicken-agenda-reminder-"

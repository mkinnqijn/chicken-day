package com.xingheyuzhuan.shiguangschedule.service

import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeScheduleRepository
import com.xingheyuzhuan.shiguangschedule.tool.IcsExportTool
import com.xingheyuzhuan.shiguangschedule.ui.formatCourseNameForDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.Single
import platform.Foundation.NSDateComponents
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.label_position
import shiguangschedule.shared.generated.resources.label_teacher
import shiguangschedule.shared.generated.resources.notification_title_course_alert
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Clock

internal val iosNotificationQueueLock = Mutex()

private const val COURSE_REMINDER_PREFIX = "course-reminder-"

internal suspend fun requestCourseNotificationPermission(): Boolean = withContext(Dispatchers.Main) {
    suspendCoroutine { continuation ->
        UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(
            options = UNAuthorizationOptionAlert or UNAuthorizationOptionSound
        ) { granted, _ -> continuation.resume(granted) }
    }
}

@Single
internal class IosCourseNotificationScheduler(
    private val appSettingsRepository: AppSettingsRepository,
    private val courseTableRepository: CourseTableRepository,
    private val timeScheduleRepository: TimeScheduleRepository
) {
    private val center = UNUserNotificationCenter.currentNotificationCenter()

    private suspend fun isAuthorized(): Boolean = suspendCoroutine { continuation ->
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            continuation.resume(status == UNAuthorizationStatusAuthorized || status == UNAuthorizationStatusProvisional)
        }
    }

    private suspend fun pendingRequests(): List<UNNotificationRequest> = suspendCoroutine { continuation ->
        center.getPendingNotificationRequestsWithCompletionHandler { requests ->
            continuation.resume(requests.orEmpty().filterIsInstance<UNNotificationRequest>())
        }
    }

    // Run by the serial iOS synchronization receiver so changed settings cannot
    // interleave two rebuilds of the same system queue.
    suspend fun rebuildNotifications() = iosNotificationQueueLock.withLock {
        val pending = pendingRequests()
        val courseRequests = pending.filter { it.identifier.startsWith(COURSE_REMINDER_PREFIX) }
        val settings = appSettingsRepository.getAppSettingsOnce()
        val config = if (settings.reminderEnabled && settings.currentCourseTableId.isNotBlank()) {
            appSettingsRepository.getCourseConfigOnce(settings.currentCourseTableId)
        } else null
        val semesterStart = config?.semesterStartDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (config == null || semesterStart == null || !isAuthorized()) {
            removeObsolete(courseRequests, emptySet())
            return@withLock
        }

        val now = Clock.System.now()
        val timeZone = TimeZone.currentSystemDefault()
        val courses = courseTableRepository.getCoursesWithWeeksByTableId(config.courseTableId).first()
        val candidates = mutableListOf<IosCourseReminder>()
        val slotsByDate = mutableMapOf<LocalDate, List<TimeSlot>>()
        IcsExportTool.processCourseInstances(
            courses = courses,
            getTimeSlotsForDate = { date ->
                slotsByDate.getOrPut(date) { timeScheduleRepository.getEffectiveTimeSlotsOnce(config.courseTableId, date) }
            },
            semesterStartDate = semesterStart,
            semesterTotalWeeks = config.semesterTotalWeeks,
            firstDayOfWeekInt = config.firstDayOfWeek,
            skippedDates = settings.skippedDates
        ) { course, start, _, _ ->
            courseReminder(course, start, settings.remindBeforeMinutes, now, timeZone)?.let(candidates::add)
        }

        val upcoming = takePendingCourseReminders(candidates, pending.size - courseRequests.size)
        val identifiers = upcoming.mapTo(mutableSetOf()) { it.identifier() }
        removeObsolete(courseRequests, identifiers)

        val positionLabel = getString(Res.string.label_position)
        val teacherLabel = getString(Res.string.label_teacher)
        val alertTitle = getString(Res.string.notification_title_course_alert)
        for (reminder in upcoming) {
            val course = reminder.course
            val content = UNMutableNotificationContent().apply {
                setTitle(formatCourseNameForDisplay(course.name).ifBlank { alertTitle })
                setSubtitle(alertTitle)
                setBody(listOfNotNull(
                    course.position.takeIf(String::isNotBlank)?.let { "$positionLabel: $it" },
                    course.teacher.takeIf(String::isNotBlank)?.let { "$teacherLabel: $it" }
                ).joinToString("\n"))
                setCategoryIdentifier("chicken-course-reminder")
                setUserInfo(mapOf("courseId" to course.id))
                setSound(UNNotificationSound.defaultSound())
            }
            val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(
                reminder.fireAt.toLocalDateTime(timeZone).toDateComponents(), repeats = false
            )
            val request = UNNotificationRequest.requestWithIdentifier(reminder.identifier(), content, trigger)
            suspendCoroutine { continuation ->
                center.addNotificationRequest(request) { error ->
                    if (error != null) println("Course notification scheduling failed: ${error.code}")
                    continuation.resume(Unit)
                }
            }
        }
    }

    private fun removeObsolete(previous: List<UNNotificationRequest>, desired: Set<String>) {
        val identifiers = previous.map { it.identifier }.filterNot(desired::contains)
        if (identifiers.isNotEmpty()) center.removePendingNotificationRequestsWithIdentifiers(identifiers)
    }

    private fun IosCourseReminder.identifier(): String = "$COURSE_REMINDER_PREFIX${course.id}-$start"

    private fun LocalDateTime.toDateComponents(): NSDateComponents = NSDateComponents().apply {
        year = this@toDateComponents.year.toLong()
        month = (this@toDateComponents.month.ordinal + 1).toLong()
        day = this@toDateComponents.day.toLong()
        hour = this@toDateComponents.hour.toLong()
        minute = this@toDateComponents.minute.toLong()
        second = this@toDateComponents.second.toLong()
    }
}

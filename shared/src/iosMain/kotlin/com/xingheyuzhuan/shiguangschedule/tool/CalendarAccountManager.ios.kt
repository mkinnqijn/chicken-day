package com.xingheyuzhuan.shiguangschedule.tool

import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWithWeeks
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.jetbrains.compose.resources.getString
import platform.EventKit.EKAlarm
import platform.EventKit.EKAuthorizationStatusAuthorized
import platform.EventKit.EKAuthorizationStatusFullAccess
import platform.EventKit.EKAuthorizationStatusNotDetermined
import platform.EventKit.EKCalendar
import platform.EventKit.EKEntityType
import platform.EventKit.EKEvent
import platform.EventKit.EKEventStore
import platform.EventKit.EKSource
import platform.EventKit.EKSpan
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.UIKit.UIDevice
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.app_name
import shiguangschedule.shared.generated.resources.course_teacher_prefix
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

actual object CalendarAccountManager {
    private const val CALENDAR_IDENTIFIER_KEY = "shiguangschedule.calendar.identifier"
    private const val EVENT_IDENTIFIERS_KEY = "shiguangschedule.calendar.events"
    private const val APPLE_REFERENCE_DATE_EPOCH_SECONDS = 978_307_200.0

    private val eventStore = EKEventStore()
    private val syncMutex = Mutex()

    @OptIn(ExperimentalForeignApi::class)
    actual suspend fun syncCurrentTableToSystemCalendar(
        courses: List<CourseWithWeeks>,
        getTimeSlotsForDate: suspend (LocalDate) -> List<TimeSlot>,
        semesterStartDate: LocalDate,
        semesterTotalWeeks: Int, firstDayOfWeekInt: Int, alarmMinutes: Int?, skippedDates: Set<String>?
    ): Boolean = syncMutex.withLock {
        try {
            if (!ensureCalendarAccess()) return@withLock false

            val calendar = getOrCreateCalendar() ?: return@withLock false
            val timeZone = TimeZone.currentSystemDefault()
            if (!removeOwnedEvents(calendar)) return@withLock false
            val newEvents = mutableListOf<EKEvent>()

            IcsExportTool.processCourseInstances(
                courses = courses,
                getTimeSlotsForDate = getTimeSlotsForDate,
                semesterStartDate = semesterStartDate,
                semesterTotalWeeks = semesterTotalWeeks,
                firstDayOfWeekInt = firstDayOfWeekInt,
                skippedDates = skippedDates
            ) { course, start, end, _ ->
                val event = EKEvent.eventWithEventStore(eventStore).apply {
                    this.calendar = calendar
                    title = course.name
                    location = course.position.takeIf { it.isNotBlank() }
                    notes = course.teacher.takeIf { it.isNotBlank() }?.let { teacher ->
                        getString(Res.string.course_teacher_prefix, teacher)
                    }
                    startDate = dateFromEpochSeconds(start.toInstant(timeZone).epochSeconds.toDouble())
                    endDate = dateFromEpochSeconds(end.toInstant(timeZone).epochSeconds.toDouble())
                    if (alarmMinutes != null && alarmMinutes in 0..60) {
                        addAlarm(EKAlarm.alarmWithRelativeOffset(-(alarmMinutes * 60).toDouble()))
                    }
                }
                check(eventStore.saveEvent(event, span = EKSpan.EKSpanThisEvent, commit = false, error = null))
                newEvents += event
            }

            if (!eventStore.commit(null)) return@withLock false
            platform.Foundation.NSUserDefaults.standardUserDefaults.setObject(
                newEvents.mapNotNull { it.eventIdentifier },
                forKey = EVENT_IDENTIFIERS_KEY
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            eventStore.reset()
        }
    }

    private suspend fun ensureCalendarAccess(): Boolean {
        val status = EKEventStore.authorizationStatusForEntityType(EKEntityType.EKEntityTypeEvent)
        return when (status) {
            EKAuthorizationStatusAuthorized, EKAuthorizationStatusFullAccess -> true
            EKAuthorizationStatusNotDetermined -> requestCalendarAccess()
            else -> false
        }
    }

    private suspend fun requestCalendarAccess(): Boolean = suspendCoroutine { continuation ->
        val completion: (Boolean, NSError?) -> Unit = { granted, _ -> continuation.resume(granted) }
        if (UIDevice.currentDevice.systemVersion.substringBefore('.').toIntOrNull()?.let { it >= 17 } == true) {
            eventStore.requestFullAccessToEventsWithCompletion(completion)
        } else {
            eventStore.requestAccessToEntityType(EKEntityType.EKEntityTypeEvent, completion)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private suspend fun getOrCreateCalendar(): EKCalendar? {
        val defaults = platform.Foundation.NSUserDefaults.standardUserDefaults
        val storedIdentifier = defaults.stringForKey(CALENDAR_IDENTIFIER_KEY)
        val storedCalendar = storedIdentifier?.let { eventStore.calendarWithIdentifier(it) }
        if (storedCalendar != null) return storedCalendar

        val calendarTitle = getString(Res.string.app_name)
        val source = eventStore.defaultCalendarForNewEvents?.source
            ?: eventStore.sources.filterIsInstance<EKSource>().firstOrNull()
            ?: return null
        val calendar = EKCalendar.calendarForEntityType(EKEntityType.EKEntityTypeEvent, eventStore).apply {
            title = calendarTitle
            this.source = source
        }
        return if (eventStore.saveCalendar(calendar, commit = true, error = null)) {
            defaults.setObject(calendar.calendarIdentifier, forKey = CALENDAR_IDENTIFIER_KEY)
            calendar
        } else {
            null
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun removeOwnedEvents(calendar: EKCalendar): Boolean {
        val defaults = platform.Foundation.NSUserDefaults.standardUserDefaults
        val values = defaults.stringArrayForKey(EVENT_IDENTIFIERS_KEY).orEmpty()
        return values.filterIsInstance<String>().all { identifier ->
            val event = eventStore.eventWithIdentifier(identifier)
            event == null || event.calendar?.calendarIdentifier != calendar.calendarIdentifier ||
                eventStore.removeEvent(event, span = EKSpan.EKSpanThisEvent, commit = false, error = null)
        }
    }

    private fun dateFromEpochSeconds(epochSeconds: Double): NSDate {
        return NSDate(timeIntervalSinceReferenceDate = epochSeconds - APPLE_REFERENCE_DATE_EPOCH_SECONDS)
    }
}

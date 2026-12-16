package com.xingheyuzhuan.shiguangschedule

import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoItemWithSubTodos
import com.nevoit.cresto.data.todo.calendar.CalendarSyncStatus
import com.nevoit.cresto.data.todo.calendar.TodoCalendarSyncManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, manifest = Config.NONE)
class TodoCalendarTimingTest {
    private val originalZone = TimeZone.getDefault()
    private val day = LocalDate.parse("2026-12-14")
    private val item = TodoItem(id = 1, title = "Test", dueDate = day)
    private lateinit var manager: TodoCalendarSyncManager
    private lateinit var provider: RecordingCalendar

    @Before fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(*TodoCalendarSyncManager.REQUIRED_PERMISSIONS)
        provider = Robolectric.setupContentProvider(RecordingCalendar::class.java, CalendarContract.AUTHORITY)
        manager = TodoCalendarSyncManager(app)
    }

    @After fun restoreZone() = TimeZone.setDefault(originalZone)

    private fun sync(todo: TodoItem) = runBlocking { manager.sync(TodoItemWithSubTodos(todo, emptyList())) }

    private fun checkRange(todo: TodoItem, from: String, until: String, allDay: Boolean = false) {
        val result = sync(todo)
        assertEquals(result.errorMessage, CalendarSyncStatus.Synced, result.status)
        val values = provider.writes.last()
        val start = values.getAsLong(Events.DTSTART)
        val end = values.getAsLong(Events.DTEND)
        assertTrue("Expected a positive calendar range: $start .. $end", start < end)
        assertEquals(OffsetDateTime.parse(from).toInstant().toEpochMilli(), start)
        assertEquals(OffsetDateTime.parse(until).toInstant().toEpochMilli(), end)
        assertEquals(if (allDay) 1 else 0, values.getAsInteger(Events.ALL_DAY))
        assertEquals(if (allDay) "UTC" else TimeZone.getDefault().id, values.getAsString(Events.EVENT_TIMEZONE))
    }

    @Test fun overnightRangeWorksWithImplicitSameOrStaleEndDateOnInsertAndUpdate() {
        val overnight = item.copy(startTime = LocalTime.of(23, 0), endTime = LocalTime.of(1, 0))
        for (last in listOf(null, day, day.minusDays(2), day.plusDays(1))) {
            checkRange(overnight.copy(endDate = last, calendarEventId = if (last == null) null else 42L),
                "2026-12-14T23:00+08:00", "2026-12-15T01:00+08:00")
        }
        assertEquals(1, provider.inserts)
        assertEquals(3, provider.updates)
        checkRange(overnight.copy(endDate = day, endTime = overnight.startTime),
            "2026-12-14T23:00+08:00", "2026-12-15T23:00+08:00")
    }

    @Test fun missingEndpointKeepsTheSpecifiedDateAcrossMidnight() {
        for (last in listOf(null, day)) {
            checkRange(item.copy(endDate = last, endTime = LocalTime.of(0, 25)),
                "2026-12-13T23:25+08:00", "2026-12-14T00:25+08:00")
            checkRange(item.copy(endDate = last, startTime = LocalTime.of(23, 55)),
                "2026-12-14T23:55+08:00", "2026-12-15T00:55+08:00")
        }
    }

    @Test fun preservesTimedAndExclusiveUtcAllDayRanges() {
        val timed = item.copy(startTime = LocalTime.of(8, 0), endTime = LocalTime.of(9, 30))
        checkRange(timed, "2026-12-14T08:00+08:00", "2026-12-14T09:30+08:00")
        checkRange(timed.copy(endDate = day.plusDays(3), endTime = LocalTime.of(1, 0)),
            "2026-12-14T08:00+08:00", "2026-12-17T01:00+08:00")
        checkRange(item, "2026-12-14T00:00Z", "2026-12-15T00:00Z", allDay = true)
        checkRange(item.copy(endDate = day.plusDays(3)), "2026-12-14T00:00Z", "2026-12-18T00:00Z", allDay = true)
    }

    @Test fun daylightSavingChangesPreserveTimedRangesAndOneHourDefaults() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        val spring = item.copy(dueDate = LocalDate.parse("2026-03-08"))
        checkRange(spring.copy(startTime = LocalTime.of(2, 40), endTime = LocalTime.of(3, 10)),
            "2026-03-08T03:40-04:00", "2026-03-08T04:10-04:00")
        checkRange(spring.copy(endTime = LocalTime.of(3, 30)),
            "2026-03-08T01:30-05:00", "2026-03-08T03:30-04:00")
        checkRange(item.copy(dueDate = LocalDate.parse("2026-11-01"), startTime = LocalTime.of(1, 30)),
            "2026-11-01T01:30-04:00", "2026-11-01T01:30-05:00")
    }

    @Test fun undatedOrUnrepresentableRangeNeverReachesTheProvider() {
        assertEquals(CalendarSyncStatus.SkippedNoDueDate, sync(item.copy(dueDate = null)).status)
        assertEquals(CalendarSyncStatus.Failed, sync(item.copy(endDate = LocalDate.MAX)).status)
        // CalendarContract stores milliseconds. Avoid writing a range truncated to zero.
        assertEquals(CalendarSyncStatus.Failed, sync(item.copy(startTime = LocalTime.NOON,
            endTime = LocalTime.NOON.plusNanos(1))).status)
        assertTrue(provider.writes.isEmpty())
    }

    class RecordingCalendar : ContentProvider() {
        val writes = mutableListOf<ContentValues>()
        var inserts = 0
        var updates = 0
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?) =
            if (uri == Calendars.CONTENT_URI) MatrixCursor(arrayOf(Calendars._ID, Calendars.IS_PRIMARY)).apply {
                addRow(arrayOf(7L, 1))
            } else MatrixCursor(arrayOf(Events._ID)).apply { addRow(arrayOf(42L)) }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            inserts++
            writes += ContentValues(requireNotNull(values))
            return ContentUris.withAppendedId(uri, 42)
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            check(uri == ContentUris.withAppendedId(Events.CONTENT_URI, 42))
            updates++
            writes += ContentValues(requireNotNull(values))
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("Unexpected delete")
    }
}

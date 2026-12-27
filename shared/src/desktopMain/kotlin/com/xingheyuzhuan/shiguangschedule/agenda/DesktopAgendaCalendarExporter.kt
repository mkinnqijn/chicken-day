package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.windows.*
import java.nio.file.Files
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.awt.Desktop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class DesktopCalendarExport(val file: java.nio.file.Path, val count: Int, val opened: Boolean)

internal class DesktopAgendaCalendarExporter(
    private val directory: java.nio.file.Path = dataRoot,
    private val automaticEnabled: () -> Boolean = { WindowsPrefs.getBoolean("calendar.auto", false) },
    private val openFile: (java.nio.file.Path) -> Unit = { Desktop.getDesktop().open(it.toFile()) }
) {
    val automatic get() = automaticEnabled()
    fun setAutomatic(enabled: Boolean) { WindowsPrefs.putBoolean("calendar.auto", enabled) }
    fun refresh(rows: List<DesktopTodo>) { if (automatic) write(rows, "日程.ics") }
    fun send(rows: List<DesktopTodo>): DesktopCalendarExport? {
        val dated = rows.filter { !it.deleted && it.dueDate != null }
        if (dated.isEmpty()) return null
        val file = write(dated, "选中日程.ics")
        val opened = runCatching { openFile(file) }.isSuccess
        return DesktopCalendarExport(file, dated.size, opened)
    }
    private fun write(rows: List<DesktopTodo>, name: String): java.nio.file.Path {
        fun escape(value: String) = value.replace("\\", "\\\\").replace("\r","").replace("\n","\\n").replace(",","\\,").replace(";","\\;")
        val timestamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(Instant.now())
        val lines = mutableListOf("BEGIN:VCALENDAR","VERSION:2.0","PRODID:-//ChickenDay//Agenda//CN")
        for (row in rows.filter { !it.deleted && it.dueDate != null }) {
            val day = runCatching { LocalDate.parse(row.dueDate) }.getOrNull() ?: continue
            fun dayText(d: LocalDate) = d.format(DateTimeFormatter.BASIC_ISO_DATE)
            val last = row.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.takeUnless { it < day } ?: day
            val start = row.startTime?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() }
            val end = row.endTime?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() }
            val notes = buildString {
                append(row.notes.trim())
                val tasks = row.children.map { it.description.trim() }.filter(String::isNotEmpty)
                if (tasks.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append("Tasks:")
                    tasks.forEach { append("\n- ").append(it) }
                }
            }
            lines += listOf("BEGIN:VEVENT","UID:todo-${row.id}@chickenday","DTSTAMP:$timestamp","SUMMARY:${escape(row.title)}",
                "LOCATION:${escape(row.location)}","DESCRIPTION:${escape(notes)}")
            if (start == null && end == null) {
                lines += "DTSTART;VALUE=DATE:${dayText(day)}"
                lines += "DTEND;VALUE=DATE:${dayText(last.plusDays(1))}"
            } else {
                val until = when {
                    end == null -> last.atTime(requireNotNull(start)).plusHours(1)
                    start != null && day == last && end <= start -> last.plusDays(1).atTime(end)
                    else -> last.atTime(end)
                }
                val from = if (start == null) until.minusHours(1) else day.atTime(start)
                val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
                lines += "DTSTART:${stamp.format(from)}"
                lines += "DTEND:${stamp.format(until)}"
            }
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"
        return directory.resolve(name).also { path -> atomicWrite(path) { Files.writeString(it,lines.joinToString("\r\n",postfix="\r\n")) } }
    }
}

/** The optional ICS file is a projection of the committed agenda, not a database operation. */
internal class DesktopAgendaAutoCalendar(private val write: (List<DesktopTodo>) -> Unit) {
    private val mutex = Mutex()
    private val mutableWarning = MutableStateFlow<String?>(null)
    val warning = mutableWarning.asStateFlow()

    suspend fun refresh(currentRows: () -> List<DesktopTodo>): Boolean = mutex.withLock {
        // Read the latest snapshot after acquiring the lock, and don't catch failures reading it.
        val rows = currentRows()
        try {
            withContext(Dispatchers.IO) { write(rows) }
            mutableWarning.value = null
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutableWarning.value = "自动日历文件未更新，待办数据不受影响。"
            false
        }
    }
}

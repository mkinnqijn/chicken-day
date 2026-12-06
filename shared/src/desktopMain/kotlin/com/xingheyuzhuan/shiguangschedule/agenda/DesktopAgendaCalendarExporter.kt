package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.windows.*
import java.nio.file.Files
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.awt.Desktop

internal data class DesktopCalendarExport(val file: java.nio.file.Path, val count: Int, val opened: Boolean)

internal class DesktopAgendaCalendarExporter(
    private val directory: java.nio.file.Path = dataRoot,
    private val openFile: (java.nio.file.Path) -> Unit = { Desktop.getDesktop().open(it.toFile()) }
) {
    val automatic get() = WindowsPrefs.getBoolean("calendar.auto", false)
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
            val day = LocalDate.parse(row.dueDate)
            fun dayText(d: LocalDate) = d.format(DateTimeFormatter.BASIC_ISO_DATE)
            val start = row.startTime
            lines += listOf("BEGIN:VEVENT","UID:todo-${row.id}@chickenday","DTSTAMP:$timestamp","SUMMARY:${escape(row.title)}",
                "LOCATION:${escape(row.location)}","DESCRIPTION:${escape(row.notes)}")
            if (start == null) {
                lines += "DTSTART;VALUE=DATE:${dayText(day)}"
                lines += "DTEND;VALUE=DATE:${dayText(LocalDate.parse(row.endDate ?: row.dueDate).plusDays(1))}"
            } else {
                fun stamp(d: LocalDate, t: String) = dayText(d) + "T" + java.time.LocalTime.parse(t).format(DateTimeFormatter.ofPattern("HHmmss"))
                lines += "DTSTART:${stamp(day,start)}"
                val endTime = row.endTime ?: start.takeIf { row.endDate != null }
                endTime?.let { lines += "DTEND:${stamp(LocalDate.parse(row.endDate ?: row.dueDate), it)}" }
            }
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"
        return directory.resolve(name).also { path -> atomicWrite(path) { Files.writeString(it,lines.joinToString("\r\n",postfix="\r\n")) } }
    }
}

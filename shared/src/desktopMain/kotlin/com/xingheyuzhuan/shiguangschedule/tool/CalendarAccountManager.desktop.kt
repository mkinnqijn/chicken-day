package com.xingheyuzhuan.shiguangschedule.tool

import com.xingheyuzhuan.shiguangschedule.data.db.main.*
import com.xingheyuzhuan.shiguangschedule.windows.*
import kotlinx.datetime.LocalDate
import java.nio.file.Files
import java.awt.Desktop

actual object CalendarAccountManager {
    actual suspend fun syncCurrentTableToSystemCalendar(courses: List<CourseWithWeeks>,
        getTimeSlotsForDate: suspend (LocalDate) -> List<TimeSlot>, semesterStartDate: LocalDate,
        semesterTotalWeeks: Int, firstDayOfWeekInt: Int, alarmMinutes: Int?, skippedDates: Set<String>?): Boolean {
        val content = IcsExportTool.generateIcsFileContent(courses, getTimeSlotsForDate, semesterStartDate,
            semesterTotalWeeks, firstDayOfWeekInt, alarmMinutes, skippedDates)
        val file = dataRoot.resolve("课程表.ics")
        atomicWrite(file) { Files.writeString(it, content) }
        runCatching { Desktop.getDesktop().open(file.toFile()) }
        return true
    }
}

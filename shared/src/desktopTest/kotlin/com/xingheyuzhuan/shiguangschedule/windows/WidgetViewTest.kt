package com.xingheyuzhuan.shiguangschedule.windows

import com.xingheyuzhuan.shiguangschedule.data.db.widget.WidgetCourse
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.*

class WidgetViewTest {
    @Test fun courseModesReflectCurrentTimeAndPreviewTomorrow() {
        val day=LocalDate.of(2026,12,2)
        val today=WidgetCourse("a-$day","工程制图","张老师","A101","08:00","09:30",false,day.toString(),0,"制图")
        val tomorrow=today.copy(id="b-2026-12-03",date="2026-12-03")
        val cancelled=today.copy(id="x-$day",isSkipped=true)
        fun sections(mode:WidgetMode,hour:Int,schedule:List<WidgetCourse> = listOf(today,tomorrow,cancelled))=
            widgetSections(mode,day,LocalTime.of(hour,0),schedule,emptyList(),WidgetPreferences(false,2))
        assertEquals("制图",sections(WidgetMode.Tiny,8).single().second.single().title)
        assertTrue(sections(WidgetMode.Tiny,10).single().second.isEmpty())
        assertEquals("明日课程",sections(WidgetMode.Compact,10).single().first)
        assertEquals(listOf("今天","明天"),sections(WidgetMode.TwoDays,8).map {it.first})
        assertEquals("c-a",sections(WidgetMode.Vertical,8).single().second.single().key)
        assertEquals("B102",sections(WidgetMode.Agenda,8,listOf(today.copy(position="B102",teacher=""))).single().second.single().detail)
    }

    @Test fun deadlinesAndThreeMinuteUndoMatchTheMobileWidget() {
        val day = LocalDate.of(2026, 12, 2)
        fun task(id: Long, start: String?, done: String? = null) = DesktopTodo(id,
            DesktopTodoDraft("事项 $id", day.toString(), startTime=start),
            done != null, day.toString(), done, false, null, emptyList(), null, null, null)
        val tasks = listOf(task(1,"08:00"), task(2,null), task(3,"10:00", "2026-12-02T08:59"),
            task(4,"10:00","2026-12-02T08:57"))
        val arranged = widgetSections(WidgetMode.Tasks, day, LocalTime.of(9,0),emptyList(),tasks,WidgetPreferences(true,3))
        assertEquals(listOf("已逾期", "今天"), arranged.map { it.first })
        val sections = arranged.toMap()
        assertEquals(listOf("t-2","t-3"),sections.getValue("今天").map { it.key })
        assertEquals(listOf("t-1"),sections.getValue("已逾期").map { it.key })
    }

    @Test fun rangeMetadataAndDeadlineBoundariesAreIdenticalOnTheFirstAndLastDay() {
        val start = LocalDate.of(2026, 12, 5)
        val end = start.plusDays(2)
        val timed = DesktopTodo(1, DesktopTodoDraft("跨日", start.toString(), end.toString(),
            "08:30", "12:40", " 教室 "), false, start.toString(), null, false, null, emptyList(), null, null, null)
        val allDay = timed.copy(id = 2, draft = timed.draft.copy(title = "全天", startTime = null, endTime = null))
        fun sections(date: LocalDate, time: LocalTime, rows: List<DesktopTodo> = listOf(timed, allDay)) =
            widgetSections(WidgetMode.Tasks, date, time, emptyList(), rows, WidgetPreferences(true, 3))
        val before = sections(start.minusDays(1), LocalTime.NOON)
        assertEquals(listOf("今天", "明天 12/5"), before.map { it.first })
        val first = sections(start, LocalTime.of(23, 59)).single().second
        assertEquals(listOf("全天", "跨日"), first.map { it.title })
        assertEquals(WidgetTaskMetadata("12/5 - 12/7", "08:30 - 12:40", "教室"), first.last().widgetMetadata)
        assertEquals(WidgetTaskMetadata("12/5 - 12/7", null, "教室"), first.first().widgetMetadata)
        assertEquals(first, sections(end, LocalTime.of(12, 40)).single().second)
        val after = sections(end, LocalTime.of(12, 40, 0, 1))
        assertEquals(listOf("已逾期", "今天"), after.map { it.first })
        assertEquals(listOf("跨日"), after.first().second.map { it.title })
        assertEquals(listOf("全天"), after.last().second.map { it.title })
        assertEquals(listOf("全天", "跨日"), sections(end.plusDays(1), LocalTime.MIDNIGHT).first().second.map { it.title })
        val completion = timed.copy(completed = true, completedAt = "${end}T12:43")
        assertEquals(listOf("跨日"), sections(end, LocalTime.of(12, 45, 59), listOf(completion)).first().second.map { it.title })
        assertEquals(listOf("今天"), sections(end, LocalTime.of(12, 46), listOf(completion)).map { it.first })
    }
}

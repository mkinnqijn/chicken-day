package com.xingheyuzhuan.shiguangschedule

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoStore
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaReviewItem
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.navigation.AddEditCourseChannel
import com.xingheyuzhuan.shiguangschedule.navigation.PresetCourseData
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.koin.mp.KoinPlatform
import platform.posix.getenv
import kotlin.time.Clock

// The fixture and the allowlist are compiled only into the simulator app.
@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun simulatorTestDestination(todos: IosTodoStore): Destination? {
    val route = getenv("CHICKENDAY_XCTEST_SCREEN")?.toKString() ?: return null
    if (route == "SampleAgenda") {
        seedScreenSamples(todos)
        return Destination.TodaySchedule
    }
    return when (route) {
        "CourseSchedule" -> Destination.CourseSchedule
        "DayPlan" -> Destination.DayPlan
        "Settings" -> Destination.Settings
        "TimeScheduleManagement" -> Destination.TimeScheduleManagement
        "ManageCourseTables" -> Destination.ManageCourseTables
        "CourseTableConversion" -> Destination.CourseTableConversion
        "NotificationSettings" -> Destination.NotificationSettings
        "HolidayDateSettings" -> Destination.HolidayDateSettings
        "MoreOptions" -> Destination.MoreOptions
        "OpenSourceLicenses" -> Destination.OpenSourceLicenses
        "QuickActions" -> Destination.QuickActions
        "TweakSchedule" -> Destination.TweakSchedule
        "QuickDelete" -> Destination.QuickDelete
        "CourseManagementList" -> Destination.CourseManagementList
        "StyleSettings" -> Destination.StyleSettings
        "ThemeSettings" -> Destination.ThemeSettings
        "BackupAndRestore" -> Destination.BackupAndRestore
        "LanguageSettings" -> Destination.LanguageSettings
        "AddEditCourse" -> {
            // The course editor awaits the same preset sent by the course list's add button.
            AddEditCourseChannel.sendEvent(PresetCourseData(startSection = 1, endSection = 2))
            Destination.AddEditCourse()
        }
        "CourseManagementDetail" -> Destination.CourseManagementDetail("线性代数")
        "SingleScheduleEdit" -> Destination.SingleScheduleEdit()
        "ComboScheduleEdit" -> Destination.ComboScheduleEdit()
        else -> null
    }
}

private suspend fun seedScreenSamples(todos: IosTodoStore) {
    val tables = KoinPlatform.getKoin().get<CourseTableRepository>()
    val table = tables.getAllCourseTables().first { it.isNotEmpty() }.first()
    if (tables.getCoursesWithWeeksByTableId(table.id).first().isEmpty()) {
        KoinPlatform.getKoin().get<AppSettingsRepository>().setSemesterStartDateFromWeek(16)
        val names = listOf("线性代数", "大学物理", "程序设计与实践", "体育", "中国近现代史纲要")
        for (i in 0 until 15) {
            val section = i / 5 * 3 + 1
            tables.upsertCourse(Course(
                id = "00000000-0000-4000-8000-" + i.toString().padStart(12, '0'),
                courseTableId = table.id, name = names[(i + i / 5) % names.size],
                teacher = "示例教师", position = "教学楼 " + (201 + i), day = i % 5 + 1,
                startSection = section, endSection = section + 1,
                customStartTime = null, customEndTime = null, colorInt = i % 5
            ), (1..20).toList())
        }
    }
    todos.refresh()
    val title = "检查课程设计报告中的图表和参考资料并提交最终版本"
    if (todos.snapshot.value.todos.any { it.title == title }) return
    for (name in listOf("学习", "日常", "活动")) {
        if (todos.snapshot.value.groups.none { it.name == name }) todos.saveGroup(null, name)
    }
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val group = todos.snapshot.value.groups.first { it.name == "学习" }.id
    todos.saveReviewed(listOf(
        AgendaReviewItem(IosTodoDraft(title, dueDate = today.toString(), startTime = "19:00", endTime = "20:30",
            groupId = group, location = "自习室", flag = 3), listOf("检查图表", "核对引用")),
        AgendaReviewItem(IosTodoDraft("归还图书", dueDate = today.plus(-1, DateTimeUnit.DAY).toString()), emptyList()),
        AgendaReviewItem(IosTodoDraft("整理课堂笔记", dueDate = today.toString(), startTime = "14:00",
            endTime = "15:30", groupId = group, location = "教学楼 202"), listOf("检查公式", "整理图表"), completed = true),
        AgendaReviewItem(IosTodoDraft("复习第一章", groupId = group), listOf("完成练习"), completed = true)
    ))
}

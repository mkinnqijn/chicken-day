package com.xingheyuzhuan.shiguangschedule

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import kotlinx.coroutines.flow.first
import androidx.compose.material3.Surface
import com.xingheyuzhuan.shiguangschedule.ui.theme.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.Image
import org.jetbrains.skia.EncodedImageFormat
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.windows.DesktopBackup
import com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.koin.mp.KoinPlatform

@OptIn(ExperimentalTestApi::class)
class DesktopPageInteractionTest {
    @Test fun navigateCreateAndRestoreOffline() {
        initKoin()
        val path = KoinPlatform.getKoin().get<AppStorage>().getDatabasePath("todo_database")
        val cloud = DesktopCloudSync(DesktopTodoStore(path))
        val day = LocalDate.now()
        val title = "桌面验收 " + System.nanoTime()
        val dest = mutableStateOf<Destination>(windowsStartupPage(null))
        var searchSignal by mutableLongStateOf(0L)
        var newTask by mutableStateOf(false)
        var selectedDay by mutableStateOf(day)
        val shortcutFocus = FocusRequester()
        val koin = KoinPlatform.getKoin()
        val repo = koin.get<CourseTableRepository>()
        val settings = koin.get<AppSettingsRepository>()
        val originalSettings = runBlocking { settings.getAppSettingsOnce() }
        val fixtureName = "CI 课表 " + System.nanoTime()
        val courseTitle = "CI 上午课程"
        val alternate = if (day.dayOfWeek == java.time.DayOfWeek.SUNDAY) day.minusDays(1) else day.plusDays(1)
        val table = runBlocking {
            repo.createNewCourseTable(fixtureName)
            val table = repo.getAllCourseTables().first().single { it.name == fixtureName }
            val config = requireNotNull(settings.getCourseConfigOnce(table.id))
            val monday = day.minusDays((day.dayOfWeek.value - 1).toLong())
            settings.insertOrUpdateCourseConfig(config.copy(semesterStartDate = monday.toString(), showWeekends = true))
            settings.insertOrUpdateAppSettings(originalSettings.copy(currentCourseTableId = table.id))
            repo.upsertCourse(Course("ci-" + table.id, table.id, courseTitle, "", "CI 教室",
                day.dayOfWeek.value, null, null, true, "08:30", "09:30", 1), listOf(1))
            table
        }
        val markerName = "CI 日期标记 " + System.nanoTime()
        val markerId = runBlocking { cloud.todos.save(null, DesktopTodoDraft(markerName, alternate.toString())) }
        try { runComposeUiTest {
            setContent {
                val palette = desktopChickenDayColors(false, 0xffff8a30L)
                ShiguangScheduleTheme(palette,false) {
                    Surface(Modifier.fillMaxSize()
                        .onPreviewKeyEvent { event ->
                            windowsWindowShortcut(event, { dest.value = Destination.TodaySchedule; newTask = true },
                                { dest.value = Destination.TodaySchedule; searchSignal++ }, { dest.value = it })
                        }.focusRequester(shortcutFocus).focusable(), color = palette.background) {
                        DesktopPage(dest.value, cloud, selectedDay, { selectedDay = it }, "",
                            { key -> windowsRowDestination(key)?.let { dest.value = it } }, {}, { dest.value = it }, {},
                            newTask, day.toString(), { newTask = false }, null, {}, searchSignal, {}, { searchSignal = 0L })
                    }
                    LaunchedEffect(Unit) { shortcutFocus.requestFocus() }
                }
            }
            fun capture(page: String) {
                val dir = Files.createDirectories(java.nio.file.Path.of("build","reports","windows-screens"))
                val bitmap = onRoot().captureToImage().asSkiaBitmap()
                Image.makeFromBitmap(bitmap).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)?.use { Files.write(dir.resolve("$page.png"),it.bytes) }
                }
            }
            fun shortcut(key: Key) {
                runOnIdle { shortcutFocus.requestFocus() }
                onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }
                waitForIdle()
                windowsTabForKey(key)?.let { assertEquals(it, dest.value) }
            }
            onNodeWithContentDescription("添加新待办事项").assertExists()
            shortcut(Key.Three)
            onAllNodesWithText("今天").onFirst().assertExists()
            val markedDate = onNode(hasContentDescription(alternate.toString()) and
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "有待办"))
            markedDate.assertIsDisplayed().performClick()
            assertEquals(alternate, selectedDay)
            onNodeWithText(markerName).assertIsDisplayed()
            onNodeWithContentDescription("待办操作").performClick()
            onNodeWithText("多选").performClick()
            onNodeWithText("已选 1 项").assertIsDisplayed()
            onNodeWithText("标记").performClick()
            onNodeWithText("蓝").performClick()
            waitUntil(timeoutMillis = 10_000) { cloud.todos.snapshot.value.todos.single { it.id == markerId }.draft.flag == 5L }
            onNodeWithContentDescription(day.toString()).performClick()
            waitUntilAtLeastOneExists(hasText(courseTitle), 15_000)
            val collapsed = hasText("展开月历")
            onNode(collapsed).assertIsDisplayed()
            val agenda = onNodeWithTag("overview-agenda")
            agenda.performMouseInput { moveTo(center); scroll(-900f) }
            onNodeWithText("收起月历").assertIsDisplayed()
            onNodeWithTag("overview-month-grid").performMouseInput {
                moveTo(center)
                press()
                moveBy(Offset(-140f, 0f))
                release()
            }
            val next = java.time.YearMonth.from(day).plusMonths(1)
            waitUntilAtLeastOneExists(hasText("${next.year}年${next.monthValue}月"), 5_000)
            onNodeWithText("今天").performClick()
            waitUntilAtLeastOneExists(hasText("${day.year}年${day.monthValue}月"), 5_000)
            agenda.performMouseInput { moveTo(center); scroll(900f) }
            onNode(collapsed).assertIsDisplayed()
            capture("overview")
            shortcut(Key.Two)
            waitUntilAtLeastOneExists(hasText(courseTitle, substring = true), 15_000)
            capture("courses")
            shortcut(Key.Four)
            val desktopSettings = hasText("Windows 桌面与同步配置")
            waitUntilAtLeastOneExists(desktopSettings, timeoutMillis = 30_000)
            onNode(desktopSettings).assertHasClickAction()
            capture("settings")
            onNodeWithText("待办识别 API").performScrollTo().performClick()
            onNodeWithText("图像模型").assertExists()
            onNodeWithText("API Key").assertExists()
            onNodeWithText("取消").performClick()
            shortcut(Key.One)
            capture("agenda")
            shortcut(Key.N)
            onNodeWithText("新建待办事项").assertExists()
            onNodeWithTag("agenda-editor-title").performTextInput(title)
            onNodeWithContentDescription("完成").performClick()
            waitUntil(timeoutMillis = 15000) { cloud.todos.snapshot.value.todos.any { it.title == title } }
            shortcut(Key.F)
            val search = onNode(hasSetTextAction())
            search.performTextReplacement(title.substringAfterLast(' '))
            onNodeWithText(title).assertIsDisplayed()
            onNodeWithContentDescription("待办操作").performClick()
            onNodeWithText("删除").performClick()
            waitUntil(timeoutMillis = 10_000) { cloud.todos.snapshot.value.todos.single { it.title == title }.deleted }
            onNodeWithText(title).assertDoesNotExist()
            onNodeWithText("撤销").performClick()
            waitUntilAtLeastOneExists(hasText(title), timeoutMillis = 10_000)
            search.performTextReplacement("no-matching-item-" + System.nanoTime())
            onNodeWithText(title).assertDoesNotExist()
            runOnIdle { dest.value = Destination.DayPlan }
            waitUntilAtLeastOneExists(hasText(title), timeoutMillis = 15_000)
            onNodeWithText(title).assertIsDisplayed()
            waitUntilAtLeastOneExists(hasText(courseTitle), 15_000)
            onNodeWithText("08:30–09:30").assertIsDisplayed()
            onNodeWithText("CI 教室").assertIsDisplayed()
            assertTrue(onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top <
                onNodeWithText(courseTitle).fetchSemanticsNode().boundsInRoot.top)
            capture("windows-overview-mixed")
            agenda.performMouseInput { moveTo(center); scroll(-900f) }
            onNodeWithText("收起月历").assertIsDisplayed()
            capture("windows-overview-expanded")
            agenda.performMouseInput { moveTo(center); scroll(900f) }
            onNodeWithText(courseTitle).performClick()
            assertEquals(Destination.AddEditCourse("ci-" + table.id), dest.value)
            runOnIdle { dest.value = Destination.DayPlan }
            assertEquals(day, selectedDay)
            onNodeWithText(title).performClick()
            assertEquals(Destination.TodaySchedule, dest.value)
        } } finally { runBlocking {
            cloud.todos.delete(markerId, hard = false)
            cloud.todos.delete(markerId, hard = true)
            settings.insertOrUpdateAppSettings(originalSettings)
            repo.deleteCourseTable(table)
        } }
        val file = Files.createTempFile("chickenday-acceptance", ".chickenday").toFile()
        val original = cloud.todos.snapshot.value.todos.single { it.title == title }
        try {
            runBlocking {
                WindowsPrefs.put("widget.mode","Compact")
                DesktopBackup.export(cloud,file)
                cloud.todos.save(original.id,original.draft.copy(title="已修改"))
                WindowsPrefs.put("widget.mode","Tiny")
                DesktopBackup.import(cloud,file)
                assertEquals(title,cloud.todos.snapshot.value.todos.single { it.id == original.id }.title)
                assertEquals("Compact",WindowsPrefs.get("widget.mode",""))
            }
        } finally {
            file.delete()
            runBlocking {
                cloud.todos.snapshot.value.todos.filter { it.title == title }.forEach {
                    cloud.todos.delete(it.id, hard = false)
                    cloud.todos.delete(it.id, hard = true)
                }
            }
        }
    }
}

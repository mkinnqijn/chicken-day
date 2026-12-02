package com.xingheyuzhuan.shiguangschedule

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import com.xingheyuzhuan.shiguangschedule.ui.theme.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.Image
import org.jetbrains.skia.EncodedImageFormat
import androidx.compose.ui.Modifier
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
        val dest = mutableStateOf<Destination>(Destination.DayPlan)
        runComposeUiTest {
            setContent {
                val palette = desktopChickenDayColors(false, 0xffff8a30L)
                ShiguangScheduleTheme(palette,false) {
                    Surface(Modifier.fillMaxSize(),color=palette.background) {
                        DesktopPage(dest.value,cloud,day,{}, "", {}, {}, { dest.value=it }, {},
                            false,null,{},null,{},0,{})
                    }
                }
            }
            fun capture(page: String) {
                val dir = Files.createDirectories(java.nio.file.Path.of("build","reports","windows-screens"))
                val bitmap = onRoot().captureToImage().asSkiaBitmap()
                Image.makeFromBitmap(bitmap).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)?.use { Files.write(dir.resolve("$page.png"),it.bytes) }
                }
            }
            capture("overview")
            onAllNodesWithText("今天").onFirst().assertExists()
            runOnIdle { dest.value = Destination.CourseSchedule }
            waitForIdle()
            assertTrue(onAllNodes(hasClickAction()).fetchSemanticsNodes().isNotEmpty())
            capture("courses")
            runOnIdle { dest.value = Destination.Settings }
            val desktopSettings = hasText("Windows 桌面与服务设置")
            waitUntilAtLeastOneExists(desktopSettings, timeoutMillis = 30_000)
            onNode(desktopSettings).assertHasClickAction()
            onNodeWithText("云端账号").assertExists()
            onNodeWithText("云端同步").assertDoesNotExist()
            capture("settings")
            runOnIdle { dest.value = Destination.TodaySchedule }
            capture("agenda")
            onNodeWithContentDescription("添加新待办事项").performClick()
            onNodeWithText("新建待办事项").assertExists()
            onAllNodes(hasSetTextAction()).onFirst().performTextInput(title)
            onNodeWithContentDescription("完成").performClick()
            waitUntil(timeoutMillis = 15000) { cloud.todos.snapshot.value.todos.any { it.title == title } }
            onNodeWithContentDescription("在全部待办事项中搜索").performClick()
            val search = onNode(hasSetTextAction())
            search.performTextReplacement(title.substringAfterLast(' '))
            onNodeWithText(title).assertIsDisplayed()
            search.performTextReplacement("no-matching-item-" + System.nanoTime())
            onNodeWithText(title).assertDoesNotExist()
            runOnIdle { dest.value = Destination.DayPlan }
            waitUntilAtLeastOneExists(hasText(title), timeoutMillis = 15_000)
            onNodeWithText(title).assertIsDisplayed()
        }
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
        } finally { file.delete() }
    }
}

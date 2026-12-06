package com.xingheyuzhuan.shiguangschedule

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoRepository
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import java.io.File
import java.time.LocalDate
import java.util.regex.Pattern
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class NavigationSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext
    private val output by lazy {
        val gradleOutput = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        val directory = gradleOutput?.let(::File)
            ?: File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "chicken-day-ci")
        assertTrue(directory.isDirectory || directory.mkdirs())
        directory
    }

    @Test
    fun opensTabsAndTodoEditor() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val koin = GlobalContext.get()
        val courses = koin.get<CourseTableRepository>()
        val settings = koin.get<AppSettingsRepository>()
        val todos = koin.get<TodoRepository>()
        val today = LocalDate.now()
        val courseTitle = "CI 上午课程"
        val todoTitle = "CI 全天待办"
        val tableName = "CI 总览 ${System.nanoTime()}"
        val previous = runBlocking { settings.getAppSettingsOnce() }
        val table = runBlocking {
            courses.createNewCourseTable(tableName)
            courses.getAllCourseTables().first().single { it.name == tableName }
        }
        var todoId: Int? = null
        try {
            runBlocking {
                val config = requireNotNull(settings.getCourseConfigOnce(table.id))
                val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
                settings.insertOrUpdateCourseConfig(config.copy(semesterStartDate = monday.toString(), showWeekends = true))
                settings.insertOrUpdateAppSettings(previous.copy(currentCourseTableId = table.id))
                courses.upsertCourse(Course("ci-${table.id}", table.id, courseTitle, "", "CI 教室",
                    today.dayOfWeek.value, null, null, true, "08:30", "09:30", 1), listOf(1))
                todoId = todos.insert(TodoItem(title = todoTitle, dueDate = today)).toInt()
            }
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

            openTab("courses", "Courses|课程表|課程表", By.desc(Pattern.compile("Select schedule|选择课表|選擇課表")))
            waitFor(courseTitle, By.textContains(courseTitle))
            screenshot("courses-with-data")
            openTab("settings", "Settings|设置|設定", By.text(Pattern.compile("Settings|设置|設定")))
            val calendarBack = context.getString(com.nevoit.cresto.R.string.back)
            openTab("overview", "Overview|总览|總覽", By.desc(calendarBack))
            val task = waitFor(todoTitle, By.text(todoTitle))
            val course = waitFor(courseTitle, By.textContains(courseTitle))
            assertTrue(task.visibleCenter.y < course.visibleCenter.y)
            screenshot("overview-with-data")
            val add = context.getString(com.nevoit.cresto.R.string.add_new_todo)
            openTab("agenda", "Agenda|日程", By.desc(add))

            clickControl(add, By.desc(add))
            val editor = context.getString(com.nevoit.cresto.R.string.new_todo)
            waitFor(editor, By.text(editor))
            screenshot("todo-editor")
        } finally {
            runBlocking {
                todoId?.let { todos.deletePermanentlyById(it) }
                settings.insertOrUpdateAppSettings(previous)
                courses.deleteCourseTable(table)
            }
        }
    }

    private fun openTab(name: String, labels: String, page: BySelector) {
        clickControl("$name tab", By.desc(Pattern.compile(labels)))
        waitFor("$name screen", page)
        screenshot(name)
    }

    private fun clickControl(label: String, selector: BySelector) {
        repeat(4) { attempt ->
            try {
                var control: UiObject2? = waitFor(label, selector)
                while (control != null && !control.isClickable) control = control.parent
                requireNotNull(control) { "No clickable control for $label" }.click()
                return
            } catch (stale: StaleObjectException) {
                if (attempt == 3) throw stale
                device.waitForIdle(1_000)
            }
        }
    }

    private fun waitFor(label: String, selector: BySelector): UiObject2 {
        val element = device.awaitSmokeControl(selector)
        if (element != null) return element
        screenshot("failure")
        device.dumpWindowHierarchy(File(output, "failure-ui.xml"))
        error("Unable to locate $label")
    }

    private fun screenshot(name: String) {
        assertTrue(device.takeScreenshot(File(output, "$name.png")))
    }
}

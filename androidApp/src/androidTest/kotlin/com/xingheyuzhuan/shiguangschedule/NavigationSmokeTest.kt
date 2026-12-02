package com.xingheyuzhuan.shiguangschedule

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.regex.Pattern
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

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
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

        openTab("courses", "Courses|课程表|課程表")
        openTab("settings", "Settings|设置|設定")
        openTab("overview", "Overview|总览|總覽")

        val agenda = Pattern.compile("Agenda|日程")
        clickControl("agenda", By.desc(agenda))
        val add = context.getString(com.nevoit.cresto.R.string.add_new_todo)
        waitFor(add, By.desc(add))
        screenshot("agenda")

        clickControl(add, By.desc(add))
        val editor = context.getString(com.nevoit.cresto.R.string.new_todo)
        waitFor(editor, By.text(editor))
        screenshot("todo-editor")
    }

    private fun openTab(name: String, labels: String) {
        val label = Pattern.compile(labels)
        clickControl(name, By.desc(label))
        if (name == "settings") {
            // The Settings screen has its own heading with exposed text semantics.
            waitFor("settings heading", By.text(label))
        } else {
            val selected = device.wait(Until.findObject(By.desc(label).selected(true)), 2_000)
                ?: waitFor("selected $name tab", By.selected(true).hasDescendant(By.desc(label)))
            assertTrue(selected.isSelected)
        }
        screenshot(name)
    }

    private fun clickControl(label: String, selector: BySelector) {
        var control: UiObject2? = waitFor(label, selector)
        while (control != null && !control.isClickable) {
            control = control.parent
        }
        requireNotNull(control) { "No clickable control for $label" }.click()
    }

    private fun waitFor(label: String, selector: BySelector): UiObject2 {
        val element = device.wait(Until.findObject(selector), 20_000)
        if (element != null) return element
        screenshot("failure")
        device.dumpWindowHierarchy(File(output, "failure-ui.xml"))
        error("Unable to locate $label")
    }

    private fun screenshot(name: String) {
        assertTrue(device.takeScreenshot(File(output, "$name.png")))
    }
}

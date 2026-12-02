package com.xingheyuzhuan.shiguangschedule

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext

    @Test
    fun opensTabsAndTodoEditor() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

        val tabs = listOf(
            "courses" to "(Courses|课程表|課程表)",
            "settings" to "(Settings|设置|設定)",
            "overview" to "(Overview|总览|總覽)",
            "agenda" to "(Agenda|日程)"
        )
        for ((label, localizedName) in tabs) {
            val description = By.desc(java.util.regex.Pattern.compile(localizedName))
            waitFor(label, description).click()
            val selected = device.wait(Until.findObject(By.desc(java.util.regex.Pattern.compile(localizedName)).selected(true)), 2_000)
                ?: waitFor(label, By.selected(true).hasDescendant(description))
            assertTrue(selected.isSelected)
            screenshot(label)
        }

        val add = context.getString(com.nevoit.cresto.R.string.add_new_todo)
        waitFor(add, By.desc(add)).click()
        val editor = context.getString(com.nevoit.cresto.R.string.new_todo)
        waitFor(editor, By.text(editor))
        screenshot("todo-editor")
    }

    private fun waitFor(label: String, selector: BySelector): UiObject2 =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Unable to locate $label" }

    private fun screenshot(name: String) {
        val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "chicken-day-ci")
        assertTrue(directory.isDirectory || directory.mkdirs())
        assertTrue(device.takeScreenshot(File(directory, "$name.png")))
    }
}

package com.xingheyuzhuan.shiguangschedule

import android.Manifest
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.feature.widget.TodayTodoWidgetReceiver
import java.io.File
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class AgendaWidgetInteractionTest {
    @Test
    fun completesUndoesAndHidesFromTheCornerWithoutOpeningDetails() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val manager = AppWidgetManager.getInstance(context)
        val host = AppWidgetHost(context, 971)
        val widgetId = host.allocateAppWidgetId()
        val provider = ComponentName(context, TodayTodoWidgetReceiver::class.java)
        val width = 250
        val height = 140
        val density = context.resources.displayMetrics.density
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
            if (Build.VERSION.SDK_INT >= 31) {
                putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(width.toFloat(), height.toFloat())))
            }
        }
        val repository = GlobalContext.get().get<TodoRepository>()
        val title = "CI widget " + java.util.UUID.randomUUID().toString().take(6)
        val id = runBlocking { repository.insert(TodoItem(title = title, dueDate = LocalDate.now())).toInt() }
        try {
            instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.BIND_APPWIDGET)
            try {
                assertTrue("Could not bind the agenda widget to its test host", manager.bindAppWidgetIdIfAllowed(widgetId, provider, options))
            } finally {
                instrumentation.uiAutomation.dropShellPermissionIdentity()
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val info = requireNotNull(manager.getAppWidgetInfo(widgetId))
                    // The launcher inflates platform RemoteViews without an AppCompat inflater.
                    val view = host.createView(context, widgetId, info)
                    view.setPadding(0, 0, 0, 0)
                    host.startListening()
                    activity.setContentView(FrameLayout(activity).apply {
                        setPadding(20, 120, 20, 0)
                        addView(view, FrameLayout.LayoutParams((width * density).roundToInt(), (height * density).roundToInt()))
                    })
                }
                val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let(::File)
                val row = device.wait(Until.findObject(By.text(title)), 20_000)
                if (row == null && output != null) {
                    device.takeScreenshot(File(output, "agenda-widget-failure.png"))
                    device.dumpWindowHierarchy(File(output, "agenda-widget-failure.xml"))
                }
                assertNotNull("The widget host displayed no matching task", row)
                val done = context.getString(com.nevoit.cresto.R.string.done)
                val undo = context.getString(com.nevoit.cresto.R.string.restore)
                val hide = context.getString(com.nevoit.cresto.R.string.hide_completed_from_widget)
                fun clickIcon(label: String) {
                    val bounds = requireNotNull(device.wait(Until.findObject(By.desc(label)), 12_000)).visibleBounds
                    assertTrue(device.click(bounds.centerX(), bounds.centerY()))
                }
                fun waitForCompletion(completed: Boolean) = runBlocking {
                    withTimeout(10_000) {
                        while (repository.getTodoByIdSnapshot(id)?.isCompleted != completed) delay(50)
                    }
                }
                clickIcon(done)
                waitForCompletion(true)
                clickIcon(undo)
                waitForCompletion(false)
                clickIcon(done)
                waitForCompletion(true)
                var control: UiObject2? = device.wait(Until.findObject(By.desc(hide)), 12_000)
                while (control != null && !control.isClickable) control = control.parent
                val bounds = requireNotNull(control) { "Hide icon has no dedicated clickable view" }.visibleBounds
                val expected = (48 * density).roundToInt()
                assertTrue("Hide target width was ${bounds.width()}px", abs(bounds.width() - expected) <= 1)
                assertTrue("Hide target height was ${bounds.height()}px", abs(bounds.height() - expected) <= 1)
                output?.let { path ->
                    assertTrue(device.takeScreenshot(File(path, "agenda-widget-hide-target.png")))
                }
                val completed = runBlocking { requireNotNull(repository.getTodoByIdSnapshot(id)) }
                assertTrue(device.click(bounds.left + 1, bounds.bottom - 2))
                assertTrue(device.wait(Until.gone(By.text(title)), 12_000))
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                assertEquals(completed, runBlocking { repository.getTodoByIdSnapshot(id) })
            }
        } finally {
            instrumentation.runOnMainSync { host.stopListening() }
            host.deleteAppWidgetId(widgetId)
            runBlocking { repository.deletePermanentlyById(id) }
        }
    }
}

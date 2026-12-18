package com.xingheyuzhuan.shiguangschedule

import android.Manifest
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ComponentName
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.RemoteViews
import android.util.SizeF
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.feature.settings.util.SettingsManager
import com.nevoit.cresto.feature.widget.TodayTodoWidgetReceiver
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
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
    fun completesUndoesAndHidesFromTheCornerWithoutOpeningDetails() =
        exerciseWidgetCompletion(overdue = false)

    @Test
    fun overdueCheckboxWorksAfterAHostRefreshWithoutLeavingTheWidget() =
        exerciseWidgetCompletion(overdue = true)

    private fun exerciseWidgetCompletion(overdue: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val manager = AppWidgetManager.getInstance(context)
        val host = AgendaTestHost(context)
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
        val date = LocalDate.now().minusDays(if (overdue) 1L else 0L)
        val id = runBlocking { repository.insert(TodoItem(title = title, dueDate = date)).toInt() }
        val oldOverdueSetting = SettingsManager.isWidgetShowOverdue
        instrumentation.runOnMainSync { SettingsManager.isWidgetShowOverdue = overdue }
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
                val row = device.awaitSmokeControl(By.text(title))
                if (row == null && output != null) {
                    device.takeScreenshot(File(output, "agenda-widget-failure.png"))
                    device.dumpWindowHierarchy(File(output, "agenda-widget-failure.xml"))
                }
                assertNotNull("The widget host displayed no matching task", row)
                val done = context.getString(com.nevoit.cresto.R.string.done)
                val undo = context.getString(com.nevoit.cresto.R.string.restore)
                val hide = context.getString(com.nevoit.cresto.R.string.hide_completed_from_widget)
                fun renderedBounds(label: String, clickableAncestor: Boolean = false): Rect {
                    val deadline = SystemClock.uptimeMillis() + 15_000
                    while (SystemClock.uptimeMillis() < deadline) {
                        val update = host.renderedAt
                        if (update != 0L && SystemClock.uptimeMillis() - update >= 650) {
                            try {
                                var node: UiObject2? = device.findObject(By.desc(label))
                                if (clickableAncestor) while (node != null && !node.isClickable) node = node.parent
                                val bounds = node?.visibleBounds
                                if (bounds != null && host.renderedAt == update) return bounds
                            } catch (_: StaleObjectException) {
                                // WidgetHost can replace the RemoteViews between accessibility queries.
                            }
                        }
                        SystemClock.sleep(50)
                    }
                    error("The widget host never settled with a visible control for $label")
                }
                fun clickIcon(label: String) {
                    val artwork = renderedBounds(label)
                    val target = renderedBounds(label, clickableAncestor = true)
                    assertTrue("Checkbox must own its hit area, not use the widget-wide opener: $target",
                        abs(target.width() - (35 * density).roundToInt()) <= 1 &&
                            abs(target.height() - (34 * density).roundToInt()) <= 1)
                    assertTrue(target.contains(artwork))
                    assertTrue(device.click(artwork.centerX(), artwork.centerY()))
                }
                fun waitForCompletion(completed: Boolean) = runBlocking {
                    withTimeout(10_000) {
                        while (repository.getTodoByIdSnapshot(id)?.isCompleted != completed) delay(50)
                    }
                }
                if (overdue) {
                    val beforeRefresh = host.renderedAt
                    TodayTodoWidgetRefresh.request(context, "overdue_checkbox_host_test")
                    runBlocking {
                        withTimeout(15_000) {
                            while (host.renderedAt <= beforeRefresh) delay(50)
                        }
                    }
                }
                clickIcon(done)
                waitForCompletion(true)
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                clickIcon(undo)
                waitForCompletion(false)
                clickIcon(done)
                waitForCompletion(true)
                val expected = (48 * density).roundToInt()
                fun tapHideCorner() {
                    val bounds = renderedBounds(hide, clickableAncestor = true)
                    assertTrue("Hide target width was ${bounds.width()}px", abs(bounds.width() - expected) <= 1)
                    assertTrue("Hide target height was ${bounds.height()}px", abs(bounds.height() - expected) <= 1)
                    assertTrue(device.click(bounds.left + 1, bounds.bottom - 2))
                }
                output?.takeUnless { overdue }?.let { path ->
                    renderedBounds(hide, clickableAncestor = true)
                    assertTrue(device.takeScreenshot(File(path, "agenda-widget-hide-target.png")))
                }
                val completed = runBlocking { requireNotNull(repository.getTodoByIdSnapshot(id)) }
                val beforeTap = host.renderedAt
                tapHideCorner()
                if (!device.wait(Until.gone(By.text(title)), 3_000) &&
                    host.renderedAt != beforeTap && scenario.state == Lifecycle.State.RESUMED) {
                    // Retry the same corner only if a RemoteViews redraw may have interrupted the tap.
                    tapHideCorner()
                }
                assertTrue("The corner tap did not hide the completed row", device.wait(Until.gone(By.text(title)), 12_000))
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                assertEquals(completed, runBlocking { repository.getTodoByIdSnapshot(id) })
            }
        } finally {
            instrumentation.runOnMainSync {
                host.stopListening()
                SettingsManager.isWidgetShowOverdue = oldOverdueSetting
            }
            host.deleteAppWidgetId(widgetId)
            runBlocking { repository.deletePermanentlyById(id) }
        }
    }

    private class AgendaTestHost(context: Context) : AppWidgetHost(context, 971) {
        @Volatile
        var renderedAt = 0L
            private set

        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo): AppWidgetHostView =
            object : AppWidgetHostView(context) {
                override fun updateAppWidget(remoteViews: RemoteViews?) {
                    super.updateAppWidget(remoteViews)
                    renderedAt = SystemClock.uptimeMillis()
                }
            }
    }
}

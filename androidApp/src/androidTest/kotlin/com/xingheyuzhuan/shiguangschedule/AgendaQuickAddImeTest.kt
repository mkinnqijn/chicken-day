package com.xingheyuzhuan.shiguangschedule

import android.content.Intent
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
import android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.nevoit.cresto.R as TodoR
import com.nevoit.cresto.feature.widget.widgetAddTodoIntent
import java.io.File
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgendaQuickAddImeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val density = context.resources.displayMetrics.density
    private val title = By.text(context.getString(TodoR.string.new_todo))

    @Test
    fun coldAndWarmWidgetAddAlignWithInAppAddAboveTheKeyboard() {
        // Use the same intent as Glance, including the trampoline to the singleTask host.
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        context.startActivity(widgetAddTodoIntent(context).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        ))
        val host = requireNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 20_000)) as MainActivity
        try {
            val cold = measureAndDismiss(host, "quick-add-widget-cold")
            control(By.desc(context.getString(TodoR.string.add_new_todo))).click()
            val inApp = measureAndDismiss(host, "quick-add-in-app")
            onMain { host.startActivity(widgetAddTodoIntent(host)) }
            val warm = measureAndDismiss(host, "quick-add-widget-warm")
            assertEquals("Cold widget sheet vs in-app", inApp, cold, 4f)
            assertEquals("Warm widget sheet vs in-app", inApp, warm, 4f)
        } finally {
            onMain { host.finish() }
        }
    }

    private fun control(selector: BySelector) =
        requireNotNull(device.awaitSmokeControl(selector)) { "Missing control: $selector" }

    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask { block() }
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    private fun measureAndDismiss(host: MainActivity, label: String): Float {
        control(title)
        val image = By.desc(context.getString(TodoR.string.extract_from_image))
        control(image)
        device.waitForIdle(2_000)
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { path ->
            val directory = File(path)
            assertTrue(directory.isDirectory || directory.mkdirs())
            assertTrue(device.takeScreenshot(File(directory, "$label.png")))
        }

        val (imeTop, safeTop) = onMain {
            val window = host.window
            assertEquals(SOFT_INPUT_ADJUST_NOTHING, window.attributes.softInputMode and SOFT_INPUT_MASK_ADJUST)
            val insets = requireNotNull(window.decorView.rootWindowInsets)
            val imeHeight = insets.getInsets(WindowInsets.Type.ime()).bottom
            assertTrue("$label: title did not open the keyboard", imeHeight > 0)
            val bounds = host.windowManager.currentWindowMetrics.bounds
            (bounds.bottom - imeHeight) to (bounds.top + insets.getInsets(WindowInsets.Type.statusBars()).top)
        }
        assertTrue("$label: recognition bar clipped", control(image).visibleCenter.y - 28 * density >= safeTop)
        val advanced = control(By.text(context.getString(TodoR.string.advanced)))
        // The last row is separated from the keyboard by only the sheet's own padding.
        val gapDp = (imeTop - advanced.visibleCenter.y) / density
        assertTrue("$label: advanced row is $gapDp dp above keyboard", gapDp in 16f..64f)
        val titleGapDp = (imeTop - control(title).visibleCenter.y) / density

        control(By.desc(context.getString(TodoR.string.cancel))).click()
        assertTrue(device.wait(Until.gone(title), 5_000))
        device.waitForIdle(2_000)
        assertEquals(SOFT_INPUT_ADJUST_PAN, onMain { host.window.attributes.softInputMode and SOFT_INPUT_MASK_ADJUST })
        return titleGapDp
    }
}

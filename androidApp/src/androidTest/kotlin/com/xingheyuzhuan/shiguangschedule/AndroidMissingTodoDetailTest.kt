package com.xingheyuzhuan.shiguangschedule

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.nevoit.cresto.R as TodoR
import com.nevoit.cresto.data.todo.EXTRA_TODO_ID
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.feature.detail.DetailActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class AndroidMissingTodoDetailTest {
    @Test
    fun staleDetailIntentShowsMissingAndFollowsRestoreAndDeletion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val repository = GlobalContext.get().get<TodoRepository>()
        val id = runBlocking { repository.insert(TodoItem(title = "CI stale detail")).toInt() }
        try {
            // Both notification and widget detail links use this activity and this ID extra.
            val stale = Intent(context, DetailActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_TODO_ID, id)
            }
            runBlocking { repository.deleteById(id) }

            ActivityScenario.launch<DetailActivity>(stale).use {
                val missing = By.text(context.getString(TodoR.string.todo_detail_missing))
                val delete = By.desc(context.getString(TodoR.string.delete_current_todo))
                assertNotNull("Stale link never left loading", device.awaitSmokeControl(missing))
                assertFalse(device.hasObject(delete))
                assertFalse(device.hasObject(By.desc(context.getString(TodoR.string.more))))

                runBlocking { assertNotNull(repository.restoreById(id)) }
                assertNotNull("Restored item did not open", device.awaitSmokeControl(delete))
                runBlocking { repository.deleteById(id) }
                assertNotNull("Remote deletion left stale actions", device.awaitSmokeControl(missing))
                assertFalse(device.hasObject(delete))

                val back = By.desc(context.getString(TodoR.string.back))
                requireNotNull(device.awaitSmokeControl(back)).click()
                assertTrue(device.wait(Until.gone(missing), 5_000))
            }
        } finally {
            runBlocking {
                repository.deleteById(id)
                repository.deletePermanentlyById(id)
            }
        }
    }
}

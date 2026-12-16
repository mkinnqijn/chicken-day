package com.xingheyuzhuan.shiguangschedule

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.nevoit.cresto.R as TodoR
import com.nevoit.cresto.data.todo.RepeatFrequency
import com.nevoit.cresto.data.todo.RepeatRuleConfig
import com.nevoit.cresto.data.todo.TodoDatabase
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoReminderMode
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.todo.reminder.ACTION_TODO_REMINDER
import com.nevoit.cresto.data.todo.reminder.EXTRA_REMINDER_TODO_ID
import com.nevoit.cresto.data.todo.reminder.TodoAlarmReceiver
import com.nevoit.cresto.data.utils.EventItem
import com.nevoit.cresto.feature.recognition.RecognitionEvents
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AndroidAgendaEntryFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val repository get() = GlobalContext.get().get<TodoRepository>()

    @Test
    fun openingARealTodoNotificationLetsDetailSoftDeleteOnlyThisOccurrence() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val title = "CI reminder " + UUID.randomUUID().toString().take(8)
        val due = LocalDate.now().minusDays(1)
        val id = runBlocking {
            repository.insert(TodoItem(title = title, dueDate = due, reminderMode = TodoReminderMode.BeforeDueDate),
                repeatRuleConfig = RepeatRuleConfig(RepeatFrequency.Weekly)).toInt()
        }
        try {
            context.sendBroadcast(Intent(context, TodoAlarmReceiver::class.java).apply {
                action = ACTION_TODO_REMINDER
                putExtra(EXTRA_REMINDER_TODO_ID, id)
            })
            device.openNotification()
            requireNotNull(device.awaitSmokeControl(By.text(title))) { "No test reminder in the notification shade" }
                .click()
            val trash = context.getString(TodoR.string.delete_current_todo)
            requireNotNull(device.awaitSmokeControl(By.desc(trash))) { "Notification did not open the to-do detail" }
                .click()
            val onlyThis = context.getString(TodoR.string.only_this_occurrence)
            requireNotNull(device.awaitSmokeControl(By.text(onlyThis))) { "No single-occurrence deletion action" }
                .click()
            runBlocking {
                withTimeout(10_000) {
                    while (repository.getTodoByIdSnapshot(id) != null) delay(50)
                }
                assertNotNull(GlobalContext.get().get<TodoDatabase>().todoDao()
                    .getTodoWithSubTodosByIdIncludingDeletedSnapshot(id)?.todoItem?.deletedAt)
                assertNotNull("Soft deletion must remain undoable", repository.restoreById(id))
                assertEquals(title, repository.getTodoByIdSnapshot(id)?.title)
            }
        } finally {
            runBlocking {
                repository.deleteById(id)
                repository.deletePermanentlyById(id)
            }
        }
    }

    @Test
    fun reopeningWithoutANotificationShowsAStoredShareThatOnlySavesOnConfirmation() {
        val title = "CI share " + UUID.randomUUID().toString().take(8)
        val dao = GlobalContext.get().get<TodoDatabase>().todoDao()
        // Use a synthetic AI response. No account, real content, or network is needed.
        val items = listOf(EventItem(title, LocalDate.now().toString()))
        runBlocking { RecognitionEvents.stageSharedReview(context, items) }
        val batchId = RecognitionEvents.pendingTodos.value.single { it.items == items }.id
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                assertNotNull(device.awaitSmokeControl(By.text(title)))
                assertTrue(runBlocking { dao.getAllTodosSnapshot().none { it.title == title } })
                val confirm = context.getString(TodoR.string.ai_todo_review_insert)
                device.waitForIdle()
                requireNotNull(device.awaitSmokeControl(By.desc(confirm))) { "No review confirmation button" }
                    .click()
                runBlocking {
                    withTimeout(10_000) {
                        while (dao.getAllTodosSnapshot().none { it.title == title }) delay(50)
                    }
                    // Prove the confirmation button carried the durable ID all the way to Room.
                    assertTrue(repository.insertAiGeneratedTodosWithSubTasks(items, batchId).isEmpty())
                    assertEquals(1, dao.getAllTodosSnapshot().count { it.title == title })
                }
            }
        } finally {
            runBlocking {
                RecognitionEvents.pendingTodos.value.filter { review -> review.items.any { it.title == title } }
                    .forEach { RecognitionEvents.clearPendingTodos(context, it.id) }
                dao.getAllTodosSnapshot().filter { it.title == title }.forEach {
                    repository.deleteById(it.id)
                    repository.deletePermanentlyById(it.id)
                }
            }
        }
    }
}

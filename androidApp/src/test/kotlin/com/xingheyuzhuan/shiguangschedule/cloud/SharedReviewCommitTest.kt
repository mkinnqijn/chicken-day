package com.xingheyuzhuan.shiguangschedule.cloud

import android.app.Application
import com.nevoit.cresto.data.todo.TodoDatabase
import com.nevoit.cresto.data.todo.TodoModule
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.todo.calendar.TodoCalendarSyncManager
import com.nevoit.cresto.data.utils.EventItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35], application = Application::class, manifest = Config.NONE,
    shadows = [CloudSyncIntegrationTest.BackupPreferences::class], instrumentedPackages = ["com.tencent.mmkv"]
)
class SharedReviewCommitTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val items = listOf(
        EventItem("First", "2030-01-09", subTasks = listOf("a")),
        EventItem("Second", "2030-01-09", subTasks = listOf("b"))
    )

    @Before @After fun cleanFixture() {
        app.deleteDatabase("todo_database")
    }

    private suspend fun open(block: suspend (TodoDatabase, TodoRepository) -> Unit) {
        val db = TodoModule().provideTodoDatabase(app)
        try {
            block(db, TodoRepository(db.todoDao(), db, TodoCalendarSyncManager(app)))
        } finally {
            db.close()
        }
    }

    @Test fun committedShareIsNotImportedAgainIfTheFileSurvivesRestart() = runBlocking {
        open { _, repo ->
            assertEquals(2, repo.insertAiGeneratedTodosWithSubTasks(items, "one").size)
        }
        open { db, repo ->
            // The original draft can differ from what the user actually approved.
            assertTrue(repo.insertAiGeneratedTodosWithSubTasks(items.reversed(), "one").isEmpty())
            assertEquals(2, db.todoDao().getAllTodosSnapshot().size)
            assertEquals(2, db.todoDao().getAllSubTodosSnapshot().size)
            assertEquals(2, repo.insertAiGeneratedTodosWithSubTasks(items, "another").size)
            assertEquals(4, db.todoDao().getAllTodosSnapshot().size)
        }
    }

    @Test fun failingToInsertTheLastChildRollsBackTheReceiptToo() = runBlocking {
        open { db, repo ->
            val sqlite = db.openHelper.writableDatabase
            sqlite.execSQL("""CREATE TRIGGER fail_child BEFORE INSERT ON sub_todo_items
                WHEN NEW.description = 'b' BEGIN SELECT RAISE(ABORT, 'test child failure'); END""")
            assertTrue(runCatching { repo.insertAiGeneratedTodosWithSubTasks(items, "one") }.isFailure)
            assertTrue(db.todoDao().getAllTodosSnapshot().isEmpty())
            assertTrue(db.todoDao().getAllSubTodosSnapshot().isEmpty())
            sqlite.execSQL("DROP TRIGGER fail_child")
        }
        open { db, repo ->
            assertEquals(2, repo.insertAiGeneratedTodosWithSubTasks(items, "one").size)
            assertEquals(2, db.todoDao().getAllSubTodosSnapshot().size)
        }
    }
}

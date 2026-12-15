package com.xingheyuzhuan.shiguangschedule

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.nevoit.cresto.data.todo.LibraryProblem
import com.nevoit.cresto.data.todo.TodoModule
import com.nevoit.cresto.data.todo.prepareLibrary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TodoDatabaseProtectionTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before @After
    fun cleanFixture() {
        app.deleteDatabase("todo_database")
    }

    private fun raw() = app.openOrCreateDatabase("todo_database", Context.MODE_PRIVATE, null)

    private fun SQLiteDatabase.scalar(sql: String): String =
        rawQuery(sql, null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun createVersion26() {
        val schema = requireNotNull(javaClass.getResourceAsStream("/com.nevoit.cresto.data.todo.TodoDatabase/26.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()) }
        raw().use { db ->
            for (entity in schema.jsonObject.getValue("database").jsonObject.getValue("entities").jsonArray) {
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                for (item in listOf(entity) + entity.jsonObject.getValue("indices").jsonArray) {
                    val sql = item.jsonObject.getValue("createSql").jsonPrimitive.content
                    db.execSQL(sql.replace("\${TABLE_NAME}", table))
                }
            }
            db.execSQL("""INSERT INTO todo_items(id,title,dueDate,creationDateTime,isCompleted,flag,notes,
                reminderPersistent,reminderStrong,seriesId,repeatRuleId)
                VALUES(8,'练习','2026-12-15','2026-12-14T10:00',0,1,'笔记',0,0,'s','r')""")
            db.execSQL("INSERT INTO sub_todo_items VALUES (9,8,'复习',1)")
            db.execSQL("""INSERT INTO repeat_rules(id,seriesId,frequency,interval,monthDay,anchorDate,createNextOnCompletion)
                VALUES ('r','s','Monthly',1,15,'2026-12-15',1)""")
            db.execSQL("CREATE TABLE chicken_local_ids(kind TEXT, local_id INTEGER, uuid TEXT)")
            db.execSQL("INSERT INTO chicken_local_ids VALUES ('todo_items',8,'mapped')")
            db.version = 26
        }
    }

    @Test
    fun supportedUpgradePreservesParentChildrenRulesAndSyncIdentityBeforeRecovery() {
        createVersion26()
        val room = TodoModule().provideTodoDatabase(app)
        var recovered = false
        try {
            assertNull(prepareLibrary(app, { room }) {
                assertEquals(32, room.openHelper.writableDatabase.version)
                recovered = true
            })
            assertTrue(recovered)
        } finally {
            room.close()
        }
        raw().use { db ->
            assertEquals("练习:笔记:复习:mapped", db.scalar("""SELECT title||':'||notes||':'||description||':'||uuid
                FROM todo_items JOIN sub_todo_items ON todo_items.id=parentId
                JOIN chicken_local_ids ON todo_items.id=local_id WHERE todo_items.id=8"""))
            assertEquals("15", db.scalar("SELECT monthDays FROM repeat_rules WHERE id='r'"))
            assertEquals("0::none", db.scalar("SELECT isPinned||':'||location||':'||IFNULL(endDate,'none') FROM todo_items"))
            assertEquals("ok", db.scalar("PRAGMA integrity_check"))
        }
    }

    @Test
    fun unknownUpgradeAndDowngradeNeverOpenAnEmptyReplacementOrRunRecovery() {
        for (version in listOf(24, 33)) {
            cleanFixture()
            createVersion26()
            raw().use { db ->
                db.execSQL("CREATE TABLE other_version_private_data(note TEXT)")
                db.execSQL("INSERT INTO other_version_private_data VALUES ('keep')")
                db.version = version
            }
            val failure = prepareLibrary(app, { error("Must not open Room") }, { error("Must not recover") })
            assertEquals(LibraryProblem.Incompatible(version), failure)
            // Even a caller bypassing the startup gate must not be able to wipe the database.
            val room = TodoModule().provideTodoDatabase(app)
            try {
                assertTrue(runCatching { room.openHelper.writableDatabase }.isFailure)
            } finally {
                room.close()
            }
            raw().use { db ->
                assertEquals(version, db.version)
                assertEquals("keep", db.scalar("SELECT note FROM other_version_private_data"))
                assertEquals("练习", db.scalar("SELECT title FROM todo_items WHERE id=8"))
                assertEquals("复习", db.scalar("SELECT description FROM sub_todo_items WHERE parentId=8"))
            }
        }
    }

    @Test
    fun failedMigrationRollsBackAndCourseRecoveryFailureIsDistinct() {
        createVersion26()
        raw().use { it.execSQL("ALTER TABLE todo_items ADD COLUMN location TEXT") }
        val room = TodoModule().provideTodoDatabase(app)
        try {
            assertEquals(LibraryProblem.CannotOpen, prepareLibrary(app, { room }, { error("Must not recover") }))
        } finally {
            room.close()
        }
        raw().use { db ->
            assertEquals(26, db.version)
            assertEquals("练习", db.scalar("SELECT title FROM todo_items WHERE id=8"))
            assertEquals("0", db.scalar("SELECT count(*) FROM sqlite_master WHERE name='todo_groups'"))
        }
        cleanFixture()
        assertEquals(LibraryProblem.IncompleteRestore,
            prepareLibrary(app, { error("Fresh install has no migration") }, { error("Restore failed") }))
    }
}

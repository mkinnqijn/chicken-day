package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.sqlite.driver.NativeSQLiteDriver
import androidx.sqlite.execSQL
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import com.xingheyuzhuan.shiguangschedule.agenda.calendarEntry
import com.xingheyuzhuan.shiguangschedule.agenda.calendarRetainedIds
import com.xingheyuzhuan.shiguangschedule.agenda.reminderTime
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

class IosAgendaFollowupTest {
    @Test
    fun groupRenamesExcludeTheirOwnName() = temporaryDirectory { dir ->
        val store = IosTodoStore((dir / "groups.sqlite").toString())
        store.saveGroup(null, "Work")
        store.saveGroup(null, " Work ")
        store.saveGroup(null, "Life")
        val id = store.snapshot.value.groups.last().id
        store.saveGroup(id, "Work")
        store.saveGroup(id, "Work (2)")
        assertFails { store.saveGroup(id, " ") }
        assertEquals(listOf("Work", "Work (1)", "Work (2)"), store.snapshot.value.groups.map { it.name })
    }

    @Test
    fun missingReferencesAbortBeforeEditorCommit() = temporaryDirectory { dir ->
        val store = IosTodoStore((dir / "editor.sqlite").toString())
        val id = store.save(null, IosTodoDraft("original"), mapOf(null to listOf("child")))
        val child = store.snapshot.value.todos.single().children.single().id
        store.transaction { it.execute("DELETE FROM sub_todo_items WHERE id=?", listOf(child)) }
        val draft = IosTodoDraft("unsaved")
        var commits = 0
        assertFails { store.save(id, draft, mapOf(child to listOf("edited"))) { commits++ } }
        assertFails { store.save(id, draft.copy(groupId = 99)) { commits++ } }
        store.refresh()
        assertEquals("original", store.snapshot.value.todos.single().title)
        assertEquals(0, commits)
        store.save(id, draft, mapOf(child to listOf(""))) { commits++ }
        assertEquals(1, commits)
        assertEquals("unsaved", store.snapshot.value.todos.single().title)
    }

    @Test
    fun duplicateSeriesMatchTheirOwnOccurrencesAndSubtasks() = temporaryDirectory { dir ->
        val source = IosTodoStore((dir / "source.sqlite").toString())
        val target = IosTodoStore((dir / "target.sqlite").toString())
        val day = LocalDate.parse("2026-12-01")
        val draft = IosTodoDraft("同一标题", day.toString(), rule = AgendaRecurrence(AgendaFrequency.Daily, day))
        val roots = listOf("甲步骤", "乙步骤").map { child ->
            source.save(null, draft, mapOf(null to listOf(child))).also { source.complete(it, true) }
        }.toSet()
        source.transaction { it.execute("UPDATE todo_items SET creationDateTime='2026-12-01T12:00:00'") }
        val original = IosAgendaBackup(source).export()
        val json = syncJson.parseToJsonElement(original.decodeToString()).jsonObject
        val partial = JsonObject(json + mapOf(
            "todos" to JsonArray((json.getValue("todos") as JsonArray).filter {
                it.jsonObject.getValue("id").jsonPrimitive.long in roots
            }.reversed()),
            "subTodos" to JsonArray((json.getValue("subTodos") as JsonArray).filter {
                it.jsonObject.getValue("parentId").jsonPrimitive.long in roots
            })
        )).toString().encodeToByteArray()
        val backup = IosAgendaBackup(target)
        assertEquals(0, backup.preview(original).duplicateCount)
        assertEquals(2, backup.restore(partial))
        val beforePreview = SqlSyncStore.todos(target).snapshot()
        val preview = backup.preview(original)
        assertEquals(4, preview.todoCount)
        assertEquals(4, preview.childCount)
        assertEquals(2, preview.duplicateCount)
        assertEquals(beforePreview, SqlSyncStore.todos(target).snapshot())
        assertEquals(2, backup.restore(original))
        assertEquals(4, backup.preview(original).duplicateCount)
        assertEquals(0, backup.restore(original))
        val byChild = target.snapshot.value.todos.groupBy { it.children.single().description }
        assertEquals(setOf("甲步骤", "乙步骤"), byChild.keys)
        assertEquals(2, byChild.values.map { group -> group.map { it.seriesId }.distinct().single() }.toSet().size)
        for (group in byChild.values) {
            val root = group.single(IosTodo::completed)
            val next = group.single { !it.completed }
            assertEquals("2026-12-02", next.occurrenceDate)
            assertEquals(root.ruleId, next.ruleId)
            assertEquals(root.id, target.transaction {
                it.query("SELECT generatedFromTodoId FROM todo_items WHERE id=?", listOf(next.id))
                    .single().getValue("generatedFromTodoId")
            })
        }
        target.transaction { it.execute("UPDATE todo_items SET title='updated locally'") }
        assertEquals(4, backup.preview(original).duplicateCount)
        assertEquals(0, backup.restore(original))
        assertEquals(4, backup.restore(original, skipDuplicates = false))
        assertEquals(4, target.snapshot.value.todos.map { it.seriesId }.toSet().size)
    }

    @Test
    fun unversionedDatabaseKeepsItsContentsAndStableSyncIds() = temporaryDirectory { dir ->
        val path = (dir / "legacy.sqlite").toString()
        seedLegacyDatabase(path)
        val store = IosTodoStore(path)
        store.refresh()
        val rows = store.snapshot.value.todos.associateBy(IosTodo::id)
        assertEquals(setOf(31L, 44L), rows.keys)
        val root = rows.getValue(31L)
        assertEquals("旧备注", root.notes)
        assertEquals("历史分组", root.group)
        assertTrue(root.completed)
        assertEquals(73L, root.children.single().id)
        assertTrue(root.children.single().completed)
        assertEquals(root.seriesId, rows.getValue(44L).seriesId)
        assertEquals("2026-12-02", rows.getValue(44L).occurrenceDate)
        assertEquals(iosTodoSchemaVersion, store.transaction { it.query("PRAGMA user_version").single().values.single() })
        val sync = SqlSyncStore.todos(store).snapshot()
        assertTrue(RecordKey("todo_items", oldTodoUuid).encoded in sync)
        val mirrorSync = SqlSyncStore.todos(IosTodoStore((dir / "mirror.sqlite").toString()))
        mirrorSync.apply(emptyMap(), sync)
        assertEquals(sync, mirrorSync.snapshot())

        store.saveGroup(null, " 历史分组 ")
        val duplicate = store.snapshot.value.groups.single { it.name == "历史分组 (1)" }
        store.saveGroup(duplicate.id, "历史分组")
        assertEquals(setOf("历史分组", "历史分组 (1)"), store.snapshot.value.groups.map { it.name }.toSet())
        val reopened = IosTodoStore(path)
        reopened.refresh()
        assertEquals(setOf(31L, 44L), reopened.snapshot.value.todos.map(IosTodo::id).toSet())
        assertTrue(RecordKey("todo_items", oldTodoUuid).encoded in SqlSyncStore.todos(reopened).snapshot())
    }

    @Test
    fun failedMigrationRollsBackSchemaAndLeavesRowsReadable() = temporaryDirectory { dir ->
        val path = (dir / "blocked.sqlite").toString()
        seedLegacyDatabase(path)
        NativeSQLiteDriver().open(path).use { it.execSQL("INSERT INTO todo_groups VALUES(18,'历史分组')") }
        val store = IosTodoStore(path)
        assertFails { store.refresh() }
        assertFalse(store.snapshot.value.loaded)
        NativeSQLiteDriver().open(path).use { connection ->
            connection.prepare("PRAGMA user_version").use {
                assertTrue(it.step())
                assertEquals(0L, it.getLong(0))
            }
            connection.prepare("SELECT notes FROM todo_items WHERE id=31").use {
                assertTrue(it.step())
                assertEquals("旧备注", it.getText(0))
            }
            assertFails { connection.prepare("SELECT location FROM todo_items").use { it.step() } }
        }
    }

    @Test
    fun calendarTimingAndCompletionPreserveTheExistingEvent() = temporaryDirectory { dir ->
        val store = IosTodoStore((dir / "calendar.sqlite").toString())
        val draft = IosTodoDraft("日历测试", "2026-12-07", endTime = "18:00", location = "图书馆", notes = " 带书 ")
        val id = store.save(null, draft, mapOf(null to listOf(" 复习 ", "整理")))
        val row = store.snapshot.value.todos.single()
        val event = assertNotNull(row.calendarEntry(TimeZone.UTC))
        assertEquals(Instant.parse("2026-12-07T17:00:00Z"), event.start)
        assertEquals(Instant.parse("2026-12-07T18:00:00Z"), event.end)
        assertEquals("带书\n\nTasks:\n- 复习\n- 整理", event.notes)
        assertEquals("图书馆", event.location)
        val overnight = assertNotNull(row.copy(draft = draft.copy(endTime = "00:30")).calendarEntry(TimeZone.UTC))
        assertEquals(Instant.parse("2026-12-06T23:30:00Z"), overnight.start)
        assertEquals(Instant.parse("2026-12-07T00:30:00Z"), overnight.end)
        store.complete(id, true)
        assertEquals(setOf(id.toString()), store.snapshot.value.calendarRetainedIds())
        assertTrue(store.snapshot.value.visibleTodos().all(IosTodo::completed))
        store.delete(id, false)
        assertTrue(store.snapshot.value.calendarRetainedIds().isEmpty())
    }

    @Test
    fun deadlineDefaultsAndSyncErrorsAreSafe() = temporaryDirectory { dir ->
        val store = IosTodoStore((dir / "reminders.sqlite").toString())
        store.save(null, IosTodoDraft("提醒", "2026-12-05", endDate = "2026-12-07", startTime = "08:30",
            reminder = IosAgendaReminder("BeforeDueDate")))
        val todo = store.snapshot.value.todos.single()
        assertEquals(Instant.parse("2026-12-07T08:00:00Z"), todo.reminderTime(TimeZone.UTC))
        val explicit = todo.copy(draft = todo.draft.copy(reminder = IosAgendaReminder("BeforeDueDate", time = "09:00")))
        assertEquals(Instant.parse("2026-12-07T09:00:00Z"), explicit.reminderTime(TimeZone.UTC))
        val report = CloudSyncReport(FileSystem.SYSTEM, dir / "last-success", ::iosSyncFailureReason)
        report.fail(HttpRequestTimeoutException("https://example.invalid/?credential=private", 500))
        val reason = (report.status.value as CloudStatus.Failed).reason
        assertTrue(reason.contains("超时"))
        assertFalse(reason.contains("private"))
    }

    private fun seedLegacyDatabase(path: String) = NativeSQLiteDriver().open(path).use { db ->
        db.execSQL("""CREATE TABLE todo_items (
            id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, dueDate TEXT, creationDateTime TEXT NOT NULL,
            isCompleted INTEGER NOT NULL, notes TEXT NOT NULL, groupId INTEGER, repeatRuleId TEXT, seriesId TEXT,
            occurrenceDate TEXT, generatedFromTodoId INTEGER
        )""")
        db.execSQL("CREATE TABLE todo_groups (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE repeat_rules (
            id TEXT PRIMARY KEY, seriesId TEXT NOT NULL, frequency TEXT NOT NULL, anchorDate TEXT NOT NULL
        )""")
        db.execSQL("""CREATE TABLE sub_todo_items (
            id INTEGER PRIMARY KEY AUTOINCREMENT, parentId INTEGER NOT NULL REFERENCES todo_items(id) ON DELETE CASCADE,
            description TEXT NOT NULL, isCompleted INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE chicken_local_ids (
            kind TEXT NOT NULL, local_id INTEGER NOT NULL, uuid TEXT NOT NULL,
            PRIMARY KEY(kind, local_id), UNIQUE(kind, uuid)
        )""")
        db.execSQL("INSERT INTO todo_groups VALUES(17,'历史分组')")
        db.execSQL("INSERT INTO repeat_rules VALUES('r','s','Daily','2026-12-01')")
        db.execSQL("""INSERT INTO todo_items VALUES
            (31,'有历史的待办','2026-12-01','2026-12-01T09:00:00',1,'旧备注',17,'r','s','2026-12-01',NULL),
            (44,'重复实例','2026-12-02','2026-12-01T10:00:00',0,'旧备注',17,'r','s','2026-12-02',31)
        """)
        db.execSQL("INSERT INTO sub_todo_items VALUES(73,31,'子任务',1)")
        db.execSQL("INSERT INTO chicken_local_ids VALUES('todo_items',31,'$oldTodoUuid')")
    }

    private fun temporaryDirectory(block: suspend (Path) -> Unit) = runBlocking {
        val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / ("chicken-agenda-followup-" + Uuid.random())
        FileSystem.SYSTEM.createDirectories(directory)
        try {
            block(directory)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }

    private companion object {
        const val oldTodoUuid = "a92457a6-9853-4bcf-baa6-549c5a8d7123"
    }
}

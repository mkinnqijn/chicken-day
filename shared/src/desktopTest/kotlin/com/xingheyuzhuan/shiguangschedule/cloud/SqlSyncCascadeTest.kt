package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class SqlSyncCascadeTest {
    // Run the production store against the exported Room schemas, including the real FK actions.
    private class Device(agenda: Boolean = false) : LocalSyncStore, SyncSql, SyncSqlConnection, SyncCheckpoint, AutoCloseable {
        private val db = BundledSQLiteDriver().open(":memory:")
        private val store = if (agenda) SqlSyncStore.todos(this) else SqlSyncStore.courses(this)
        private var checkpoint = syncJson.encodeToString(SyncState())
        var beforeApply: (suspend () -> Unit)? = null

        init {
            db.execSQL("PRAGMA foreign_keys=ON")
            val schema = if (agenda) "/com.nevoit.cresto.data.todo.TodoDatabase/32.json"
                else "/com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase/7.json"
            val database = checkNotNull(javaClass.getResourceAsStream(schema)).bufferedReader().use {
                Json.parseToJsonElement(it.readText()).jsonObject.getValue("database").jsonObject
            }
            for (entity in database.getValue("entities").jsonArray.map { it.jsonObject }) {
                val name = entity.getValue("tableName").jsonPrimitive.content
                fun create(item: JsonObject) =
                    db.execSQL(item.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", name))
                create(entity)
                entity["indices"]?.jsonArray?.forEach { create(it.jsonObject) }
            }
        }

        fun exec(vararg statements: String) = statements.forEach { db.execSQL(it) }
        override fun close() = db.close()
        override suspend fun <T> transaction(block: suspend (SyncSqlConnection) -> T): T {
            db.execSQL("BEGIN IMMEDIATE")
            return try {
                block(this).also { db.execSQL("COMMIT") }
            } catch (e: Throwable) {
                db.execSQL("ROLLBACK")
                throw e
            }
        }
        override suspend fun query(sql: String, args: List<Any?>) =
            db.prepare(sql).use { it.bindSyncArgs(args); it.readSyncRows() }
        override suspend fun execute(sql: String, args: List<Any?>) {
            db.prepare(sql).use { it.bindSyncArgs(args); it.step() }
        }
        override suspend fun read() = syncJson.decodeFromString<SyncState>(checkpoint)
        override suspend fun write(state: SyncState) { checkpoint = syncJson.encodeToString(state) }
        override suspend fun backupBeforeFirstMerge() = Unit
        override suspend fun snapshot() = store.snapshot()
        override suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>) {
            val run = beforeApply
            beforeApply = null
            run?.invoke()
            store.apply(expected, changes)
        }
        suspend fun sync(ledger: Ledger) = SyncEngine(this, this).sync(ledger)
    }

    private class Ledger : CloudTransport {
        val log = mutableListOf<CloudChange>()
        private val receipts = mutableSetOf<String>()
        var offline = false
        var loseAck = false
        override suspend fun pull(after: Long, limit: Int) = log.drop(after.toInt()).take(limit)
        override suspend fun push(deviceId: String, batch: CloudBatch): Boolean {
            if (offline) throw IOException("disconnected before commit")
            if (batch.id in receipts) return true
            for (m in batch.changes) {
                if ((log.lastOrNull { it.kind == m.kind && it.id == m.id }?.version ?: 0L) != m.baseVersion) return false
            }
            for (m in batch.changes) {
                log += CloudChange(log.size + 1L, m.kind, m.id, m.baseVersion + 1, m.body, m.conflict)
            }
            receipts += batch.id
            if (loseAck) throw IOException("lost reply after commit")
            return true
        }
    }

    private val table = "INSERT INTO course_tables VALUES ('t','term',1)"
    private val course = "INSERT INTO courses(id,courseTableId,name,teacher,position,day,isCustomTime,colorInt) " +
        "VALUES ('c','t','math','','',1,0,0)"
    private val week = "INSERT INTO course_weeks VALUES ('c',15)"
    private val nextWeek = "INSERT INTO course_weeks SELECT id,16 FROM courses"

    private fun race(
        seed: List<String>, delete: String, edit: String, kind: String,
        agenda: Boolean = false, nullified: String? = null
    ) = runBlocking {
        val server = Ledger()
        Device(agenda).use { a -> Device(agenda).use { b ->
            a.exec(*seed.toTypedArray())
            a.sync(server)
            b.sync(server)
            a.exec(delete)
            a.sync(server)
            val authoritative = a.snapshot()
            val before = b.snapshot()
            lateinit var changed: Map.Entry<String, JsonObject>
            b.beforeApply = {
                b.exec(edit)
                changed = b.snapshot().entries.single { it.value != before[it.key] }
                assertTrue(changed.key.startsWith("$kind/"))
            }
            server.offline = true
            assertFailsWith<IOException> { b.sync(server) }
            assertEquals(changed.value, b.snapshot()[changed.key])
            assertTrue(server.log.none { it.conflict != null })
            server.offline = false
            server.loseAck = true
            assertFailsWith<IOException> { b.sync(server) }
            // Even if the response is lost, the local edit is not removed before acknowledgement.
            assertEquals(changed.value, b.snapshot()[changed.key])
            val export = server.pull(0, 250).filter { it.conflict != null }
            val archived = syncJson.decodeFromString<List<CloudChange>>(syncJson.encodeToString(export)).single()
            assertEquals(changed.key, archived.key)
            assertEquals(changed.value, archived.conflict?.get("local"))

            server.loseAck = false
            assertEquals(1, b.sync(server))
            a.sync(server)
            assertEquals(authoritative, a.snapshot())
            assertEquals(authoritative, b.snapshot())
            if (nullified == null) {
                assertFalse(changed.key in b.snapshot())
            } else {
                assertEquals(JsonObject(changed.value + (nullified to JsonNull)), b.snapshot()[changed.key])
            }
            val count = server.log.size
            b.sync(server)
            a.sync(server)
            assertEquals(count, server.log.size)
            assertEquals(1, server.log.count { it.conflict != null })
        } }
    }

    @Test fun addingWeekDuringCourseOrWholeTableDeletionArchivesTheWeekBeforeDeleting() {
        for (delete in listOf("DELETE FROM courses", "DELETE FROM course_tables")) {
            race(listOf(table, course, week), delete, nextWeek, "course_weeks")
        }
    }

    @Test fun editingCourseWhileItsTableIsDeletedArchivesTheEditedBody() =
        race(listOf(table, course, week), "DELETE FROM course_tables", "UPDATE courses SET name='changed'", "courses")

    @Test fun editingSemesterSettingsDuringTableDeletionArchivesTheEditedConfiguration() = race(
        listOf(table, "INSERT INTO course_table_config VALUES('t',0,NULL,20,1)"),
        "DELETE FROM course_tables", "UPDATE course_table_config SET semesterTotalWeeks=18", "course_table_config"
    )

    @Test fun editingSubtaskDuringPurgeArchivesItWithTheOriginalWireParent() = race(
        listOf("INSERT INTO todo_items(id,title,creationDateTime,isCompleted,flag,notes,location,reminderPersistent," +
            "reminderStrong) VALUES (11,'todo','2026-12-15T10:00',0,0,'','',0,0)",
            "INSERT INTO sub_todo_items VALUES(23,11,'child',0)"),
        "DELETE FROM todo_items", "UPDATE sub_todo_items SET description='edited'", "sub_todo_items", agenda = true
    )

    @Test fun insertingTimeSlotOrRestrictedRuleWhileTimetableIsDeletedReplansSafely() {
        val times = "INSERT INTO time_tables VALUES('s','schedule',1,45,10)"
        val combo = "INSERT INTO time_table_combos VALUES('k','combo',NULL,1)"
        race(listOf(times), "DELETE FROM time_tables",
            "INSERT INTO time_slots SELECT id,1,'08:00','08:45',NULL FROM time_tables", "time_slots")
        val rule = "INSERT INTO time_table_combo_rules SELECT 'r',k.id,s.id,'2026-12-01','2026-12-31' " +
            "FROM time_table_combos k,time_tables s"
        race(listOf(times, combo), "DELETE FROM time_tables", rule, "time_table_combo_rules")
        race(listOf(times, combo), "DELETE FROM time_table_combos", rule, "time_table_combo_rules")
    }

    @Test fun assigningNewBindingDuringTimeTargetDeletionArchivesTheLink() {
        val times = "INSERT INTO time_tables VALUES('s','schedule',1,45,10)"
        val combo = "INSERT INTO time_table_combos VALUES('k','combo',NULL,1)"
        for ((type, parent) in listOf("SINGLE" to "time_tables", "COMBO" to "time_table_combos")) {
            race(listOf(table, times, combo), "DELETE FROM $parent",
                "INSERT INTO course_time_bindings SELECT t.id,'$type',p.id FROM course_tables t,$parent p",
                "course_time_bindings")
        }
        race(listOf(times, combo), "DELETE FROM time_tables",
            "UPDATE time_table_combos SET baseTimeTableId=(SELECT id FROM time_tables)",
            "time_table_combos", nullified = "baseTimeTableId")
    }

    @Test fun lateReparentKeepsOldTableUntilNewOneIsAvailableWithoutExhaustingRetries() = runBlocking {
        val server = Ledger()
        Device().use { b ->
            b.exec(table, course, week)
            b.sync(server)
            val before = b.snapshot()
            val old = server.log.single { it.kind == "course_tables" }
            val c = server.log.single { it.kind == "courses" }
            val newId = syncUuid("course_tables", "new")
            val moved = JsonObject(c.body!! + ("courseTableId" to JsonPrimitive(newId)))
            assertTrue(server.push("a", CloudBatch("move", listOf(
                CloudMutation(c.kind, c.id, c.version, moved),
                CloudMutation(old.kind, old.id, old.version, null)
            ))))
            repeat(2) {
                assertEquals(0, b.sync(server))
                assertEquals(before, b.snapshot())
            }
            val newTable = JsonObject(old.body!! + ("id" to JsonPrimitive(newId)))
            assertTrue(server.push("a", CloudBatch("parent", listOf(
                CloudMutation(old.kind, newId, 0, newTable)
            ))))
            val count = server.log.size
            repeat(2) { assertEquals(0, b.sync(server)) }
            val after = b.snapshot()
            assertFalse(old.key in after)
            assertEquals(newTable, after["course_tables/$newId"])
            assertEquals(moved, after[c.key])
            assertEquals(before.size, after.size)
            assertEquals(count, server.log.size)
        }
    }

    @Test fun ordinaryRemovalOfOptionalParentUsesFallbackWithoutConflict() = runBlocking {
        val server = Ledger()
        Device().use { a -> Device().use { b ->
            a.exec("INSERT INTO time_tables VALUES('s','schedule',1,45,10)",
                "INSERT INTO time_table_combos VALUES('k','combo','s',1)")
            a.sync(server)
            b.sync(server)
            a.exec("DELETE FROM time_tables")
            a.sync(server)
            assertEquals(0, b.sync(server))
            assertEquals(a.snapshot(), b.snapshot())
            assertEquals(JsonNull, b.snapshot().values.single()["baseTimeTableId"])
        } }
    }

    @Test fun ordinaryDeletionStillConvergesWithoutConflictsOrRestoringAnything() = runBlocking {
        val server = Ledger()
        Device().use { a -> Device().use { b ->
            a.exec(table, course, week)
            a.sync(server)
            b.sync(server)
            a.exec("DELETE FROM course_tables")
            a.sync(server)
            val count = server.log.size
            repeat(2) { assertEquals(0, b.sync(server)); a.sync(server) }
            assertTrue(a.snapshot().isEmpty() && b.snapshot().isEmpty())
            assertEquals(count, server.log.size)
        } }
    }
}

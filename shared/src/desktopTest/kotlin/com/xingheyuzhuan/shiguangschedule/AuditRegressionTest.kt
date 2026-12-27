package com.xingheyuzhuan.shiguangschedule

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.sun.net.httpserver.HttpServer
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import com.xingheyuzhuan.shiguangschedule.cloud.CloudBatch
import com.xingheyuzhuan.shiguangschedule.cloud.CloudChange
import com.xingheyuzhuan.shiguangschedule.cloud.CloudTransport
import com.xingheyuzhuan.shiguangschedule.cloud.LocalSyncStore
import com.xingheyuzhuan.shiguangschedule.cloud.SqlSyncStore
import com.xingheyuzhuan.shiguangschedule.cloud.SyncCheckpoint
import com.xingheyuzhuan.shiguangschedule.cloud.SyncEngine
import com.xingheyuzhuan.shiguangschedule.cloud.SyncSql
import com.xingheyuzhuan.shiguangschedule.cloud.SyncSqlConnection
import com.xingheyuzhuan.shiguangschedule.cloud.SyncState
import com.xingheyuzhuan.shiguangschedule.cloud.bindSyncArgs
import com.xingheyuzhuan.shiguangschedule.cloud.readSyncRows
import com.xingheyuzhuan.shiguangschedule.cloud.syncJson
import com.xingheyuzhuan.shiguangschedule.data.api.webdav.WebDavClient
import com.xingheyuzhuan.shiguangschedule.data.api.webdav.WebDavConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWeek
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWithWeeks
import com.xingheyuzhuan.shiguangschedule.data.db.main.MIGRATION_1_2
import com.xingheyuzhuan.shiguangschedule.data.db.main.MIGRATION_2_3
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabaseConstructor
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.model.resolveSkippedDateSources
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeScheduleRepository
import com.xingheyuzhuan.shiguangschedule.tool.IcsExportTool
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Path.Companion.toOkioPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuditRegressionTest {
    private class MemoryDataStore<T>(initial: T) : DataStore<T> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (T) -> T): T =
            transform(data.value).also { data.value = it }
    }

    private class MemorySyncDevice : LocalSyncStore, SyncSql, SyncSqlConnection, SyncCheckpoint, AutoCloseable {
        private val db = BundledSQLiteDriver().open(":memory:")
        private val store = SqlSyncStore.todos(this)
        private var checkpoint = syncJson.encodeToString(SyncState())
        var beforeApply: (suspend () -> Unit)? = null
        var failApplyOnce: Boolean = false

        init {
            db.execSQL("PRAGMA foreign_keys=ON")
            val database = checkNotNull(javaClass.getResourceAsStream("/com.nevoit.cresto.data.todo.TodoDatabase/32.json"))
                .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject.getValue("database").jsonObject }
            for (entity in database.getValue("entities").jsonArray.map { it.jsonObject }) {
                val name = entity.getValue("tableName").jsonPrimitive.content
                fun create(item: JsonObject) =
                    db.execSQL(item.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", name))
                create(entity)
                entity["indices"]?.jsonArray?.forEach { create(it.jsonObject) }
            }
        }

        fun exec(sql: String) = db.execSQL(sql)
        override fun close() = db.close()
        override suspend fun <T> transaction(block: suspend (SyncSqlConnection) -> T): T {
            db.execSQL("BEGIN IMMEDIATE")
            return try {
                block(this).also { db.execSQL("COMMIT") }
            } catch (e: Throwable) {
                runCatching { db.execSQL("ROLLBACK") }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
        }
        override suspend fun query(sql: String, args: List<Any?>) =
            db.prepare(sql).use { it.bindSyncArgs(args); it.readSyncRows() }
        override suspend fun execute(sql: String, args: List<Any?>) {
            db.prepare(sql).use { it.bindSyncArgs(args); it.step() }
        }
        override suspend fun read(): SyncState = syncJson.decodeFromString(checkpoint)
        override suspend fun write(state: SyncState) { checkpoint = syncJson.encodeToString(state) }
        override suspend fun backupBeforeFirstMerge() = Unit
        override suspend fun snapshot() = store.snapshot()
        override suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>) {
            if (failApplyOnce) {
                failApplyOnce = false
                error("simulated apply failure")
            }
            beforeApply?.let { hook ->
                beforeApply = null
                hook()
            }
            store.apply(expected, changes)
        }
        suspend fun sync(ledger: MemoryLedger) = SyncEngine(this, this).sync(ledger)
    }

    private class MemoryLedger : CloudTransport {
        val log = mutableListOf<CloudChange>()
        private val receipts = mutableSetOf<String>()
        override suspend fun pull(after: Long, limit: Int) = log.drop(after.toInt()).take(limit)
        override suspend fun push(deviceId: String, batch: CloudBatch): Boolean {
            if (batch.id in receipts) return true
            for (m in batch.changes) {
                if ((log.lastOrNull { it.kind == m.kind && it.id == m.id }?.version ?: 0L) != m.baseVersion) return false
            }
            for (m in batch.changes) {
                log += CloudChange(log.size + 1L, m.kind, m.id, m.baseVersion + 1, m.body, m.conflict)
            }
            receipts += batch.id
            return true
        }
    }

    @Test
    fun syncProtocolConcurrentEditBeforeApplyConvergesAndApplyFailureClearsPending() = runBlocking {
        val ledger = MemoryLedger()
        MemorySyncDevice().use { a ->
            MemorySyncDevice().use { b ->
                a.exec(
                    "INSERT INTO todo_items(id,title,notes,creationDateTime,isCompleted,isPinned,flag,location,reminderPersistent,reminderStrong) " +
                        "VALUES (1,'Initial','note-a','2026-01-01T00:00:00',0,0,0,'',0,0)"
                )
                a.sync(ledger)
                b.sync(ledger)

                // A updates notes remotely; B updates title right before apply runs.
                a.exec("UPDATE todo_items SET notes='remote-note' WHERE id=1")
                a.sync(ledger)
                b.beforeApply = {
                    b.exec("UPDATE todo_items SET title='local-concurrent-title' WHERE id=1")
                }
                b.sync(ledger)

                // Next sync should preserve remote-note and propagate local-concurrent-title to A.
                b.sync(ledger)
                a.sync(ledger)
                val finalA = a.snapshot().values.single()
                val finalB = b.snapshot().values.single()
                assertEquals("local-concurrent-title", finalB["title"]?.jsonPrimitive?.content)
                assertEquals("remote-note", finalB["notes"]?.jsonPrimitive?.content)
                assertEquals(finalB, finalA)

                // Simulate apply failure and confirm pending is cleared so subsequent sync succeeds.
                a.exec("UPDATE todo_items SET notes='after-failure' WHERE id=1")
                a.sync(ledger)
                b.failApplyOnce = true
                assertFailsWith<IllegalStateException> { b.sync(ledger) }
                assertNull(b.read().pending)
                b.sync(ledger)
                assertEquals("after-failure", b.snapshot().values.single()["notes"]?.jsonPrimitive?.content)
            }
        }
    }

    @Test
    fun agendaRecurrenceWeeklyIntervalMonthlyEmptyAndYearlyLeapDay() {
        val weekly = AgendaRecurrence(
            frequency = AgendaFrequency.Weekly,
            anchor = LocalDate(2026, 1, 7), // Wednesday
            interval = 2,
            weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)
        )
        assertEquals(
            listOf(
                LocalDate(2026, 1, 7),
                LocalDate(2026, 1, 19),
                LocalDate(2026, 1, 21),
                LocalDate(2026, 2, 2),
                LocalDate(2026, 2, 4)
            ),
            weekly.startsBetween(LocalDate(2026, 1, 7), LocalDate(2026, 2, 6)).toList()
        )

        val weeklyUnmatchedAnchor = AgendaRecurrence(
            frequency = AgendaFrequency.Weekly,
            anchor = LocalDate(2026, 1, 7), // Wednesday
            interval = 2,
            weekdays = setOf(DayOfWeek.MONDAY)
        )
        assertEquals(
            listOf(
                LocalDate(2026, 1, 19),
                LocalDate(2026, 2, 2)
            ),
            weeklyUnmatchedAnchor.startsBetween(LocalDate(2026, 1, 7), LocalDate(2026, 2, 6)).toList()
        )

        val monthly = AgendaRecurrence(
            frequency = AgendaFrequency.Monthly,
            anchor = LocalDate(2026, 1, 31)
        )
        assertEquals(
            listOf(
                LocalDate(2026, 1, 31),
                LocalDate(2026, 2, 28),
                LocalDate(2026, 3, 31),
                LocalDate(2026, 4, 30),
                LocalDate(2026, 5, 31)
            ),
            monthly.startsBetween(LocalDate(2026, 1, 31), LocalDate(2026, 5, 31)).toList()
        )

        val yearly = AgendaRecurrence(
            frequency = AgendaFrequency.Yearly,
            anchor = LocalDate(2024, 2, 29)
        )
        assertEquals(
            listOf(
                LocalDate(2024, 2, 29),
                LocalDate(2025, 2, 28),
                LocalDate(2026, 2, 28),
                LocalDate(2027, 2, 28),
                LocalDate(2028, 2, 29)
            ),
            yearly.startsBetween(LocalDate(2024, 2, 29), LocalDate(2028, 3, 1)).toList()
        )
    }

    @Test
    fun skippedDateSourcesFreshInstallManualDateIsNotMisclassifiedAsOfficial() {
        val sources = resolveSkippedDateSources(
            legacyDates = setOf("2026-05-02"),
            storedOfficialDates = null,
            storedManualDates = setOf("2026-05-02"),
            storedExcludedOfficialDates = emptySet()
        )
        assertEquals(emptySet(), sources.officialDates)
        assertEquals(setOf("2026-05-02"), sources.manualDates)
        assertEquals(setOf("2026-05-02"), sources.effectiveDates)
    }

    @Test
    fun tweakCoursesOnDateSameWeekdayMergeAndExchangeKeepCourseIdentityAndNoZombies() = runBlocking {
        val file = File.createTempFile("tweak-regression", ".sqlite")
        val db = Room.databaseBuilder<MainAppDatabase>(file.absolutePath) { MainAppDatabaseConstructor.initialize() }
            .setDriver(BundledSQLiteDriver()).build()
        try {
            val settings = AppSettingsRepository(MemoryDataStore(emptyPreferences()), db.courseTableDao(), db.courseTableConfigDao())
            val times = TimeScheduleRepository(db, db.timeTableDao(), db.timeSlotDao(), db.courseTimeBindingDao(), db.timeTableComboDao())
            val repo = CourseTableRepository(db, db.courseTableDao(), db.courseDao(), db.courseWeekDao(), times, settings)
            db.courseTableDao().insert(CourseTable("t1", "Main", 0))
            repo.upsertCourse(Course("c1", "t1", "Physics", "", "", 1, 1, 2, false, null, null, 0), listOf(2, 5))

            // MERGE same weekday week 2 -> week 5: no duplicate on week 5, week 2 removed.
            repo.tweakCoursesOnDate(CourseTableRepository.TweakMode.MERGE, "t1", 2, 1, 5, 1)
            val afterMerge = db.courseDao().getCoursesWithWeeksByTableId("t1").first()
            assertEquals(1, afterMerge.size)
            assertEquals("c1", afterMerge.single().course.id)
            assertEquals(listOf(5), afterMerge.single().weeks.map { it.weekNumber })

            // Reset to {2, 5} and test EXCHANGE same weekday week 2 <-> week 5.
            db.courseWeekDao().insertAll(listOf(CourseWeek("c1", 2)))
            repo.tweakCoursesOnDate(CourseTableRepository.TweakMode.EXCHANGE, "t1", 2, 1, 5, 1)
            val afterExchange = db.courseDao().getCoursesWithWeeksByTableId("t1").first()
            assertEquals(1, afterExchange.size)
            assertEquals("c1", afterExchange.single().course.id)
            assertEquals(setOf(2, 5), afterExchange.single().weeks.map { it.weekNumber }.toSet())
            assertTrue(afterExchange.all { it.weeks.isNotEmpty() })
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test
    fun icsExportEscapesCrLfAndSkipsTimeSlotLookupForCustomTimeCourses() = runBlocking {
        var timeSlotCalls = 0
        val customCourse = CourseWithWeeks(
            course = Course(
                id = "custom-1",
                courseTableId = "t1",
                name = "Line1\r\nLine2",
                teacher = "",
                position = "Room A\rB",
                day = 1,
                startSection = 1,
                endSection = 2,
                isCustomTime = true,
                customStartTime = "09:00",
                customEndTime = "10:30",
                colorInt = 0
            ),
            weeks = listOf(CourseWeek("custom-1", 1), CourseWeek("custom-1", 2))
        )
        val ics = IcsExportTool.generateIcsFileContent(
            courses = listOf(customCourse),
            getTimeSlotsForDate = {
                timeSlotCalls++
                listOf(TimeSlot("t1", 1, "08:00", "08:45"))
            },
            semesterStartDate = LocalDate(2026, 9, 7),
            semesterTotalWeeks = 4,
            firstDayOfWeekInt = 1,
            timeZone = TimeZone.UTC
        )
        assertEquals(0, timeSlotCalls)
        assertTrue(ics.contains("SUMMARY:Line1\\nLine2\r\n"))
        assertTrue(ics.contains("LOCATION:Room A\\nB\r\n"))
        assertFalse(ics.replace("\r\n", "").contains('\r'))
    }

    @Test
    fun webDavClientPercentEncodesSpecialCharactersAndChineseRootPath() = runBlocking {
        val received = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            received += "${exchange.requestMethod} ${exchange.requestURI.rawPath}"
            val status = when (exchange.requestMethod) {
                "MKCOL" -> 201
                "PUT" -> 201
                else -> 200
            }
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
        server.start()
        val tempFile = File.createTempFile("webdav-test", ".zip").apply { writeText("hello") }
        try {
            val client = WebDavClient(
                WebDavConfig(
                    baseUrl = "http://127.0.0.1:${server.address.port}",
                    username = "u",
                    password = "p",
                    rootPath = "备份目录/子 目录"
                )
            )
            assertTrue(client.ensureRootDirectoryExists())
            assertTrue(client.uploadFile(tempFile.toOkioPath(), "a#b?c d.zip"))
            assertTrue(received.any { it.startsWith("MKCOL ") && it.contains("%E5%A4%87%E4%BB%BD%E7%9B%AE%E5%BD%95") })
            assertTrue(received.any { it.startsWith("PUT ") && it.contains("a%23b%3Fc%20d.zip") })
        } finally {
            server.stop(0)
            tempFile.delete()
        }
    }

    @Test
    fun migration1To2SkipsOrphanCurrentCourseTableIdWithForeignKeysEnabled() = runBlocking {
        BundledSQLiteDriver().open(":memory:").use { conn ->
            conn.execSQL("PRAGMA foreign_keys=ON")
            conn.execSQL("CREATE TABLE course_tables (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            conn.execSQL(
                "CREATE TABLE app_settings (id INTEGER NOT NULL PRIMARY KEY, currentCourseTableId TEXT, " +
                    "showWeekends INTEGER NOT NULL, semesterStartDate TEXT, semesterTotalWeeks INTEGER NOT NULL, " +
                    "defaultClassDuration INTEGER NOT NULL, defaultBreakDuration INTEGER NOT NULL, " +
                    "reminderEnabled INTEGER NOT NULL, remindBeforeMinutes INTEGER NOT NULL, skippedDates TEXT)"
            )
            conn.execSQL("INSERT INTO app_settings VALUES (1, 'missing-table', 0, NULL, 20, 45, 10, 0, 15, NULL)")

            MIGRATION_1_2.migrate(conn)

            val configCount = conn.prepare("SELECT count(*) FROM course_table_config").use { stmt ->
                assertTrue(stmt.step())
                stmt.getLong(0)
            }
            assertEquals(0L, configCount)
        }
    }

    @Test
    fun migration2To3PreservesCourseWeeksWithForeignKeysEnabled() = runBlocking {
        BundledSQLiteDriver().open(":memory:").use { conn ->
            conn.execSQL("PRAGMA foreign_keys=ON")
            conn.execSQL("CREATE TABLE course_tables (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            conn.execSQL(
                "CREATE TABLE courses (id TEXT NOT NULL PRIMARY KEY, courseTableId TEXT NOT NULL, name TEXT NOT NULL, " +
                    "teacher TEXT NOT NULL, position TEXT NOT NULL, day INTEGER NOT NULL, startSection INTEGER NOT NULL, " +
                    "endSection INTEGER NOT NULL, colorInt INTEGER NOT NULL, " +
                    "FOREIGN KEY(courseTableId) REFERENCES course_tables(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            conn.execSQL(
                "CREATE TABLE course_weeks (courseId TEXT NOT NULL, weekNumber INTEGER NOT NULL, PRIMARY KEY(courseId, weekNumber), " +
                    "FOREIGN KEY(courseId) REFERENCES courses(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            conn.execSQL("INSERT INTO course_tables VALUES ('t1', 'Main', 1)")
            conn.execSQL("INSERT INTO courses VALUES ('c1', 't1', 'Math', '', '', 1, 1, 2, 0)")
            conn.execSQL("INSERT INTO course_weeks VALUES ('c1', 1), ('c1', 3), ('c1', 5)")

            MIGRATION_2_3.migrate(conn)

            val weeks = conn.prepare("SELECT weekNumber FROM course_weeks WHERE courseId='c1' ORDER BY weekNumber").use { stmt ->
                buildList { while (stmt.step()) add(stmt.getLong(0).toInt()) }
            }
            assertEquals(listOf(1, 3, 5), weeks)
        }
    }
}

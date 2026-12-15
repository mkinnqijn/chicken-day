package com.xingheyuzhuan.shiguangschedule.windows

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaAutoCalendar
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaCalendarExporter
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaBackup
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopBackupDateException
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoStore
import com.xingheyuzhuan.shiguangschedule.cloud.CloudBatch
import com.xingheyuzhuan.shiguangschedule.cloud.CloudChange
import com.xingheyuzhuan.shiguangschedule.cloud.CloudTransport
import com.xingheyuzhuan.shiguangschedule.cloud.LocalSyncStore
import com.xingheyuzhuan.shiguangschedule.cloud.SyncCheckpoint
import com.xingheyuzhuan.shiguangschedule.cloud.SyncEngine
import com.xingheyuzhuan.shiguangschedule.cloud.SyncState
import kotlinx.serialization.json.JsonObject
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.toKotlinLocalDate
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.*

class DesktopDataRecoveryRegressionTest {
    private fun fixture(test: suspend (Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("chickenday-recovery-regression")
        try {
            test(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test fun blockedAutomaticCalendarDoesNotUndoCommittedEditOrHoldRecoveryJournal() = fixture { root ->
        val ics = Files.createDirectory(root.resolve("日程.ics"))
        val occupied = Files.writeString(ics.resolve("occupied"), "original")
        val exporter = DesktopAgendaCalendarExporter(root, automaticEnabled = { true })
        val calendar = DesktopAgendaAutoCalendar(exporter::refresh)
        val recovery = DesktopImportRecovery(root)
        val archive = Files.createDirectories(root.resolve("backups")).resolve("before-import-123.chickenday")
        Files.write(archive, ZipUtils.createZip(mapOf("chickenday.json" to "{}".encodeToByteArray())))
        DesktopTodoStore(root.resolve("todo.sqlite").toString()).use { store ->
            val id = store.save(null, DesktopTodoDraft("Local task", "2026-12-15"))
            val visible = { store.snapshot.value.visibleTodos() }
            store.duplicate(listOf(id))
            assertFalse(calendar.refresh(visible))
            assertNotNull(calendar.warning.value)
            assertEquals(2, visible().size)

            recovery.begin(archive)
            assertTrue(recovery.recover(required = true) {
                store.delete(id, hard = false)
                assertFalse(calendar.refresh(visible))
            })
            assertFalse(Files.exists(root.resolve("import-pending")))
            recovery.checkWritable()
            assertEquals(1, visible().size)

            Files.delete(occupied)
            Files.delete(ics)
            assertTrue(calendar.refresh(visible))
            assertNull(calendar.warning.value)
            assertContains(Files.readString(ics), "SUMMARY:Local task")
        }
    }

    @Test fun blockedCalendarDoesNotLeaveACompletedSyncPending() = fixture { root ->
        val exporter = DesktopAgendaCalendarExporter(root, automaticEnabled = { true })
        val calendar = DesktopAgendaAutoCalendar(exporter::refresh)
        val ics = Files.createDirectory(root.resolve("日程.ics"))
        Files.writeString(ics.resolve("occupied"), "original")
        var state = SyncState(backupComplete = true, refreshPending = true)
        val checkpoint = object : SyncCheckpoint {
            override suspend fun read() = state
            override suspend fun write(value: SyncState) { state = value }
        }
        val store = object : LocalSyncStore {
            override suspend fun backupBeforeFirstMerge() = fail("backup already complete")
            override suspend fun snapshot() = emptyMap<String, JsonObject>()
            override suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>) =
                fail("no unapplied data")
            override suspend fun refreshAfterMerge() {
                calendar.refresh { emptyList() }
            }
        }
        val server = object : CloudTransport {
            override suspend fun pull(after: Long, limit: Int) = emptyList<CloudChange>()
            override suspend fun push(deviceId: String, batch: CloudBatch): Boolean = fail("nothing to upload")
        }
        assertEquals(0, SyncEngine(checkpoint, store).sync(server))
        assertFalse(state.refreshPending)
        assertNotNull(calendar.warning.value)
    }

    @Test fun cancellationAndErrorsReadingTheDatabaseAreNotAnIcsWarning() = fixture { root ->
        val cancelled = DesktopAgendaAutoCalendar { throw CancellationException("cancelled") }
        assertFailsWith<CancellationException> { cancelled.refresh { emptyList() } }
        assertNull(cancelled.warning.value)
        val calendar = DesktopAgendaAutoCalendar { fail("Must not write ICS if reading data failed") }
        assertFailsWith<IllegalStateException> { calendar.refresh { error("database read failed") } }
        assertNull(calendar.warning.value)

        val recovery = DesktopImportRecovery(root)
        val archive = Files.createDirectories(root.resolve("backups")).resolve("before-import-123.chickenday")
        Files.write(archive, ZipUtils.createZip(mapOf("chickenday.json" to "{}".encodeToByteArray())))
        recovery.begin(archive)
        assertFailsWith<CancellationException> {
            recovery.recover(required = true) { throw CancellationException("cancelled") }
        }
        assertTrue(Files.exists(root.resolve("import-pending")))
    }

    @Test fun unsupportedOldDatabaseStaysIntactAndNeverCopiesOnRetry() = fixture { root ->
        val path = root.resolve("unsupported.sqlite")
        createOldDatabase(path, 24)
        DesktopTodoStore(path.toString()).use { store ->
            val recovery = DesktopImportRecovery(root)
            assertFalse(recovery.checkTodoDatabase { store.refresh() })
            assertContains(assertNotNull(recovery.warning.value), "24")
            repeat(3) {
                assertFailsWith<IllegalArgumentException> { store.prepareCalendar(LocalDate.now().toKotlinLocalDate()) }
            }
            assertFailsWith<IllegalStateException> { recovery.checkWritable() }
        }
        assertOldData(path, 24)
        assertEquals(0, migrationBackups(root).size)
    }

    @Test fun failedSupportedMigrationRetainsOriginalAndAtMostOneCheckedBackupPerLaunch() = fixture { root ->
        val path = root.resolve("migration.sqlite")
        createOldDatabase(path, 31) // Simulate a legacy shape which already contains the v32 column.
        DesktopTodoStore(path.toString()).use { store ->
            val recovery = DesktopImportRecovery(root)
            assertFalse(recovery.checkTodoDatabase { store.refresh() })
            assertContains(assertNotNull(recovery.warning.value), "endDate")
            repeat(3) {
                assertFails { store.prepareCalendar(LocalDate.now().toKotlinLocalDate()) }
            }
        }
        val backup = migrationBackups(root).single()
        assertOldData(path, 31)
        assertOldData(backup, 31)
    }

    @Test fun malformedDatesAreRejectedBeforePreviewOrImportWritesAnyRows() = fixture { root ->
        DesktopTodoStore(root.resolve("todo.sqlite").toString()).use { store ->
            store.save(null, DesktopTodoDraft("Existing"))
            val backup = DesktopAgendaBackup(store)
            val cases = listOf("dueDate" to "2026-02-30", "endDate" to "2026-13-01",
                "startTime" to "25:00", "endTime" to "08:60", "reminderTime" to "08:XX",
                "occurrenceDate" to "tomorrow", "completedDateTime" to "2026-02-30T00:00")
            for ((field, bad) in cases) {
                val bytes = """{"schemaVersion":8,"groups":[{"id":1,"name":"New group"}],"todos":[
                    {"id":9,"title":"Valid","creationDateTime":"2026-02-01T08:30:00"},
                    {"id":10,"title":"Broken","creationDateTime":"2026-02-01T08:30","$field":"$bad"}
                ]}""".encodeToByteArray()
                assertContains(assertFailsWith<DesktopBackupDateException> { backup.preview(bytes) }.message.orEmpty(), field)
                assertContains(assertFailsWith<DesktopBackupDateException> { backup.restore(bytes) }.message.orEmpty(), field)
            }
            store.refresh()
            assertEquals(listOf("Existing"), store.snapshot.value.todos.map { it.title })
            assertTrue(store.snapshot.value.groups.isEmpty())
        }
    }

    @Test fun overviewStillPlotsValidRecurringDatesWhenAnOldBadRowIsPresent() = fixture { root ->
        DesktopTodoStore(root.resolve("todo.sqlite").toString()).use { store ->
            val first = LocalDate.of(2026, 2, 1)
            val rule = AgendaRecurrence(AgendaFrequency.Weekly, first.toKotlinLocalDate())
            val broken = store.save(null, DesktopTodoDraft("Bad date", first.toString(), rule = rule))
            store.save(null, DesktopTodoDraft("Good weekly", first.plusDays(1).toString(),
                rule = rule.copy(anchor = first.plusDays(1).toKotlinLocalDate())))
            store.transaction { it.execute("UPDATE todo_items SET dueDate=? WHERE id=?", listOf("2026-02-30", broken)) }
            store.refresh()
            assertEquals(
                setOf(first.plusDays(1), first.plusDays(8), first.plusDays(15), first.plusDays(22)),
                overviewMarkedDates(store.snapshot.value, first, first.plusDays(27))
            )
            assertEquals("2026-02-30", store.snapshot.value.todos.single { it.id == broken }.dueDate)
        }
    }

    private fun migrationBackups(root: Path) = Files.list(root).use { paths ->
        paths.filter { ".before-v32-" in it.fileName.toString() }.toList()
    }

    private fun createOldDatabase(path: Path, version: Int) {
        BundledSQLiteDriver().open(path.toString()).use { db ->
            db.execSQL("CREATE TABLE todo_items (id INTEGER PRIMARY KEY, title TEXT, endDate TEXT)")
            db.execSQL("INSERT INTO todo_items VALUES (1, 'Keep me', NULL)")
            db.execSQL("PRAGMA user_version=$version")
        }
    }

    private fun assertOldData(path: Path, version: Int) {
        BundledSQLiteDriver().open(path.toString()).use { db ->
            db.prepare("PRAGMA user_version").use {
                assertTrue(it.step())
                assertEquals(version, it.getInt(0))
            }
            db.prepare("SELECT title FROM todo_items").use {
                assertTrue(it.step())
                assertEquals("Keep me", it.getText(0))
            }
        }
    }
}

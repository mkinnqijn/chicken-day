package com.xingheyuzhuan.shiguangschedule.cloud

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.nevoit.cresto.data.todo.RepeatFrequency
import com.nevoit.cresto.data.todo.DuplicatePolicy
import com.nevoit.cresto.data.todo.RepeatRule
import com.nevoit.cresto.data.todo.SubTodoItem
import com.nevoit.cresto.data.todo.TodoDatabase
import com.nevoit.cresto.data.todo.TodoGroup
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.todo.TodoReminderMode
import com.nevoit.cresto.data.todo.calendar.TodoCalendarSyncManager
import com.nevoit.cresto.data.todo.reminder.TodoReminderChange
import com.nevoit.cresto.data.todo.reminder.activeReminderTime
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWeek
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabaseConstructor
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeScheduleRepository
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeParseException
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CloudSyncIntegrationTest {
    @Test
    fun freshInstallsAdoptTheCloudTableWithoutUploadingEmptyCopies() = runBlocking {
        val cloud = TestLedger()
        Device().use { source ->
            source.seed("迁入", "original")
            source.engine.sync(cloud)
            val count = cloud.changes.size
            repeat(3) {
                Device().use { fresh ->
                    val (library, settings) = fresh.newInstallation()
                    val seed = settings.getAppSettingsOnce().currentCourseTableId
                    settings.insertOrUpdateAppSettings(settings.getAppSettingsOnce())
                    val engine = SyncEngine(fresh.checkpoint, library)
                    repeat(2) { engine.sync(cloud) }
                    assertEquals(count, cloud.changes.size)
                    assertEquals(source.snapshot(), fresh.snapshot())
                    assertEquals(syncUuid("course_tables", "original"), settings.getAppSettingsOnce().currentCourseTableId)
                    assertEquals(null, fresh.courseDb.timeTableDao().getTimeTableById(seed))
                    assertTrue(fresh.courseDb.timeSlotDao().getTimeSlotsOnceByTimeTableId(seed).isEmpty())
                    assertEquals(setOf("迁入任务"), fresh.todoNames())
                }
            }
        }
    }

    @Test
    fun unusedSeedStaysOfflineUntilCustomizedAndIsNeverHiddenAfterPublication() = runBlocking {
        val cloud = TestLedger()
        Device().use { fresh ->
            val (library, settings) = fresh.newInstallation()
            val engine = SyncEngine(fresh.checkpoint, library)
            engine.sync(cloud)
            assertTrue(cloud.changes.isEmpty())
            val table = fresh.courseDb.courseTableDao().getAllCourseTables().first().single()
            val config = requireNotNull(settings.getCourseConfigOnce(table.id))
            settings.insertOrUpdateCourseConfig(config.copy(semesterTotalWeeks = 18))
            engine.sync(cloud)
            assertEquals(1, cloud.changes.count { it.kind == "course_tables" })
            assertEquals(13, cloud.changes.count { it.kind == "time_slots" })
            settings.insertOrUpdateCourseConfig(config)
            engine.sync(cloud)
            assertTrue(cloud.changes.none { it.body == null })
        }
    }

    @Test
    fun localCourseEnteredDuringDownloadSurvivesTheMerge() = runBlocking {
        Device().use { fresh -> Device().use { source ->
            val (library, settings) = fresh.newInstallation()
            val id = settings.getAppSettingsOnce().currentCourseTableId
            val before = library.snapshot()
            assertTrue(before.isEmpty())
            source.seed("云端", "other")
            fresh.courseDb.courseDao().insertAll(listOf(Course("new", id, "本地课", "教师", "教室",
                1, 1, 2, false, null, null, 4)))
            library.apply(before, source.snapshot())
            assertEquals(setOf("本地课", "云端课程"), fresh.courseNames())
            assertTrue("course_tables/$id" in library.snapshot())
        } }
    }

    @Test
    @Config(shadows = [BackupPreferences::class], instrumentedPackages = ["com.tencent.mmkv"])
    fun seriesStaysDormantInTrashAndRestoredPinSurvivesUndo() = runBlocking {
        Device().use { device ->
            val dao = device.todoDb.todoDao()
            val repository = device.todoRepository
            val date = LocalDate.parse("2026-12-15")
            val rule = RepeatRule("rule", "series", RepeatFrequency.Weekly, anchorDate = date)
            dao.insertRepeatRule(rule)
            val id = dao.insertTodo(TodoItem(title = "练习", dueDate = date, repeatRuleId = rule.id,
                seriesId = rule.seriesId, occurrenceDate = date)).toInt()
            repository.deleteSeries(dao.getAllTodosSnapshot().single())
            assertTrue(repository.getTodosByDate(date.plusWeeks(1)).first().isEmpty())
            assertEquals(1, dao.getAllTodosSnapshot().size)
            repository.restoreById(id)
            assertEquals(rule, dao.getRepeatRuleByIdSnapshot(rule.id))
            val next = repository.updateCompletedStatusByIds(listOf(id), true, date.atNoon()).insertedTodos.single()
            repository.updatePinned(next.id, true)
            repository.updateCompletedStatusByIds(listOf(id), false, null)
            assertTrue(dao.getAllTodosSnapshot().single { it.id == next.id }.isPinned)
            repository.deleteSeries(dao.getAllTodosSnapshot().single { it.id == id })
            repository.deletePermanentlyByIds(listOf(id, next.id))
            assertTrue(dao.getAllRepeatRulesSnapshot().isEmpty())
        }
    }

    @Test
    fun firstMergeRetainsBothLibrariesAndSyncsOfflineEditsAndTombstones() = runBlocking {
        Device().use { a -> Device().use { b ->
            val cloud = TestLedger()
            a.seed("甲", "legacy-a")
            b.seed("乙", "legacy-b")
            a.engine.sync(cloud)
            b.engine.sync(cloud)
            a.engine.sync(cloud)

            assertEquals(a.snapshot(), b.snapshot())
            assertEquals(setOf("甲课程", "乙课程"), a.courseNames())
            assertEquals(setOf("甲任务", "乙任务"), b.todoNames())
            assertEquals(1, a.backups)
            assertEquals(1, b.backups)
            assertTrue(a.refreshes > 0 && b.refreshes > 0)
            val aTodo = a.todoDb.todoDao().getAllTodosSnapshot().first { it.title == "甲任务" }
            val bTodo = b.todoDb.todoDao().getAllTodosSnapshot().first { it.title == "甲任务" }
            assertNotEquals(aTodo.id, bTodo.id)
            assertEquals("甲子任务", b.todoDb.todoDao().getAllSubTodosSnapshot().first { it.parentId == bTodo.id }.description)

            // The two devices make different edits without seeing the other's latest version.
            a.todoDb.todoDao().markCompletedById(aTodo.id, LocalDateTime.parse("2026-11-30T12:00:00"))
            b.todoDb.todoDao().updateTodo(bTodo.copy(notes = "乙设备离线编辑"))
            a.engine.sync(cloud)
            b.engine.sync(cloud)
            a.engine.sync(cloud)
            val merged = a.todoDb.todoDao().getAllTodosSnapshot().first { it.title == "甲任务" }
            assertTrue(merged.isCompleted)
            assertEquals("乙设备离线编辑", merged.notes)
            assertEquals(a.snapshot(), b.snapshot())

            a.courseDb.courseTableDao().deleteById("legacy-a")
            b.todoDb.todoDao().hardDeleteById(bTodo.id)
            a.engine.sync(cloud)
            b.engine.sync(cloud)
            a.engine.sync(cloud)
            assertEquals(setOf("乙课程"), b.courseNames())
            assertEquals(setOf("乙任务"), a.todoNames())
            assertEquals(a.snapshot(), b.snapshot())
            assertTrue(cloud.changes.any { it.kind == "courses" && it.body == null })
            assertTrue(cloud.changes.any { it.kind == "sub_todo_items" && it.body == null })
        } }
    }

    @Test
    fun retryAfterLostAcknowledgementUsesSameBatchAndArchivesSameFieldConflicts() = runBlocking {
        Device().use { a -> Device().use { b ->
            a.seed("甲", "legacy-a")
            val cloud = TestLedger().apply { loseNextAck = true }
            val failed = runCatching { a.engine.sync(cloud) }.exceptionOrNull()
            assertTrue(failed is IOException)
            val changesAfterCommit = cloud.changes.size
            a.engine.sync(cloud)
            assertEquals(changesAfterCommit, cloud.changes.size)
            assertEquals(1, a.backups)
            b.engine.sync(cloud)

            val aItem = a.todoDb.todoDao().getAllTodosSnapshot().single()
            val bItem = b.todoDb.todoDao().getAllTodosSnapshot().single()
            a.todoDb.todoDao().updateTodo(aItem.copy(notes = "一个版本"))
            b.todoDb.todoDao().updateTodo(bItem.copy(notes = "另一个版本"))
            a.engine.sync(cloud)
            b.engine.sync(cloud)
            a.engine.sync(cloud)
            assertEquals(a.snapshot(), b.snapshot())
            val history = cloud.changes.single { it.conflict != null }.conflict.toString()
            assertTrue(history.contains("一个版本") && history.contains("另一个版本"))
        } }
    }

    @Test
    fun partialUploadNeverTurnsAnUnseenParentIntoADeletion() = runBlocking {
        Device().use { a -> Device().use { b ->
            a.seed("甲", "legacy-a")
            val cloud = TestLedger()
            val snapshot = a.snapshot()
            val children = snapshot.filterKeys { it.startsWith("course_weeks/") || it.startsWith("todo_items/") }
            val parents = snapshot - children.keys
            val writer = "writer"

            // A legacy client can publish a batch of children before the parents commit.
            assertTrue(cloud.push(writer, children.asFirstBatch("children")))
            b.engine.sync(cloud)
            b.engine.sync(cloud)
            assertEquals(children.size, cloud.changes.size)
            assertTrue(b.snapshot().isEmpty())

            assertTrue(cloud.push(writer, parents.asFirstBatch("parents")))
            b.engine.sync(cloud)
            assertEquals(snapshot, b.snapshot())
            assertEquals(snapshot.size, cloud.changes.size)

            val normal = TestLedger()
            a.engine.sync(normal)
            val sequence = normal.changes.map(CloudChange::kind)
            assertTrue(sequence.indexOf("courses") < sequence.indexOf("course_weeks"))
            assertTrue(sequence.indexOf("todo_groups") < sequence.indexOf("todo_items"))
        } }
    }

    @Test
    fun oneSyncCarriesDailySeriesAndCompletionWhileDisplayShowsOnlyTheNextPendingDate() = runBlocking {
        Device().use { a -> Device().use { b ->
            val cloud = TestLedger()
            val today = LocalDate.parse("2026-11-30")
            val yesterday = today.minusDays(1)
            val tomorrow = today.plusDays(1)
            val series = "legacy-daily-series"
            val rule = RepeatRule("legacy-daily-rule", series, RepeatFrequency.Daily, anchorDate = yesterday)
            val source = a.todoDb.todoDao()
            source.insertRepeatRule(rule)
            for (date in listOf(yesterday, today, tomorrow)) {
                source.insertTodo(TodoItem(title = "每日事项", dueDate = date,
                    repeatRuleId = rule.id, seriesId = series, occurrenceDate = date,
                    isCompleted = date == yesterday, completedDateTime = yesterday.atNoon().takeIf { date == yesterday }))
            }
            source.insertTodo(TodoItem(title = "单次事项", dueDate = tomorrow))

            a.engine.sync(cloud)
            b.engine.sync(cloud)
            val target = b.todoDb.todoDao()
            assertEquals(1, target.getAllRepeatRulesSnapshot().size)
            assertEquals(4, target.getAllTodosSnapshot().size)
            assertEquals(setOf(today), b.pendingDailyDates())
            assertEquals(listOf("单次事项"), b.todoRepository.getTodosByDate(tomorrow).first().map { it.todoItem.title })
            assertTrue(b.todoRepository.getTodosByDate(today.plusDays(2)).first().isEmpty())
            assertEquals(4, target.getAllTodosSnapshot().size)

            val selected = target.getTodosForDisplay().first().single { it.todoItem.occurrenceDate == today }.todoItem
            target.markCompletedById(selected.id, today.atNoon())
            b.engine.sync(cloud)
            a.engine.sync(cloud)
            assertEquals(a.snapshot(), b.snapshot())
            assertEquals(setOf(tomorrow), a.pendingDailyDates())
            assertTrue(source.getTodosForDisplay().first().single { it.todoItem.occurrenceDate == today }.todoItem.isCompleted)

            val next = source.getTodosForDisplay().first().single { it.todoItem.occurrenceDate == tomorrow }.todoItem
            source.softDeleteByIds(listOf(next.id), today.atNoon())
            a.engine.sync(cloud)
            b.engine.sync(cloud)
            assertEquals(a.snapshot(), b.snapshot())
            assertTrue(b.pendingDailyDates().isEmpty())
            assertEquals(tomorrow, target.getRecentlyDeletedTodosWithSubTodos().first().single().todoItem.occurrenceDate)
        } }
    }

    @Test
    @Config(shadows = [BackupPreferences::class], instrumentedPackages = ["com.tencent.mmkv"])
    fun duplicateSeriesBackupAddsOnlyMissingOccurrences() = runBlocking {
        Device().use { device ->
            val repo = device.todoRepository
            val common = """"title":"same","dueDate":null,"creationDateTime":"2026-12-01T12:00:00",
                "isCompleted":false,"flag":0,"completedDateTime":null,"startTime":null,"endTime":null"""
            fun row(id: Int, series: Int, day: Int, parent: Int? = null) =
                """{"id":$id,$common,"seriesId":"s$series","repeatRuleId":"r$series","occurrenceDate":"2026-12-0$day","generatedFromTodoId":$parent}"""
            fun backup(rows: List<String>, children: String) = """{"exportedAt":"now","repeatRules":[
                {"id":"r1","seriesId":"s1","frequency":"Daily","anchorDate":"2026-12-01"},
                {"id":"r2","seriesId":"s2","frequency":"Daily","anchorDate":"2026-12-01"},
                {"id":"r3","seriesId":"s3","frequency":"Weekly","anchorDate":"2026-12-01"}],
                "todos":[${rows.joinToString()}],"subTodos":[$children]}"""
            val partial = backup(listOf(row(20, 2, 1)),
                """{"id":2,"parentId":20,"description":"right","isCompleted":false}""")
            val full = backup(listOf(row(11, 1, 2, 10), row(21, 2, 2, 20), row(10, 1, 1),
                row(20, 2, 1), row(30, 3, 1), """{"id":90,$common}"""),
                """{"id":1,"parentId":10,"description":"left","isCompleted":false},
                   {"id":2,"parentId":20,"description":"right","isCompleted":false}""")
            val skip = DuplicatePolicy.SKIP_DUPLICATES
            assertEquals(1, repo.importFromJson(partial, skip).imported)
            val unchanged = device.snapshot()
            assertEquals(1, repo.previewImportDuplicates(full).duplicate)
            assertEquals(unchanged, device.snapshot())
            assertEquals(5, repo.importFromJson(full, skip).imported)
            assertEquals(6, repo.previewImportDuplicates(full).duplicate)
            assertEquals(0, repo.importFromJson(full, skip).imported)
            val rows = device.todoDb.todoDao().getAllTodosSnapshot()
            assertEquals(3, rows.mapNotNull { it.seriesId }.distinct().size)
            assertEquals(1, rows.count { it.seriesId == null })
            val children = device.todoDb.todoDao().getAllSubTodosSnapshot().associateBy { it.parentId }
            val next = rows.filter { it.generatedFromTodoId != null }
            assertEquals(setOf("left", "right"), next.map { children.getValue(it.generatedFromTodoId!!).description }.toSet())
            next.forEach { child -> assertEquals(child.seriesId, rows.single { it.id == child.generatedFromTodoId }.seriesId) }
            // Both rows in series 1 are now different from their exported content.
            val dao = device.todoDb.todoDao()
            for (item in rows.filter { it.seriesId == "s1" }) dao.updateTodo(item.copy(title = "local edit"))
            assertEquals(0, repo.importFromJson(full, skip).imported)
            val independent = partial.replace("s2", "independent-series").replace("r2", "independent-rule")
            assertEquals(0, repo.previewImportDuplicates(independent).duplicate)
            assertEquals(1, repo.importFromJson(independent, skip).imported)
            assertEquals(2, dao.getAllTodosSnapshot().count { it.title == "local edit" })

        }
    }

    @Test
    @Config(shadows = [BackupPreferences::class], instrumentedPackages = ["com.tencent.mmkv"])
    fun backupNotesRoundTripAndTrashDoesNotHideLiveTasks() = runBlocking {
        Device().use { source -> Device().use { target ->
            val policy = DuplicatePolicy.SKIP_DUPLICATES
            val item = TodoItem(title = "复习", notes = "第七章")
            source.todoDb.todoDao().insertTodo(item)
            val json = source.todoRepository.exportToJson()
            val repo = target.todoRepository
            val dao = target.todoDb.todoDao()
            assertEquals(1, repo.importFromJson(json, policy).imported)
            val original = dao.getAllTodosSnapshot().single()
            assertEquals("第七章", original.notes)
            assertEquals(1, repo.previewImportDuplicates(json).duplicate)
            val otherNote = json.replace("第七章", "第八章")
            assertEquals(0, repo.previewImportDuplicates(otherNote).duplicate)
            dao.softDeleteByIds(listOf(original.id), LocalDateTime.now())
            assertEquals(0, repo.previewImportDuplicates(json).duplicate)
            assertEquals(1, repo.importFromJson(json, policy).imported)
            assertEquals(0, repo.importFromJson(json, policy).imported)
            assertEquals("第七章", dao.getAllTodosSnapshot().single { it.deletedAt == null }.notes)
        } }
    }

    // Windows JVM tests have no Android MMKV native library. Keep calendar mirroring disabled.
    @org.robolectric.annotation.Implements(className = "com.tencent.mmkv.MMKV", isInAndroidSdk = false)
    class BackupPreferences {
        companion object {
            @JvmStatic @org.robolectric.annotation.Implementation
            fun defaultMMKV(): com.tencent.mmkv.MMKV = com.tencent.mmkv.MMKV::class.java
                .getDeclaredConstructor(Long::class.javaPrimitiveType).apply { isAccessible = true }.newInstance(0L)
        }
        @org.robolectric.annotation.Implementation fun decodeBool(key: String, fallback: Boolean) = fallback
        @org.robolectric.annotation.Implementation fun decodeInt(key: String, fallback: Int) = fallback
        @org.robolectric.annotation.Implementation fun decodeString(key: String, fallback: String?) = fallback
    }

    @Test
    @Config(shadows = [BackupPreferences::class], instrumentedPackages = ["com.tencent.mmkv"])
    fun unsupportedTodoBackupVersionsRejectPreviewAndBothImportPoliciesWithoutWrites() = runBlocking {
        Device().use { source -> Device().use { target ->
            source.seed("导入", "incoming")
            target.seed("原有", "existing")
            val original = target.snapshot()
            val repo = target.todoRepository
            val backup = Json.parseToJsonElement(source.todoRepository.exportToJson()).jsonObject
            for (version in listOf(-1, 0, 9, Int.MAX_VALUE)) {
                val json = JsonObject(backup + ("schemaVersion" to JsonPrimitive(version))).toString()
                val preview = runCatching { repo.previewImportDuplicates(json) }
                assertTrue("preview v$version", preview.exceptionOrNull() is IllegalArgumentException)
                for (policy in DuplicatePolicy.entries) {
                    val result = runCatching { repo.importFromJson(json, policy) }
                    assertTrue("$policy v$version", result.exceptionOrNull() is IllegalArgumentException)
                    assertEquals(original, target.snapshot())
                }
            }
        } }
    }

    @Test
    @Config(shadows = [BackupPreferences::class], instrumentedPackages = ["com.tencent.mmkv"])
    fun todoBackupExportsExplicitVersionAndStillReadsUnversionedAndSupportedFiles() = runBlocking {
        Device().use { source -> Device().use { target ->
            source.seed("兼容", "source")
            val backup = Json.parseToJsonElement(source.todoRepository.exportToJson()).jsonObject
            assertEquals(JsonPrimitive(8), backup["schemaVersion"])
            val repo = target.todoRepository
            val legacy = JsonObject(backup - "schemaVersion").toString()
            assertEquals(1, repo.previewImportDuplicates(legacy).unique)
            assertEquals(1, repo.importFromJson(legacy, DuplicatePolicy.SKIP_DUPLICATES).imported)
            for (version in 1..8) {
                val json = JsonObject(backup + ("schemaVersion" to JsonPrimitive(version))).toString()
                assertEquals(1, repo.previewImportDuplicates(json).duplicate)
                assertEquals(0, repo.importFromJson(json, DuplicatePolicy.SKIP_DUPLICATES).imported)
            }
            assertEquals(1, target.todoDb.todoDao().getAllTodosSnapshot().size)
            assertEquals(1, target.todoDb.todoDao().getAllSubTodosSnapshot().size)
        } }
    }

    @Test
    fun failedBackupImportRollsBackGroupsRulesTodosAndSubtasks() = runBlocking {
        Device().use { device ->
            device.seed("原有", "existing-table")
            val before = device.snapshot()
            val backup = """
                {
                  "exportedAt":"2026-12-01T12:00:00",
                  "groups":[{"id":100,"name":"新分组"}],
                  "repeatRules":[{"id":"rule","seriesId":"series","frequency":"Daily","anchorDate":"2026-12-01"}],
                  "todos":[
                    {"id":100,"title":"有效待办","dueDate":"2026-12-01","creationDateTime":"2026-12-01T12:00:00",
                     "isCompleted":false,"flag":0,"completedDateTime":null,"startTime":null,"endTime":null,
                     "groupId":100,"repeatRuleId":"rule","seriesId":"series","occurrenceDate":"2026-12-01"},
                    {"id":101,"title":"坏日期","dueDate":"2026-02-30","creationDateTime":"2026-12-01T12:00:00",
                     "isCompleted":false,"flag":0,"completedDateTime":null,"startTime":null,"endTime":null}
                  ],
                  "subTodos":[{"id":100,"parentId":100,"description":"新子任务","isCompleted":false}]
                }
            """.trimIndent()
            val failure = runCatching {
                device.todoRepository.importFromJson(backup, DuplicatePolicy.IMPORT_ALL)
            }.exceptionOrNull()
            assertTrue(failure is DateTimeParseException)
            assertEquals(before, device.snapshot())
            assertTrue(device.todoDb.todoDao().getAllRepeatRulesSnapshot().isEmpty())
        }
    }

    @Test
    fun conflictingTodoInsertKeepsExistingSubtasks() = runBlocking {
        Device().use { device ->
            device.seed("原有", "existing-table")
            val dao = device.todoDb.todoDao()
            val original = dao.getAllTodosSnapshot().single()
            val before = device.snapshot()
            val collision = runCatching { dao.insertTodo(original.copy(title = "冲突")) }
            assertTrue(collision.isFailure)
            assertEquals(before, device.snapshot())
            assertEquals("原有子任务", dao.getAllSubTodosSnapshot().single().description)
        }
    }

    @Test
    fun remoteTodoReminderChangesAreObservedAfterTheRoomCommit() = runBlocking {
        Device().use { a -> Device().use { b ->
            val cloud = TestLedger()
            val source = a.todoDb.todoDao()
            val day = LocalDate.of(2030, 1, 9)
            val at16 = day.atTime(16, 0)
            val at18 = day.atTime(18, 0)
            val id = source.insertTodo(TodoItem(
                title = "Synced reminder", dueDate = day, reminderMode = TodoReminderMode.BeforeDueDate,
                reminderTime = LocalTime.of(16, 0)
            )).toInt()

            suspend fun sync() {
                a.engine.sync(cloud)
                b.engine.sync(cloud)
            }

            sync()
            val receivedId = b.todoDb.todoDao().getAllTodosSnapshot().single().id
            assertEquals(listOf(TodoReminderChange(receivedId, null, at16)), b.reminderChanges)
            val original = source.getAllTodosSnapshot().single()
            source.updateTodo(original.copy(notes = "Metadata only"))
            sync()
            assertEquals(1, b.reminderChanges.size)
            source.updateTodo(original.copy(reminderTime = LocalTime.of(18, 0)))
            sync()
            assertEquals(TodoReminderChange(receivedId, at16, at18), b.reminderChanges.last())
            source.markCompletedById(id, at16)
            sync()
            assertEquals(TodoReminderChange(receivedId, at18, null), b.reminderChanges.last())
        } }
    }

    @Test
    fun aRolledBackRemoteWriteDoesNotTouchReminderScheduling() = runBlocking {
        Device().use { device ->
            val dao = device.todoDb.todoDao()
            val day = LocalDate.of(2030, 1, 9)
            val id = dao.insertTodo(TodoItem(
                title = "Existing reminder", dueDate = day, reminderMode = TodoReminderMode.BeforeDueDate
            )).toInt()
            val sql = TodoRoomSql(device.todoDb) { error("A rolled-back transaction must not affect alarms") }
            val result = runCatching {
                sql.writeTransaction { db ->
                    db.execute("UPDATE todo_items SET isCompleted = 1 WHERE id = ?", listOf(id))
                    throw IOException("Simulated failed merge")
                }
            }
            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals(day.atTime(8, 0), dao.getReminderTodosSnapshot().single().activeReminderTime())
        }
    }

    @Test
    @Config(shadows = [BackupPreferences::class], instrumentedPackages = ["com.tencent.mmkv"])
    fun editingAnEntireSeriesDescribesEachCommittedReminderChange() = runBlocking {
        Device().use { device ->
            val dao = device.todoDb.todoDao()
            val day = LocalDate.of(2030, 1, 9)
            val rule = RepeatRule("rule", "series", RepeatFrequency.Weekly, anchorDate = day)
            dao.insertRepeatRule(rule)
            val scheduled = listOf(day, day.plusWeeks(1)).map { occurrence ->
                val item = TodoItem(
                    title = "Weekly reminder", dueDate = occurrence, occurrenceDate = occurrence,
                    repeatRuleId = rule.id, seriesId = rule.seriesId,
                    reminderMode = TodoReminderMode.BeforeDueDate, reminderTime = LocalTime.of(16, 0)
                )
                item.copy(id = dao.insertTodo(item).toInt())
            }
            val changes = device.todoRepository.updateSeriesFromOccurrence(
                scheduled.first().copy(reminderTime = LocalTime.of(18, 0))
            )
            assertEquals(scheduled.map { todo ->
                TodoReminderChange(todo.id, todo.dueDate?.atTime(16, 0), todo.dueDate?.atTime(18, 0))
            }, changes)
            assertTrue(dao.getReminderTodosSnapshot().all { it.reminderTime == LocalTime.of(18, 0) })
        }
    }

    private fun LocalDate.atNoon() = atTime(12, 0)

    private fun Map<String, JsonObject>.asFirstBatch(id: String) = CloudBatch(id, map { (key, body) ->
        val record = RecordKey.decode(key)
        CloudMutation(record.kind, record.id, 0, body)
    })

    private class Device : LocalSyncStore, AutoCloseable {
        private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        private val context = RuntimeEnvironment.getApplication()
        val courseDb = androidx.room3.Room.inMemoryDatabaseBuilder<MainAppDatabase>(context) {
            MainAppDatabaseConstructor.initialize()
        }.setDriver(AndroidSQLiteDriver()).setQueryCoroutineContext(dispatcher).build()
        val todoDb = androidx.room.Room.inMemoryDatabaseBuilder(context, TodoDatabase::class.java).build()
        val todoRepository = TodoRepository(todoDb.todoDao(), todoDb, TodoCalendarSyncManager(context))
        private val courses = SqlSyncStore.courses(CourseRoomSql(courseDb))
        val reminderChanges = mutableListOf<TodoReminderChange>()
        private val todos = SqlSyncStore.todos(TodoRoomSql(todoDb) { changes ->
            val persisted = todoDb.todoDao().getReminderTodosSnapshot().associateBy(TodoItem::id)
            assertEquals(changes.map { it.current }, changes.map { persisted[it.id]?.activeReminderTime() })
            reminderChanges.addAll(changes)
        })
        val checkpoint: SyncCheckpoint = object : SyncCheckpoint {
            private var state = SyncState()
            override suspend fun read() = state
            override suspend fun write(state: SyncState) { this.state = state }
        }
        val engine = SyncEngine(checkpoint, this)
        var backups = 0
        var refreshes = 0

        suspend fun newInstallation(): Pair<LibrarySyncStore, AppSettingsRepository> {
            val db = courseDb
            val prefs = MemoryStore(emptyPreferences())
            val settings = AppSettingsRepository(prefs, db.courseTableDao(), db.courseTableConfigDao())
            val times = TimeScheduleRepository(db, db.timeTableDao(), db.timeSlotDao(),
                db.courseTimeBindingDao(), db.timeTableComboDao())
            val repo = CourseTableRepository(db, db.courseTableDao(), db.courseDao(), db.courseWeekDao(), times, settings)
            withTimeout(10_000) { repo.getAllCourseTables().first { it.isNotEmpty() } }
            val dir = context.cacheDir.toOkioPath()
            val preferences = CoursePreferencesSync(prefs, StyleSettingsRepository(MemoryStore(ScheduleGridStyleProto())),
                CloudWallpaperFiles(FileSystem.SYSTEM, dir / "media", dir))
            return LibrarySyncStore(courses, todos, preferences, backup = { backups++ },
                refresh = { settings.repairCourseSelectionAfterCloudMerge() },
                upload = { _, _ -> error("No wallpaper") }, download = { error("No wallpaper") }) to settings
        }

        suspend fun seed(label: String, oldTableId: String) {
            courseDb.courseTableDao().insert(CourseTable(oldTableId, "${label}课表", 5))
            val courseId = "$oldTableId-course"
            courseDb.courseDao().insertAll(listOf(Course(courseId, oldTableId, "${label}课程", "教师", "教室",
                1, 1, 2, false, null, null, 4, widgetShortName = "${label}短名")))
            courseDb.courseWeekDao().insertAll(listOf(CourseWeek(courseId, 1)))
            val dao = todoDb.todoDao()
            val group = dao.insertTodoGroup(TodoGroup(name = "${label}分组", color = 4, sortOrder = 0)).toInt()
            val item = dao.insertTodo(TodoItem(title = "${label}任务", groupId = group)).toInt()
            dao.insertSubTodo(SubTodoItem(parentId = item, description = "${label}子任务"))
        }

        suspend fun courseNames(): Set<String> = courseDb.courseTableDao().getAllCourseTables().first().flatMap {
            courseDb.courseDao().getCoursesWithWeeksByTableId(it.id).first().map { row -> row.course.name }
        }.toSet()

        suspend fun todoNames() = todoDb.todoDao().getAllTodosSnapshot().map(TodoItem::title).toSet()
        suspend fun pendingDailyDates() = todoDb.todoDao().getTodosForDisplay().first()
            .map { it.todoItem }.filterNot(TodoItem::isCompleted).mapNotNull(TodoItem::occurrenceDate).toSet()
        override suspend fun snapshot() = courses.snapshot() + todos.snapshot()
        override suspend fun backupBeforeFirstMerge() { backups++ }
        override suspend fun refreshAfterMerge() { refreshes++ }

        override suspend fun apply(expected: Map<String, JsonObject>, changes: Map<String, JsonObject?>) {
            courses.apply(expected, changes)
            todos.apply(expected, changes)
        }

        override fun close() {
            todoDb.close()
            courseDb.close()
            dispatcher.close()
        }
    }

    private class MemoryStore<T>(value: T) : DataStore<T> {
        override val data = MutableStateFlow(value)
        override suspend fun updateData(transform: suspend (t: T) -> T): T =
            transform(data.value).also { data.value = it }
    }

    private class TestLedger : CloudTransport {
        val changes = mutableListOf<CloudChange>()
        private val current = mutableMapOf<String, CloudChange>()
        private val receipts = mutableSetOf<Pair<String, String>>()
        var loseNextAck = false

        override suspend fun pull(after: Long, limit: Int) = changes.filter { it.cursor > after }.take(limit)

        override suspend fun push(deviceId: String, batch: CloudBatch): Boolean {
            if (deviceId to batch.id in receipts) return true
            if (batch.changes.any { (current[RecordKey(it.kind, it.id).encoded]?.version ?: 0) != it.baseVersion }) return false
            for (mutation in batch.changes) {
                val change = CloudChange(changes.size + 1L, mutation.kind, mutation.id, mutation.baseVersion + 1,
                    mutation.body, mutation.conflict)
                changes += change
                current[change.key] = change
            }
            receipts += deviceId to batch.id
            if (loseNextAck) {
                loseNextAck = false
                throw IOException("response lost after server commit")
            }
            return true
        }
    }
}

package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import androidx.sqlite.execSQL
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.db.main.*
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport as Wire
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import com.xingheyuzhuan.shiguangschedule.service.iosReminderSlots
import com.xingheyuzhuan.shiguangschedule.tool.IcsExportTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.ExperimentalSerializationApi
import com.xingheyuzhuan.shiguangschedule.ui.settings.backup.*
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import kotlinx.serialization.json.Json
import okio.Path.Companion.toOkioPath
import kotlin.test.*
import androidx.compose.ui.test.*
import androidx.compose.runtime.mutableStateOf
import com.xingheyuzhuan.shiguangschedule.ui.settings.holiday.HolidayDateSettingsScreen
import com.xingheyuzhuan.shiguangschedule.ui.settings.notification.NotificationSettingsViewModel
import com.xingheyuzhuan.shiguangschedule.ui.settings.quickactions.delete.QuickDeleteViewModel
import com.xingheyuzhuan.shiguangschedule.ui.settings.quickactions.tweaks.TweakScheduleViewModel
import com.xingheyuzhuan.shiguangschedule.tool.SecureCrypto
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.getString
import shiguangschedule.shared.generated.resources.*

class ScheduleRecoveryTest {
    private class Store<T>(initial: T) : DataStore<T> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (T) -> T): T =
            transform(data.value).also { data.value = it }
    }

    @OptIn(ExperimentalSerializationApi::class, ExperimentalTestApi::class)
    @Test fun failedSecondTableAndSchemePreserveStoredData() = runBlocking {
        val databaseFile = java.io.File.createTempFile("round-three", ".sqlite")
        val db = Room.databaseBuilder<MainAppDatabase>(databaseFile.absolutePath) { MainAppDatabaseConstructor.initialize() }
            .setDriver(BundledSQLiteDriver()).build()
        try {
            db.courseTableDao().insert(CourseTable("old", "Original", 0))
            val settings = AppSettingsRepository(Store(emptyPreferences()), db.courseTableDao(), db.courseTableConfigDao())
            val style = StyleSettingsRepository(Store(ScheduleGridStyleProto()))
            val times = TimeScheduleRepository(db, db.timeTableDao(), db.timeSlotDao(), db.courseTimeBindingDao(), db.timeTableComboDao())
            val courses = CourseTableRepository(db, db.courseTableDao(), db.courseDao(), db.courseWeekDao(), times, settings)
            val conversion = CourseConversionRepository(db, db.courseDao(), db.courseWeekDao(), db.timeSlotDao(), settings, style, times)
            val backup = BackupRepository(db, 1, "test", db.courseTableDao(), courses, conversion, settings, style)
            val original = Course("course", "old", "Original", "", "", 1, 1, 1, false, null, null, 0)
            courses.upsertCourse(original, listOf(1))
            val oldStyle = checkNotNull(backup.exportAppStyleBytes())
            style.setHideTeacher(true)
            val model = Wire.CourseTableExportModel(emptyList(), emptyList(), Wire.CourseConfigJsonModel())
            val first = Wire.SingleTablePack("one", "First", 0, model)
            val bad = first.copy(tableId = "two", tableData = model.copy(timeSlots = listOf(Wire.TimeSlotJsonModel(2, "09:00", "10:00"))))
            val envelope = Wire.TotalAppBackupEnvelope(0, Wire.COURSE_SCHEMA_VERSION, "one", listOf(first, bad))
            val payload = Wire.cbor.encodeToByteArray(Wire.TotalAppBackupEnvelope.serializer(), envelope)
            val meta = BackupMeta(0, 1, "test", listOf(ModuleInfo("style", 1), ModuleInfo("course", 1)))
            val result = backup.restoreFullSoftwareBackup(AppBackupPackage(meta, mapOf("style" to oldStyle, "course" to payload)))
            assertIs<IllegalArgumentException>(result.exceptionOrNull())
            assertContains(result.exceptionOrNull()!!.message!!, "1")
            assertTrue(style.getStyleOnce().hideTeacher)
            val goodCourse = Wire.cbor.encodeToByteArray(Wire.TotalAppBackupEnvelope.serializer(), envelope.copy(allTables = listOf(first)))
            val malformedStyle = Wire.cbor.encodeToByteArray(StyleBackupEnvelope.serializer(), StyleBackupEnvelope(0, 1, byteArrayOf(-1)))
            assertTrue(backup.restoreFullSoftwareBackup(AppBackupPackage(meta, mapOf("course" to goodCourse, "style" to malformedStyle))).isFailure)
            assertTrue(style.getStyleOnce().hideTeacher)
            assertEquals("old", settings.getAppSettingsOnce().currentCourseTableId)
            assertEquals("old", courses.getAllCourseTables().first().single().id)
            assertEquals(original, db.courseDao().getCoursesByTableId("old").first().single())
            assertFails { courses.saveCourseSchemes(listOf(original.id), listOf(original.copy(id = "first") to listOf(2), original.copy(id = "bad", courseTableId = "absent") to listOf(3))) }
            assertEquals(original, db.courseDao().getCoursesByTableId("old").first().single())
            courses.saveCourseSchemes(emptyList(), listOf(original.copy(name = "Edited") to listOf(3)))
            val edited = db.courseDao().getCoursesWithWeeksByTableId("old").first().single()
            assertEquals("Edited", edited.course.name)
            assertEquals(listOf(3), edited.weeks.map { it.weekNumber })
            val start = LocalDate.parse("2026-08-31")
            assertNull(settings.quickActionWeek(LocalDate.parse("2026-08-30"), start, 7))
            assertEquals(2, settings.quickActionWeek(LocalDate.parse("2026-09-06"), start, 7))
            assertEquals(1, settings.quickActionWeek(LocalDate.parse("2026-09-06"), start, 1))
            suspend fun export(zone: String) = IcsExportTool.generateIcsFileContent(listOf(edited),
                { listOf(TimeSlot("old", 1, "09:00", "10:00")) }, start, 20, 1, timeZone = TimeZone.of(zone))
            val shanghai = export("Asia/Shanghai")
            val newYork = export("America/New_York")
            assertContains(shanghai, "DTSTART:20260914T010000Z")
            assertContains(newYork, "DTSTART:20260914T130000Z")
            assertEquals(shanghai.lineSequence().single { it.startsWith("UID:") }, newYork.lineSequence().single { it.startsWith("UID:") })
            val sunday = LocalDate.parse("2026-09-06")
            val monday = sunday.plus(DatePeriod(days = 1))
            val before = LocalDate.parse("2026-08-30")
            settings.insertOrUpdateCourseConfig(CourseTableConfig("old", semesterStartDate = start.toString(), firstDayOfWeek = 7))
            courses.upsertCourse(original.copy(id = "sun", day = 7), listOf(2))
            val tweak = TweakScheduleViewModel(settings, courses)
            withTimeout(5000) { tweak.uiState.first { it.selectedCourseTable?.id == "old" } }
            tweak.onFromDateSelected(sunday)
            withTimeout(5000) { tweak.uiState.first { it.fromCourses.any { row -> row.course.id == "sun" } } }
            tweak.onToDateSelected(before)
            withTimeout(5000) { tweak.uiState.first { it.toDate == before } }
            tweak.moveCourses()
            withTimeout(5000) { tweak.uiState.first { it.errorMessage != null } }
            assertEquals(7, db.courseDao().getCoursesByTableId("old").first().single { it.id == "sun" }.day)
            tweak.onToDateSelected(monday)
            withTimeout(5000) { tweak.uiState.first { it.toDate == monday } }
            tweak.moveCourses()
            withTimeout(5000) { tweak.uiState.first { it.successMessage != null } }
            val moved = db.courseDao().getCoursesWithWeeksByTableId("old").first().single { it.course.id == "sun" }
            assertEquals(1, moved.course.day)
            assertEquals(2, moved.weeks.single().weekNumber)
            val delete = QuickDeleteViewModel(settings, courses)
            withTimeout(5000) { delete.uiState.first { it.semesterStartDate == start } }
            delete.setDateRange(monday, monday)
            withTimeout(5000) { delete.uiState.first { it.affectedCourses.any { item -> item.targetWeek == 2 } } }
            delete.setDateRange(before, before)
            withTimeout(5000) { delete.uiState.first { it.affectedCourses.isEmpty() } }
            delete.executeDelete()
            delete.setDateRange(monday, monday)
            withTimeout(5000) { delete.uiState.first { it.affectedCourses.isNotEmpty() } }
            delete.executeDelete()
            withTimeout(5000) { delete.uiState.first { it.successMessage != null } }
            assertTrue(db.courseDao().getCoursesWithWeeksByTableId("old").first().single { it.course.id == "sun" }.weeks.isEmpty())

            val shared = TimeTable("other", null, 0)
            db.courseTableDao().insert(CourseTable("other", "Other", 0))
            times.saveExclusiveTimeTable(shared, listOf(TimeSlot("other", 1, "09:00", "10:00")))
            times.bindCourseTableToTimeSchedule("old", CourseTimeBinding.TargetType.SINGLE, "other")
            assertTrue(courses.deleteCourseTable(CourseTable("other", "Other", 0)))
            assertNotNull(times.getTimeTableOnce("other"))
            val unused = CourseTable("unused", "Unused", 0)
            db.courseTableDao().insert(unused)
            times.saveExclusiveTimeTable(TimeTable("unused", null, 0), listOf(TimeSlot("unused", 1, "09:00", "10:00")))
            courses.upsertCourse(original.copy(id = "remove", courseTableId = "unused"), listOf(1))
            assertTrue(courses.deleteCourseTable(unused))
            assertNull(times.getTimeTableOnce("unused"))
            assertTrue(db.timeSlotDao().getTimeSlotsOnceByTimeTableId("unused").isEmpty())
            assertFalse(db.courseDao().exists("remove"))
            assertTrue(db.courseDao().exists("sun"))

            val editor = com.xingheyuzhuan.shiguangschedule.ui.settings.course.AddEditCourseViewModel(courses, times, settings, style)
            editor.initWithId("course")
            withTimeout(5000) { editor.uiState.first { it.isDataLoaded } }
            editor.onNameChange("Retry from editor")
            editor.addScheme()
            val secondScheme = editor.uiState.value.schemes.last().id
            editor.updateScheme(secondScheme) { it.copy(teacher = "fail-second") }
            BundledSQLiteDriver().open(databaseFile.absolutePath).use { connection ->
                connection.execSQL("CREATE TRIGGER fail_second BEFORE INSERT ON courses WHEN NEW.teacher = 'fail-second' BEGIN SELECT RAISE(ABORT, 'injected scheme failure'); END")
            }
            editor.onSave()
            val writeError = withTimeout(5000) { editor.uiEvent.first() }
            assertContains(assertIs<com.xingheyuzhuan.shiguangschedule.ui.settings.course.UiEvent.WriteFailed>(writeError).message, "injected scheme failure")
            assertEquals("Edited", db.courseDao().getCoursesByTableId("old").first().single { it.id == "course" }.name)
            assertEquals("Retry from editor", editor.uiState.value.name)
            editor.updateScheme(secondScheme) { it.copy(teacher = "corrected") }
            editor.onSave()
            assertIs<com.xingheyuzhuan.shiguangschedule.ui.settings.course.UiEvent.SaveSuccess>(withTimeout(5000) { editor.uiEvent.first() })
            assertEquals(2, db.courseDao().getCoursesByTableId("old").first().count { it.name == "Retry from editor" })

            val holiday = NotificationSettingsViewModel(settings)
            val backupVm = BackupViewModel(ApiConfigRepository(Store(emptyPreferences()), SecureCrypto()), backup)
            val damagedZip = ZipUtils.createZip(mapOf("meta.json" to Json.encodeToString(BackupMeta.serializer(), meta).encodeToByteArray(),
                "course.cbor" to payload, "style.cbor" to oldStyle))
            assertFalse(backupVm.importFromLocalZip(okio.Buffer().write(damagedZip)))
            assertContains(assertIs<TestResult.Error>(backupVm.uiState.value.testResult).message, result.exceptionOrNull()!!.message!!)
            val holidayPage = mutableStateOf(true)
            val saved = db.courseDao().getCoursesWithWeeksByTableId("old").first()
            runComposeUiTest {
                setContent { if (holidayPage.value) HolidayDateSettingsScreen({}, holiday) else BackupScreen({}, backupVm) }
                fun label(resource: org.jetbrains.compose.resources.StringResource) = runBlocking { getString(resource) }
                fun click(resource: org.jetbrains.compose.resources.StringResource) =
                    onAllNodesWithText(label(resource)).onLast().performClick()
                click(Res.string.item_add_skipped_dates)
                onNodeWithText(label(Res.string.label_skip_start_date), substring = true).assertExists()
                click(Res.string.action_cancel)
                click(Res.string.item_view_skipped_dates)
                onNodeWithText(label(Res.string.action_close)).assertExists()
                click(Res.string.action_close)
                click(Res.string.item_clear_skipped_dates)
                onNodeWithText(label(Res.string.dialog_text_clear_confirmation)).assertExists()
                click(Res.string.action_cancel)
                runOnIdle { holidayPage.value = false }
                click(Res.string.item_restore_data)
                click(Res.string.action_confirm)
                onNodeWithText(label(Res.string.restore_overwrite_warning)).assertExists()
                click(Res.string.action_cancel)
                onNodeWithText(label(Res.string.restore_overwrite_warning)).assertDoesNotExist()
            }
            assertEquals(saved, db.courseDao().getCoursesWithWeeksByTableId("old").first())
            assertTrue(style.getStyleOnce().hideTeacher)
        } finally {
            db.close()
            databaseFile.delete()
        }
    }

    @Test fun interruptedWebDavAndIncompleteLocalZip() = runBlocking {
        val meta = BackupMeta(0, 1, "test", listOf(ModuleInfo("course", 1), ModuleInfo("style", 1)))
        val old = AppBackupPackage(meta, mapOf("course" to byteArrayOf(1), "style" to byteArrayOf(2)))
        val next = old.copy(payloadMap = mapOf("course" to byteArrayOf(3), "style" to byteArrayOf(4)))
        val remote = mutableMapOf<String, ByteArray>()
        val publish: suspend (String, String) -> Boolean = { staged, name ->
            remote[name] = checkNotNull(remote.remove(staged))
            true
        }
        assertTrue(publishWebDavBackup(old, publish) { name, data -> remote[name] = data; true })
        val previous = remote.getValue("meta.json")
        assertFalse(publishWebDavBackup(next, publish) { name, data ->
            if (name.endsWith("-style.cbor")) false else { remote[name] = data; true }
        })
        assertContentEquals(previous, remote.getValue("meta.json"))
        assertFalse(publishWebDavBackup(next, { _, _ -> false }) { name, data -> remote[name] = data; true })
        assertContentEquals(previous, remote.getValue("meta.json"))
        val restored = Json.decodeFromString<BackupMeta>(previous.decodeToString())
        for ((key, data) in old.payloadMap) assertContentEquals(data, remote[restored.remoteModuleName(key)])
        assertEquals("course.cbor", meta.remoteModuleName("course"))
        val zip = java.io.File.createTempFile("schedule-round-three", ".zip")
        try {
            val entries = mapOf("meta.json" to Json.encodeToString(BackupMeta.serializer(), meta).encodeToByteArray(), "course.cbor" to byteArrayOf(1))
            zip.writeBytes(ZipUtils.createZip(entries))
            assertContains(assertFails { readLocalBackup(zip.toOkioPath()) }.message.orEmpty(), "style")
            zip.writeBytes(ZipUtils.createZip(entries + ("style.cbor" to byteArrayOf(2))))
            assertContentEquals(byteArrayOf(2), readLocalBackup(zip.toOkioPath()).payloadMap["style"])
        } finally {
            zip.delete()
        }
    }

    @Test fun webDavHttpFailurePreservesPublishedGeneration() = runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val refuseMove = java.util.concurrent.atomic.AtomicBoolean(false)
        val failStyle = java.util.concurrent.atomic.AtomicBoolean(false)
        server.createContext("/") { request ->
            request.use {
                val path = request.requestURI.path
                var body = byteArrayOf()
                val status = when (request.requestMethod) {
                    "MKCOL" -> 201
                    "PUT" -> if (failStyle.get() && path.endsWith("-style.cbor")) 503 else {
                        files[path] = request.requestBody.readBytes()
                        201
                    }
                    "MOVE" -> if (refuseMove.get()) 405 else {
                        val destination = java.net.URI(request.requestHeaders.getFirst("Destination")).path
                        files[destination] = files.remove(path)!!
                        204
                    }
                    "GET" -> files[path]?.let { body = it; 200 } ?: 404
                    else -> 405
                }
                request.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
                if (body.isNotEmpty()) request.responseBody.write(body)
            }
        }
        server.start()
        val client = com.xingheyuzhuan.shiguangschedule.data.api.webdav.WebDavClient(
            com.xingheyuzhuan.shiguangschedule.data.api.webdav.WebDavConfig("http://127.0.0.1:${server.address.port}", "mock", "mock", "fixture"))
        val local = java.io.File.createTempFile("webdav-fixture", ".tmp")
        try {
            val meta = BackupMeta(0, 1, "test", listOf(ModuleInfo("course", 1), ModuleInfo("style", 1)))
            suspend fun publish(value: Int) = publishWebDavBackup(
                AppBackupPackage(meta, mapOf("course" to byteArrayOf(value.toByte()), "style" to byteArrayOf(value.toByte()))),
                { from, to -> client.publishFile("Backup/$from", "Backup/$to") }
            ) { name, data ->
                local.writeBytes(data)
                client.uploadFile(local.toOkioPath(), "Backup/$name")
            }
            assertTrue(publish(1))
            failStyle.set(true)
            assertFalse(publish(2))
            failStyle.set(false)
            refuseMove.set(true)
            assertFalse(publish(3))
            assertTrue(client.downloadFile("Backup/meta.json", local.toOkioPath()))
            val active = Json.decodeFromString<BackupMeta>(local.readText())
            for (module in active.modules) {
                assertTrue(client.downloadFile("Backup/${active.remoteModuleName(module.key)}", local.toOkioPath()))
                assertContentEquals(byteArrayOf(1), local.readBytes())
            }
        } finally {
            client.close()
            server.stop(0)
            local.delete()
        }
    }

    @Test fun saturatedCourseQueueLeavesAgendaCapacity() {
        val courses = (1..96).take(iosReminderSlots(0))
        assertEquals(32, courses.size)
        assertEquals(32, iosReminderSlots(courses.size))
        assertEquals(4, iosReminderSlots(60))
        assertEquals(0, iosReminderSlots(64))
    }
}

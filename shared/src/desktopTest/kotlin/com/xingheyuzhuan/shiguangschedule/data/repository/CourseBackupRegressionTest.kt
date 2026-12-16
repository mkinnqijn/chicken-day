package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.db.main.*
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTimeBinding.TargetType
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport as Wire
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.test.*

class CourseBackupRegressionTest {
    private class Store<T>(initial: T) : DataStore<T> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (T) -> T): T =
            transform(data.value).also { data.value = it }
    }

    private class Fixture(val db: MainAppDatabase) {
        val settings = AppSettingsRepository(Store(emptyPreferences()), db.courseTableDao(), db.courseTableConfigDao())
        val style = StyleSettingsRepository(Store(ScheduleGridStyleProto()))
        val times = TimeScheduleRepository(db, db.timeTableDao(), db.timeSlotDao(), db.courseTimeBindingDao(), db.timeTableComboDao())
        val courses = CourseTableRepository(db, db.courseTableDao(), db.courseDao(), db.courseWeekDao(), times, settings)
        val conversion = CourseConversionRepository(db, db.courseDao(), db.courseWeekDao(), db.timeSlotDao(), settings, style, times)
        val backup = BackupRepository(db, 1, "test", db.courseTableDao(), courses, conversion, settings, style)

        suspend fun seedSchedules() {
            for (id in listOf("a", "b", "c")) {
                if (id != "a") db.courseTableDao().insert(CourseTable(id, id, 1))
                settings.insertOrUpdateCourseConfig(CourseTableConfig(id, showWeekends = id != "b"))
                times.saveExclusiveTimeTable(TimeTable(id, null, 0), listOf(TimeSlot(id, 1, "08:00", "08:45")))
            }
            settings.setStoredCourseSelection("b")
            courses.upsertCourse(Course("course", "a", "数学", "", "", 1, 1, 1, false, null, null, 2), listOf(1, 3))
            for ((id, hour) in mapOf("base" to "09", "winter" to "10", "unused" to "11")) {
                times.savePublicTimeTable(TimeTable(id, id, 1, 50, 15), listOf(TimeSlot(id, 1, "$hour:00", "$hour:50", "晨读")))
            }
            for ((id, base) in mapOf("combo" to "base", "dynamic" to null)) {
                times.saveTimeTableCombo(TimeTableCombo(id, id, base, 1), listOf(
                    TimeTableComboRule("rule-$id", id, "winter", "2026-12-01", "2026-12-31")
                ))
            }
            times.bindCourseTableToTimeSchedule("a", TargetType.COMBO, "combo")
            times.bindCourseTableToTimeSchedule("b", TargetType.SINGLE, "base")
            times.bindCourseTableToTimeSchedule("c", TargetType.COMBO, "dynamic")
        }

        suspend fun start(id: String, date: String = "2026-11-30") =
            times.getEffectiveTimeSlotsOnce(id, LocalDate.parse(date)).single().startTime

        suspend fun share(id: String): Wire.CourseTableImportModel =
            Wire.json.decodeFromString(Wire.json.encodeToString(requireNotNull(conversion.exportCourseTableToJson(id))))
    }

    private suspend fun <T> database(test: suspend Fixture.() -> T): T {
        val file = File.createTempFile("schedule-backup", ".sqlite")
        val db = Room.databaseBuilder<MainAppDatabase>(file.absolutePath) { MainAppDatabaseConstructor.initialize() }
            .setDriver(BundledSQLiteDriver()).build()
        try {
            db.courseTableDao().insert(CourseTable("a", "a", 0))
            return Fixture(db).test()
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test fun ordinaryJsonRemapsCourseAndWeeksAndRollsBackMalformedBinding() = runBlocking {
        database {
            seedSchedules()
            val original = db.courseDao().getCoursesWithWeeksByTableId("a").first().single()
            val model = share("a")
            val library = assertNotNull(model.schedule?.library)
            assertEquals(setOf("base", "winter"), library.tables.map { it.id }.toSet())
            assertEquals("combo", library.combos.single().id)
            conversion.importCourseTableFromJson("b", model)
            val copy = db.courseDao().getCoursesWithWeeksByTableId("b").first().single()
            assertNotEquals(original.course.id, copy.course.id)
            assertEquals(setOf(1, 3), copy.weeks.map { it.weekNumber }.toSet())
            assertTrue(copy.weeks.all { it.courseId == copy.course.id })
            assertEquals(original, db.courseDao().getCoursesWithWeeksByTableId("a").first().single())
            assertTrue(settings.getCourseConfigOnce("b")!!.showWeekends)
            assertEquals("10:00", start("b", "2026-12-01"))
            val bad = model.copy(courses = emptyList(), schedule = Wire.ScheduleBinding("SINGLE", "missing"))
            assertFails { conversion.importCourseTableFromJson("b", bad) }
            assertEquals(copy, db.courseDao().getCoursesWithWeeksByTableId("b").first().single())
            assertEquals("combo", times.getBinding("b")!!.targetId)
            val legacy = Wire.json.decodeFromString<Wire.CourseTableImportModel>("""{"courses":[],"config":{"semesterTotalWeeks":17}}""")
            conversion.importCourseTableFromJson("b", legacy)
            assertTrue(settings.getCourseConfigOnce("b")!!.showWeekends)
            assertEquals("combo", times.getBinding("b")!!.targetId)
        }
    }

    @Test fun standaloneJsonPreservesUnrelatedPlansAndMapsCollisionsOnce() = runBlocking {
        val share = database { seedSchedules(); share("a") }
        database {
            times.savePublicTimeTable(TimeTable("base", "Other", 1), listOf(TimeSlot("base", 1, "07:00", "07:45")))
            val localRule = TimeTableComboRule("rule-combo", "combo", "base", "2027-03-01", "2027-03-02")
            times.saveTimeTableCombo(TimeTableCombo("combo", "Local combo", "base", 1), listOf(localRule))
            repeat(2) {
                conversion.importCourseTableFromJson("a", share)
                assertEquals("09:00", start("a"))
                assertEquals("10:00", start("a", "2026-12-31"))
                assertNotEquals("combo", times.getBinding("a")!!.targetId)
                assertEquals(localRule, db.timeTableComboDao().getRuleById("rule-combo"))
                assertEquals("07:00", db.timeSlotDao().getTimeSlot(1, "base")!!.startTime)
                assertEquals(3, times.getAllPublicTimeTables().first().size)
                assertEquals(2, times.getAllCombos().first().size)
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test fun fullCborRestoresPublicAndDynamicCombinedPlansOnAnIndependentDatabase() = runBlocking {
        val exported = database {
            seedSchedules()
            requireNotNull(backup.createFullSoftwareBackup(listOf(BackupModule.COURSE)))
        }
        database {
            repeat(2) {
                backup.restoreFullSoftwareBackup(exported).getOrThrow()
                assertEquals("b", settings.storedCourseSelection())
                assertTrue(settings.getCourseConfigOnce("a")!!.showWeekends)
                assertFalse(settings.getCourseConfigOnce("b")!!.showWeekends)
                assertEquals("09:00", start("a"))
                assertEquals("09:00", start("b"))
                assertEquals("08:00", start("c"))
                assertEquals("10:00", start("a", "2026-12-05"))
                assertEquals("10:00", start("c", "2026-12-05"))
                assertEquals("base", times.getBinding("b")!!.targetId)
                assertEquals(50, times.getTimeTableOnce("base")!!.defaultClassDuration)
                assertEquals("晨读", db.timeSlotDao().getTimeSlot(1, "winter")!!.alias)
                assertEquals(3, times.getAllPublicTimeTables().first().size)
                assertEquals(2, times.getAllCombos().first().size)
            }
            val legacy = Wire.TotalAppBackupEnvelope(0, 1, "legacy", listOf(
                Wire.SingleTablePack("legacy", "legacy", 1, Wire.CourseTableExportModel(
                    emptyList(), listOf(Wire.TimeSlotJsonModel(1, "07:00", "07:45")), Wire.CourseConfigJsonModel()
                ))
            ))
            val payload = Wire.cbor.encodeToByteArray(Wire.TotalAppBackupEnvelope.serializer(), legacy)
            backup.restoreFullSoftwareBackup(exported.copy(payloadMap = mapOf("course" to payload))).getOrThrow()
            assertEquals("07:00", start("legacy"))
            assertFalse(settings.getCourseConfigOnce("legacy")!!.showWeekends)
        }
    }

    @Test fun invalidMiddleRowRejectsTheEntireJsonOrListWithoutReplacingOriginalCourses() = runBlocking {
        database {
            seedSchedules()
            val before = share("a")
            val row = before.courses.single().copy(id = null)
            val malformed = listOf(
                row.copy(day = 0), row.copy(day = 8),
                row.copy(weeks = listOf(1, 0)), row.copy(weeks = listOf(1, 21)),
                row.copy(startSection = null), row.copy(endSection = null),
                row.copy(startSection = 0), row.copy(startSection = 2, endSection = 1),
                row.copy(endSection = 2), // Bound combo only has one period.
                row.copy(isCustomTime = true, customStartTime = "09:00", customEndTime = "08:00")
            )
            for (bad in malformed) {
                val rows = listOf(row.copy(name = "First"), bad, row.copy(name = "Last"))
                val json = Wire.json.encodeToString(Wire.CourseTableImportModel(rows))
                assertFailsWith<IllegalArgumentException>("JSON: $bad") {
                    conversion.importCourseTableFromJson("a", Wire.json.decodeFromString(json))
                }
                assertEquals(before, share("a"))
                assertFailsWith<IllegalArgumentException>("list: $bad") {
                    conversion.importCoursesFromList("a", rows)
                }
                assertEquals(before, share("a"))
            }
        }
    }

    @Test fun importUsesIncomingSemesterAndBoundPlanRatherThanStaleOrExclusiveDefaults() = runBlocking {
        database {
            seedSchedules()
            val original = share("a")
            val binding = assertNotNull(original.schedule)
            val library = assertNotNull(binding.library)
            val longer = library.copy(tables = library.tables.map {
                if (it.id != "base") it else it.copy(timeSlots = it.timeSlots + Wire.TimeSlotJsonModel(2, "10:00", "10:50"))
            })
            val row = original.courses.single().copy(id = null, day = 7, weeks = listOf(1, 24), endSection = 2)
            val model = original.copy(
                config = requireNotNull(original.config).copy(semesterTotalWeeks = 24),
                schedule = binding.copy(library = longer),
                courses = listOf(row)
            )
            conversion.importCourseTableFromJson("b", model)
            assertEquals(2, times.getEffectiveTimeSlotsOnce("b", LocalDate.parse("2026-12-01")).size)
            val current = share("b")
            assertEquals(listOf(1, 24), current.courses.single().weeks.sorted())
            // No config/slots in a partial import: validate against the existing active plan.
            conversion.importCoursesFromList("b", listOf(row))
            val imported = share("b")
            for (invalid in listOf(
                Wire.CourseConfigJsonModel(semesterTotalWeeks = Int.MAX_VALUE),
                Wire.CourseConfigJsonModel(semesterTotalWeeks = 0),
                Wire.CourseConfigJsonModel(firstDayOfWeek = 8)
            )) {
                assertFailsWith<IllegalArgumentException> { conversion.importCourseConfig("b", invalid) }
                assertFailsWith<IllegalArgumentException> {
                    conversion.importCourseTableFromJson("b", model.copy(courses = emptyList(), config = invalid))
                }
            }
            assertFailsWith<IllegalArgumentException> { conversion.importCoursesFromList("b", listOf(row.copy(weeks = listOf(25)))) }
            assertFailsWith<IllegalArgumentException> {
                conversion.importCourseTableFromJson("b", model.copy(config = Wire.CourseConfigJsonModel(semesterTotalWeeks = 23)))
            }
            // Rebind to the one-period exclusive plan; neither the new binding nor the new course should survive.
            assertFailsWith<IllegalArgumentException> {
                conversion.importCourseTableFromJson("b", model.copy(schedule = null))
            }
            assertEquals(imported, share("b"))
        }
    }

    @Test fun legacyFilesMayOmitTimetablesAndCustomPeriodsAndKeepEmptyWeekRows() = runBlocking {
        database {
            // No timetable at all, as in an old single-table file restored to a new database.
            val model = Wire.json.decodeFromString<Wire.CourseTableImportModel>("""{"courses":[
                {"name":"Math","teacher":"","position":"","day":1,"startSection":1,"endSection":2,"weeks":[1,20]},
                {"name":"Extra","teacher":"","position":"","day":7,"isCustomTime":true,"customStartTime":"21:00","customEndTime":"21:45","weeks":[20]},
                {"name":"Cleared","teacher":"","position":"","day":3,"startSection":1,"endSection":1,"weeks":[]}
            ]}""")
            conversion.importCourseTableFromJson("a", model)
            val imported = share("a").courses.associateBy { it.name }
            assertEquals(3, imported.size)
            assertEquals(2, imported.getValue("Math").endSection)
            assertEquals("21:45", imported.getValue("Extra").customEndTime)
            assertNull(imported.getValue("Extra").startSection)
            // Quick delete can remove the last occurrence without deleting the course.
            assertTrue(imported.getValue("Cleared").weeks.isEmpty())
        }
    }

    @Test fun snapshotsKeepDormantWeeksAndPeriodsButRejectInvalidCoordinates() = runBlocking {
        database {
            seedSchedules()
            val longer = listOf(TimeSlot("a", 1, "08:00", "08:45"), TimeSlot("a", 2, "09:00", "09:45"))
            times.saveExclusiveTimeTable(TimeTable("a", null, 0), longer)
            times.bindCourseTableToTimeSchedule("a", TargetType.SINGLE, "a")
            val row = share("a").courses.single().copy(endSection = 2, weeks = listOf(1, 20))
            conversion.importCoursesFromList("a", listOf(row))
            // Both actions are allowed by Settings and deliberately leave saved courses intact.
            settings.insertOrUpdateCourseConfig(requireNotNull(settings.getCourseConfigOnce("a")).copy(semesterTotalWeeks = 17))
            times.bindCourseTableToTimeSchedule("a", TargetType.SINGLE, "base")
            val exported = share("a")
            conversion.importCourseTableFromJson("b", exported)
            val imported = share("b")
            assertEquals(17, imported.config?.semesterTotalWeeks)
            assertEquals(listOf(1, 20), imported.courses.single().weeks.sorted())
            assertEquals(2, imported.courses.single().endSection)
            assertEquals("09:00", start("b"))
            val saved = exported.courses.single()
            for (bad in listOf(saved.copy(day = 8), saved.copy(weeks = listOf(31)), saved.copy(endSection = 1440))) {
                assertFailsWith<IllegalArgumentException> {
                    conversion.importCourseTableFromJson("b", exported.copy(courses = listOf(bad)))
                }
            }
            assertEquals(imported, share("b"))
            val archive = requireNotNull(backup.createFullSoftwareBackup(listOf(BackupModule.COURSE)))
            backup.restoreFullSoftwareBackup(archive).getOrThrow()
            assertEquals(imported, share("b"))
            // Reactivating the old range exposes the stored occurrence again.
            settings.insertOrUpdateCourseConfig(requireNotNull(settings.getCourseConfigOnce("b")).copy(semesterTotalWeeks = 20))
            times.bindCourseTableToTimeSchedule("b", TargetType.SINGLE, "b")
            assertEquals(2, times.getEffectiveTimeSlotsOnce("b", LocalDate.parse("2026-12-01")).size)
            assertEquals(listOf(1, 20), share("b").courses.single().weeks.sorted())
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test fun fullRestoreRejectsInvalidSecondTableAndRollsBackEarlierTables() = runBlocking {
        database {
            seedSchedules()
            val before = share("a")
            val source = requireNotNull(conversion.exportCourseTableToJson("a"))
            val first = Wire.SingleTablePack("x", "First", 1, source.copy(
                schedule = Wire.ScheduleBinding("SINGLE", "y"),
                courses = listOf(source.courses.single().copy(endSection = 2))
            ))
            val second = Wire.SingleTablePack("y", "Second", 2, source.copy(
                schedule = null, courses = emptyList(), timeSlots = source.timeSlots + Wire.TimeSlotJsonModel(2, "09:00", "09:45")
            ))
            val backupFile = requireNotNull(backup.createFullSoftwareBackup(listOf(BackupModule.COURSE)))
            suspend fun restore(last: Wire.SingleTablePack): Result<Unit> {
                val envelope = Wire.TotalAppBackupEnvelope(0, 1, "x", listOf(first, last))
                val bytes = Wire.cbor.encodeToByteArray(Wire.TotalAppBackupEnvelope.serializer(), envelope)
                return backup.restoreFullSoftwareBackup(backupFile.copy(payloadMap = mapOf("course" to bytes)))
            }
            val bad = source.courses.single().copy(id = "bad", endSection = 0)
            val malformed = second.copy(tableData = second.tableData.copy(courses = listOf(bad)))
            assertIs<IllegalArgumentException>(restore(malformed).exceptionOrNull())
            assertEquals(setOf("a", "b", "c"), db.courseTableDao().getTableIds().toSet())
            assertEquals("b", settings.storedCourseSelection())
            assertEquals(before, share("a"))
            restore(second).getOrThrow()
            assertEquals("x", settings.storedCourseSelection())
            assertEquals("y", times.getBinding("x")?.targetId)
            assertEquals(2, share("x").courses.single().endSection)
        }
    }
}

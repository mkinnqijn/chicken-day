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
}

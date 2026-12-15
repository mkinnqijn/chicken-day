package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.db.main.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class EffectiveTimetableWindowTest {
    @Test fun dynamicCombinedRulesAndMissingBindingsResolveTheSameInSingleAndWindowReads() = runBlocking {
        val file = kotlin.io.path.createTempFile(suffix = ".sqlite").toFile()
        val db = Room.databaseBuilder<MainAppDatabase>(file.absolutePath) { MainAppDatabaseConstructor.initialize() }
            .setDriver(BundledSQLiteDriver()).build()
        try {
            db.courseTableDao().insert(CourseTable("own", "Course", 0))
            val tables = db.timeTableDao()
            val slots = db.timeSlotDao()
            val combos = db.timeTableComboDao()
            val bindings = db.courseTimeBindingDao()
            val repo = TimeScheduleRepository(db, tables, slots, bindings, combos)
            repo.saveExclusiveTimeTable(TimeTable("own", null, 0), listOf(TimeSlot("own", 1, "08:30", "09:15")))
            repo.saveExclusiveTimeTable(TimeTable("override", "Winter", 0), listOf(TimeSlot("override", 1, "08:00", "08:45")))
            val monday = LocalDate.parse("2026-12-14")
            val wednesday = LocalDate.parse("2026-12-16")
            val dates = setOf(monday, wednesday)
            combos.insertCombo(TimeTableCombo("combo", "Combined", null, 0))
            combos.insertRules(listOf(TimeTableComboRule("rule", "combo", "override", "2026-12-16", "2026-12-31")))
            bindings.insertOrUpdate(CourseTimeBinding("own", CourseTimeBinding.TargetType.COMBO, "combo"))

            suspend fun checkWindow(expected: Map<LocalDate, String>) {
                val window = withTimeout(5000) { repo.observeEffectiveTimeSlotsForDates("own", dates).first() }
                assertEquals(expected, window.mapValues { (_, value) -> value.single().startTime })
                for (day in dates) assertEquals(expected.getValue(day), repo.getEffectiveTimeSlotsOnce("own", day).single().startTime)
            }

            checkWindow(mapOf(monday to "08:30", wednesday to "08:00"))
            bindings.insertOrUpdate(CourseTimeBinding("own", CourseTimeBinding.TargetType.SINGLE, "missing-public"))
            checkWindow(mapOf(monday to "08:30", wednesday to "08:30"))
            bindings.insertOrUpdate(CourseTimeBinding("own", CourseTimeBinding.TargetType.COMBO, "missing-combo"))
            checkWindow(mapOf(monday to "08:30", wednesday to "08:30"))
        } finally {
            db.close()
            file.delete()
        }
        Unit
    }
}

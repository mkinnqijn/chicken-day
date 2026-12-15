package com.xingheyuzhuan.shiguangschedule.data.repository

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWeek
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabaseConstructor
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeTable
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.AppThemeMode
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport
import com.xingheyuzhuan.shiguangschedule.data.model.DualColor
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PersonalizedCourseTransferTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun transfersSelectedTableColorsThemeAndWallpaperBetweenDifferentStorageDirectories() = runBlocking {
        fixture("source") { source ->
            val wallpaper = source.wallpaper("wallpaper_original.jpg")
            source.style.setBackgroundImagePath(wallpaper.absolutePath)
            val colorMap = listOf(DualColor(Color.Red, Color.Blue), DualColor(Color.Yellow, Color.Green))
            source.style.setCourseColorMaps(colorMap)
            source.style.setCourseBlockFontScale(1.25f)
            source.style.setHideTeacher(true)
            source.settings.insertOrUpdateAppSettings(source.settings.getAppSettingsOnce().copy(
                themeMode = AppThemeMode.DARK,
                customLightPrimary = 0xff234567.toInt().toLong(),
                customDarkPrimary = 0xff345678.toInt().toLong(),
                showNonCurrentWeekCourses = true
            ))
            source.settings.insertOrUpdateCourseConfig(config.copy(showWeekends = true, firstDayOfWeek = 7))
            source.addCourse(course("first", color = 0))
            source.addCourse(course("second", color = 1))
            source.times.saveExclusiveTimeTable(
                TimeTable(id = TABLE, name = null, createdAt = 0),
                listOf(TimeSlot(TABLE, 1, "09:10", "10:00"))
            )

            val file = checkNotNull(source.transfer.export(TABLE))
            val ordinary = CourseImportExport.json.decodeFromString<CourseImportExport.CourseTableImportModel>(file)
            assertEquals(listOf("first", "second"), ordinary.courses.mapNotNull { it.id }.sorted())
            assertFalse(file.contains(wallpaper.absolutePath))

            fixture("destination") { target ->
                val oldWallpaper = target.wallpaper("wallpaper_previous.jpg")
                target.style.setBackgroundImagePath(oldWallpaper.absolutePath)
                target.settings.insertOrUpdateAppSettings(target.settings.getAppSettingsOnce().copy(reminderEnabled = true))
                target.db.courseTableDao().insert(CourseTable("other", "另一张课表", 0))
                target.addCourse(course("first", color = 5).copy(courseTableId = "other"))

                target.transfer.import(TABLE, file)

                val restored = target.db.courseDao().getCoursesWithWeeksByTableId(TABLE).first().sortedBy { it.course.colorInt }
                assertEquals(listOf(0, 1), restored.map { it.course.colorInt })
                assertEquals(listOf(2, 4), restored.first().weeks.map { it.weekNumber }.sorted())
                assertEquals("课程备注", restored.first().course.remark)
                assertEquals("简称", restored.first().course.widgetShortName)
                assertNotEquals("first", restored.first().course.id)
                assertEquals("first", target.db.courseDao().getCoursesByTableId("other").first().single().id)
                assertEquals("09:10", target.db.timeSlotDao().getTimeSlotsOnceByTimeTableId(TABLE).single().startTime)
                assertEquals(7, target.settings.getCourseConfigOnce(TABLE)?.firstDayOfWeek)
                assertTrue(target.settings.getCourseConfigOnce(TABLE)?.showWeekends == true)
                val style = target.style.getStyleOnce()
                assertEquals(colorMap, style.courseColorMaps.take(colorMap.size))
                assertEquals(source.style.getStyleOnce().courseColorMaps, style.courseColorMaps)
                assertEquals(1.25f, style.courseBlockFontScale)
                assertTrue(style.hideTeacher)
                val importedWallpaper = File(checkNotNull(style.backgroundImagePath))
                assertEquals(target.directory, importedWallpaper.parentFile)
                assertArrayEquals(wallpaper.readBytes(), importedWallpaper.readBytes())
                assertFalse(oldWallpaper.exists())
                val settings = target.settings.getAppSettingsOnce()
                assertEquals(AppThemeMode.DARK, settings.themeMode)
                assertEquals(0xff234567.toInt().toLong(), settings.customLightPrimary)
                assertEquals(0xff345678.toInt().toLong(), settings.customDarkPrimary)
                assertTrue(settings.showNonCurrentWeekCourses)
                assertTrue(settings.reminderEnabled)
            }
        }
    }

    @Test
    fun malformedFilesAndFailedAppearanceWritesLeaveExistingCourseAndStyleIntact() = runBlocking {
        fixture("source") { source ->
            source.addCourse(course("new"))
            source.style.setHideTeacher(true)
            source.style.setBackgroundImagePath(source.wallpaper("wallpaper_new.jpg").absolutePath)
            val file = checkNotNull(source.transfer.export(TABLE))

            fixture("target") { target ->
                val oldWallpaper = target.wallpaper("wallpaper_old.jpg")
                target.addCourse(course("existing"))
                target.style.setBackgroundImagePath(oldWallpaper.absolutePath)

                assertTrue(runCatching { target.transfer.import(TABLE, """{"courses":[]}""") }.isFailure)
                target.failPreferenceWrite()
                assertTrue(runCatching { target.transfer.import(TABLE, file) }.exceptionOrNull() is IOException)
                assertEquals("existing", target.db.courseDao().getCoursesByTableId(TABLE).first().single().id)
                assertFalse(target.style.getStyleOnce().hideTeacher)
                assertEquals(oldWallpaper.absolutePath, target.style.getStyleOnce().backgroundImagePath)
                assertEquals(listOf(oldWallpaper.name), target.directory.list()?.toList())
            }
        }
    }

    private suspend fun fixture(name: String, test: suspend (Fixture) -> Unit) {
        val directory = temp.newFolder(name)
        val storage = object : AppStorage {
            override val filesDir = directory.toOkioPath()
            override val cacheDir = filesDir
            override fun getDatabasePath(dbName: String) = (filesDir / dbName).toString()
        }
        val db = Room.inMemoryDatabaseBuilder<MainAppDatabase>(RuntimeEnvironment.getApplication()) {
            MainAppDatabaseConstructor.initialize()
        }.setDriver(AndroidSQLiteDriver()).build()
        try {
            db.courseTableDao().insert(CourseTable(TABLE, "课程表", 0))
            val prefs = MemoryStore(emptyPreferences())
            val settings = AppSettingsRepository(prefs, db.courseTableDao(), db.courseTableConfigDao())
            settings.insertOrUpdateCourseConfig(config)
            val style = StyleSettingsRepository(MemoryStore(ScheduleGridStyleProto()))
            val times = TimeScheduleRepository(db, db.timeTableDao(), db.timeSlotDao(),
                db.courseTimeBindingDao(), db.timeTableComboDao())
            val conversion = CourseConversionRepository(db, db.courseDao(), db.courseWeekDao(), db.timeSlotDao(),
                settings, style, times)
            val transfer = PersonalizedCourseTransferRepository(db, conversion, settings, style, storage)
            test(Fixture(db, settings, style, times, transfer, directory) { prefs.failNext = true })
        } finally {
            db.close()
        }
    }

    private data class Fixture(
        val db: MainAppDatabase,
        val settings: AppSettingsRepository,
        val style: StyleSettingsRepository,
        val times: TimeScheduleRepository,
        val transfer: PersonalizedCourseTransferRepository,
        val directory: File,
        val failPreferenceWrite: () -> Unit
    ) {
        suspend fun addCourse(course: Course) {
            db.courseDao().insertAll(listOf(course))
            db.courseWeekDao().insertAll(listOf(CourseWeek(course.id, 2), CourseWeek(course.id, 4)))
        }

        fun wallpaper(name: String): File = File(directory, name).also {
            check(ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpg", it))
        }
    }

    private class MemoryStore<T>(value: T) : DataStore<T> {
        override val data = MutableStateFlow(value)
        var failNext = false

        override suspend fun updateData(transform: suspend (t: T) -> T): T {
            if (failNext) {
                failNext = false
                throw IOException("Injected preference write failure")
            }
            return transform(data.value).also { data.value = it }
        }
    }

    private fun course(id: String, color: Int = 0) = Course(
        id = id, courseTableId = TABLE, name = "同名课程", teacher = "老师", position = "教室",
        day = 7, startSection = 1, endSection = 1, customStartTime = null, customEndTime = null,
        colorInt = color, remark = "课程备注", widgetShortName = "简称"
    )

    private companion object {
        const val TABLE = "selected"
        val config = CourseTableConfig(courseTableId = TABLE, semesterStartDate = "2026-08-31")
    }
}

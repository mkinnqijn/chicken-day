package com.xingheyuzhuan.shiguangschedule.cloud

import android.app.Application
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabaseConstructor
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.ScheduleStyleSerializer
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CloudCourseSettingsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun stylePreferencesAndWallpaperRoundTripIndependently() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val fs = FileSystem.SYSTEM
        try {
            fun endpoint(name: String): Pair<CoursePreferencesSync, StyleSettingsRepository> {
                val dir = temp.newFolder(name).toOkioPath()
                val style = StyleSettingsRepository(DataStoreFactory.create(
                    storage = OkioStorage(fs, ScheduleStyleSerializer) { dir / "style.pb" }, scope = scope))
                val preferences = PreferenceDataStoreFactory.createWithPath(scope = scope) { dir / "app.preferences_pb" }
                return CoursePreferencesSync(preferences, style, CloudWallpaperFiles(fs, dir / "media", dir)) to style
            }
            val (first, styles) = endpoint("source")
            val (second, _) = endpoint("destination")
            val bitmap = "disposable fixture bytes".encodeToByteArray()
            val file = temp.newFile("wallpaper.jpg").apply { writeBytes(bitmap) }
            styles.setHideGridLines(true)
            styles.setBackgroundImagePath(file.absolutePath)
            val records = first.snapshot()
            val (key, reference) = records.entries.single { it.key.startsWith("wallpaper/") }
            assertTrue(records.keys.any { it.startsWith("course_style/") })
            assertEquals(setOf("sha256"), reference.keys)
            val cloud = mutableMapOf<String, ByteArray>()
            first.prepareUpload(listOf(CloudMutation("wallpaper", RecordKey.decode(key).id, 0, reference)),
                upload = { hash, bytes -> cloud[hash] = bytes }, download = { cloud.getValue(it) })
            assertTrue(cloud.getValue(reference.getValue("sha256").jsonPrimitive.content).contentEquals(bitmap))
            second.apply(emptyMap(), records) { cloud.getValue(it) }
            assertEquals(records, second.snapshot())

            val unavailable = mutableSetOf<String>()
            assertTrue(file.delete())
            assertEquals(records - key, first.snapshot { unavailable.add(it) })
            assertEquals(setOf(key), unavailable)
            unavailable.clear()
            styles.setBackgroundImagePath("")
            first.snapshot { unavailable.add(it) }
            assertTrue(unavailable.isEmpty())
            val removal: Map<String, JsonObject?> = mapOf(key to null)
            second.apply(records, removal) { error("Deletion should use the tombstone without downloading") }
            assertEquals(first.snapshot(), second.snapshot())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun deletingTheSelectedCourseTableFallsBackToAnExistingTable() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = Room.inMemoryDatabaseBuilder<MainAppDatabase>(RuntimeEnvironment.getApplication()) {
            MainAppDatabaseConstructor.initialize()
        }.setDriver(AndroidSQLiteDriver()).build()
        try {
            val dir = temp.newFolder("settings").toOkioPath()
            val prefs = PreferenceDataStoreFactory.createWithPath(scope = scope) { dir / "app.preferences_pb" }
            db.courseTableDao().insert(CourseTable("retained", "要保留的课表", 0))
            db.courseTableDao().insert(CourseTable("deleted", "当前选中的课表", 1))
            prefs.edit { it[AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID] = "deleted" }
            val settings = AppSettingsRepository(prefs, db.courseTableDao(), db.courseTableConfigDao())
            assertEquals("deleted", settings.getAppSettingsOnce().currentCourseTableId)
            db.courseTableDao().deleteById("deleted")
            settings.repairCourseSelectionAfterCloudMerge()
            assertEquals("retained", settings.getAppSettingsOnce().currentCourseTableId)
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    fun deviceOnlyChangeDoesNotCreateSyncedDefaultsButAnExplicitResetDoes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = Room.inMemoryDatabaseBuilder<MainAppDatabase>(RuntimeEnvironment.getApplication()) {
            MainAppDatabaseConstructor.initialize()
        }.setDriver(AndroidSQLiteDriver()).build()
        try {
            val dir = temp.newFolder("preferences").toOkioPath()
            val prefs = PreferenceDataStoreFactory.createWithPath(scope = scope) { dir / "app.preferences_pb" }
            val settings = AppSettingsRepository(prefs, db.courseTableDao(), db.courseTableConfigDao())
            val defaults = settings.getAppSettingsOnce()
            settings.insertOrUpdateAppSettings(defaults.copy(reminderEnabled = true))
            assertEquals(null, prefs.data.first()[AppSettingsModel.KEY_CUSTOM_LIGHT_PRIMARY])
            assertEquals(null, prefs.data.first()[AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES])

            settings.insertOrUpdateAppSettings(defaults.copy(showNonCurrentWeekCourses = true))
            assertEquals(true, prefs.data.first()[AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES])
            settings.insertOrUpdateAppSettings(defaults)
            assertEquals(false, prefs.data.first()[AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES])
        } finally {
            scope.cancel()
            db.close()
        }
    }
}

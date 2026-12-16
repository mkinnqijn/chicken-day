package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room3.Room
import androidx.room3.withWriteTransaction
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabaseConstructor
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.CourseAppearance
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport as Wire
import com.xingheyuzhuan.shiguangschedule.data.model.CoursePersonalization
import com.xingheyuzhuan.shiguangschedule.data.model.PersonalizedCourseFile
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import com.xingheyuzhuan.shiguangschedule.ui.settings.conversion.ConversionEvent
import com.xingheyuzhuan.shiguangschedule.ui.settings.conversion.CourseTableConversionViewModel
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.ExperimentalSerializationApi
import okio.Buffer
import okio.ByteString.Companion.toByteString
import okio.Path.Companion.toOkioPath
import org.jetbrains.compose.resources.getString
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.error_import_failed
import shiguangschedule.shared.generated.resources.error_import_personalized_course

@OptIn(ExperimentalSerializationApi::class)
class CourseImportRecoveryTest {
    // Persist the external write, then lose access to that store. An immediate compensation
    // cannot succeed, reproducing the on-disk state left by death before SQL COMMIT.
    private class Store<T>(initial: T) : DataStore<T> {
        override val data = MutableStateFlow(initial)
        var interrupt = false
        private var interrupted = false
        override suspend fun updateData(transform: suspend (T) -> T): T {
            check(!interrupt || !interrupted) { "Store unavailable during immediate rollback" }
            val next = transform(data.value)
            data.value = next
            if (interrupt) {
                interrupted = true
                error("Interrupted after external write")
            }
            return next
        }
    }

    private class Files(val root: File) : AppStorage {
        override val filesDir = root.toOkioPath()
        override val cacheDir = filesDir
        override fun getDatabasePath(dbName: String) = File(root, dbName).absolutePath
        val old = File(root, "wallpaper_original.jpg").also { it.writeText("old") }
        val prefs = Store(emptyPreferences())
        val style = Store(ScheduleGridStyleProto(background_image_path = old.absolutePath, hide_teacher = false))
    }

    private class Session(val db: MainAppDatabase, val files: Files) {
        val settings = AppSettingsRepository(files.prefs, db.courseTableDao(), db.courseTableConfigDao())
        val styles = StyleSettingsRepository(files.style)
        val journal = CourseImportJournal(db, settings, styles)
        val times = TimeScheduleRepository(db, db.timeTableDao(), db.timeSlotDao(), db.courseTimeBindingDao(), db.timeTableComboDao())
        val converter = CourseConversionRepository(db, db.courseDao(), db.courseWeekDao(), db.timeSlotDao(), settings, styles, times)
        val personalized = PersonalizedCourseTransferRepository(db, converter, settings, styles, files)
        val backup by lazy {
            val courses = CourseTableRepository(db, db.courseTableDao(), db.courseDao(), db.courseWeekDao(), times, settings)
            BackupRepository(db, 1, "test", db.courseTableDao(), courses, converter, settings, styles)
        }
    }

    private suspend fun Files.open(test: suspend Session.() -> Unit) {
        val file = File(root, "test.sqlite")
        val db = Room.databaseBuilder<MainAppDatabase>(file.absolutePath) { MainAppDatabaseConstructor.initialize() }
            .setDriver(BundledSQLiteDriver()).build()
        try {
            if (db.courseTableDao().getTableIds().isEmpty()) db.courseTableDao().insert(CourseTable("old", "old", 1))
            Session(db, this).test()
        } finally {
            db.close()
        }
    }

    private fun fixture(test: suspend Files.() -> Unit) = runBlocking {
        val dir = createTempDirectory("course-recovery").toFile()
        try {
            Files(dir).test()
        } finally {
            dir.deleteRecursively()
        }
    }

    private val table = Wire.CourseTableExportModel(emptyList(), emptyList(), Wire.CourseConfigJsonModel(semesterTotalWeeks = 17))
    private val styleBytes = ScheduleGridStyleProto.ADAPTER.encode(ScheduleGridStyleProto(hide_teacher = true))
    private val full = AppBackupPackage(
        BackupMeta(0, 1, "test", listOf(ModuleInfo("course", 1), ModuleInfo("style", 1))),
        mapOf(
            "course" to Wire.cbor.encodeToByteArray(Wire.TotalAppBackupEnvelope.serializer(),
                Wire.TotalAppBackupEnvelope(0, 1, "new", listOf(Wire.SingleTablePack("new", "new", 1, table)))),
            "style" to Wire.cbor.encodeToByteArray(StyleBackupEnvelope.serializer(), StyleBackupEnvelope(0, 1, styleBytes))
        )
    )
    private val jpeg = byteArrayOf(-1, -40, 1, 2, -1, -39)
    private val fileText = PersonalizedCourseFile.encode(table, CoursePersonalization(
        1, CourseAppearance("DARK", true, 10, 20, false), true,
        styleBytes.toByteString().base64(), jpeg.toByteString().base64()
    ))

    @Test fun malformedCourseFileShowsFailureAndKeepsAppearanceAndWallpaper() = fixture {
        open {
            val vm = CourseTableConversionViewModel(converter, personalized)
            val row = Wire.ExportCourseJsonModel("bad", "Math", "", "", 1, 1, 2, 0, listOf(18), remark = null)
            val invalid = table.copy(courses = listOf(row)) // The file specifies a 17-week term.
            val plain = Wire.json.encodeToString(invalid)
            val custom = PersonalizedCourseFile.encode(invalid, PersonalizedCourseFile.decode(fileText).second)
            for ((text, hasStyle) in listOf(plain to false, custom to true)) {
                vm.handleFileImport("old", Buffer().writeUtf8(text), hasStyle)
                val event = withTimeout(10_000) { vm.events.first() }
                val error = if (hasStyle) Res.string.error_import_personalized_course else Res.string.error_import_failed
                assertEquals(ConversionEvent.ShowMessage(getString(error)), event)
                assertNull(settings.getCourseConfigOnce("old"))
                assertTrue(db.courseDao().getCoursesWithWeeksByTableId("old").first().isEmpty())
                assertEquals(emptyPreferences(), files.prefs.data.value)
                assertEquals(files.old.absolutePath, styles.getStyleProto().background_image_path)
                assertEquals(listOf(files.old), files.root.listFiles()!!.filter { it.extension == "jpg" })
            }
        }
    }

    @Test fun fullRestoreRecoversBeforeCommitAndNeverUndoesACommit() = fixture {
        open {
            files.style.interrupt = true
            assertTrue(backup.restoreFullSoftwareBackup(full).isFailure)
            assertEquals(listOf("old"), db.courseTableDao().getTableIds())
            assertEquals("new", settings.storedCourseSelection())
            files.style.interrupt = false
            assertFails { personalized.import("old", fileText) } // No replacement of unresolved undo.
        }
        open {
            repeat(2) { journal.recover(files.filesDir) }
            assertNull(settings.storedCourseSelection())
            assertEquals(false, styles.getStyleProto().hide_teacher)
            assertEquals(files.old.absolutePath, styles.getStyleProto().background_image_path)
            backup.restoreFullSoftwareBackup(full).getOrThrow()
        }
        open {
            repeat(2) { journal.recover(files.filesDir) }
            assertEquals(listOf("new"), db.courseTableDao().getTableIds())
            assertEquals("new", settings.storedCourseSelection())
            assertEquals(true, styles.getStyleProto().hide_teacher)
            assertTrue(files.old.exists())
        }
    }

    @Test fun personalizedRestoreKeepsOldWallpaperUntilCommitAndRestoresAbsentKeys() = fixture {
        open {
            files.prefs.interrupt = true
            assertFails { personalized.import("old", fileText) }
            assertTrue(files.old.exists())
            assertNull(settings.getCourseConfigOnce("old"))
            files.prefs.interrupt = false
        }
        open {
            repeat(2) { journal.recover(files.filesDir) }
            assertEquals(emptyPreferences(), files.prefs.data.value)
            assertEquals(files.old.absolutePath, styles.getStyleProto().background_image_path)
            assertEquals(listOf(files.old), files.root.listFiles()!!.filter { it.extension == "jpg" })
            personalized.import("old", fileText)
        }
        open {
            journal.recover(files.filesDir)
            assertEquals(17, settings.getCourseConfigOnce("old")!!.semesterTotalWeeks)
            assertEquals("DARK", settings.storedCourseAppearance().theme)
            assertFalse(files.old.exists())
            assertContentEquals(jpeg, File(requireNotNull(styles.getStyleProto().background_image_path)).readBytes())
        }
    }

    @Test fun corruptJournalFailsClosedWithoutReplacingTheOnlyRecoveryRecord() = fixture {
        open {
            files.style.interrupt = true
            assertTrue(backup.restoreFullSoftwareBackup(full).isFailure)
            files.style.interrupt = false
            db.withWriteTransaction<Unit> {
                usePrepared("UPDATE local_course_import_undo SET digest='broken'") { it.step() }
            }
            assertFails { journal.recover(files.filesDir) }
            assertTrue(backup.restoreFullSoftwareBackup(full).isFailure)
            assertFails { journal.recover(files.filesDir) }
            assertEquals(listOf("old"), db.courseTableDao().getTableIds())
        }
    }
}

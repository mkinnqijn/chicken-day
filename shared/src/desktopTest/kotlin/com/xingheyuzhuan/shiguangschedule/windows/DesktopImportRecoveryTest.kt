package com.xingheyuzhuan.shiguangschedule.windows

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class DesktopImportRecoveryTest {
    private val name = "before-import-12345.chickenday"
    private val manifest = """{"version":1,"records":{},"settings":{},"desktop":{}}""".encodeToByteArray()
    private fun image() = ZipUtils.createZip(mapOf("chickenday.json" to manifest))

    private fun fixture(test: suspend (Path, Path, Path) -> Unit) {
        val root = Files.createTempDirectory("chickenday-recovery-")
        try {
            val archive = Files.createDirectories(root.resolve("backups")).resolve(name)
            runBlocking { test(root, root.resolve("import-pending"), archive) }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test fun missingArchiveKeepsExistingDatabasesReadableAndIntactEvenAfterRepeatedLaunch() = fixture { root, journal, _ ->
        Files.writeString(journal, name)
        val databases = Files.createDirectories(root.resolve("databases"))
        val todo = databases.resolve("todo_database")
        val course = databases.resolve("main_app_database")
        BundledSQLiteDriver().open(todo.toString()).use {
            it.execSQL("CREATE TABLE todo_items(id INTEGER, title TEXT, deletedAt TEXT)")
            it.execSQL("INSERT INTO todo_items VALUES (1, '本地草稿', NULL), (2, '垃圾箱', 'deleted')")
        }
        BundledSQLiteDriver().open(course.toString()).use {
            it.execSQL("CREATE TABLE courses(name TEXT, day INTEGER, startSection INTEGER)")
            it.execSQL("INSERT INTO courses VALUES ('调整后课程', 3, 2)")
        }
        val oldTodos = Files.readAllBytes(todo)
        val oldCourses = Files.readAllBytes(course)
        repeat(2) {
            val recovery = DesktopImportRecovery(root)
            assertFalse(recovery.recover { fail("Missing image must not reach the importer") })
            assertContains(assertNotNull(recovery.warning.value), name)
            assertFailsWith<IllegalStateException> { recovery.checkWritable() }
            assertEquals(listOf("课程 · 调整后课程", "待办 · 本地草稿"), desktopRecoveryPreview(root))
            assertEquals(name, Files.readString(journal))
            assertContentEquals(oldTodos, Files.readAllBytes(todo))
            assertContentEquals(oldCourses, Files.readAllBytes(course))
        }
    }

    @Test fun badZipOrTruncatedCentralDirectoryNeverCallsRestore() = fixture { root, journal, archive ->
        Files.writeString(journal, name)
        for (bytes in listOf("broken".encodeToByteArray(), image().dropLast(15).toByteArray(),
                ZipUtils.createZip(mapOf("wrong.json" to manifest)))) {
            Files.write(archive, bytes)
            val recovery = DesktopImportRecovery(root)
            assertFalse(recovery.recover { fail("Broken image must not reach SQL") })
            assertFalse(recovery.available)
            assertContentEquals(bytes, Files.readAllBytes(archive))
            assertEquals(name, Files.readString(journal))
            assertFalse(Files.exists(root.resolve("databases")))
        }
    }

    @Test fun onlySuccessfulReplayAndRefreshClearMarkerAndAllowRestart() = fixture { root, journal, archive ->
        val recovery = DesktopImportRecovery(root)
        assertTrue(recovery.recover { fail("No journal on normal startup") })
        Files.write(archive, image())
        recovery.begin(archive)
        assertFalse(recovery.recover(required = true) { throw IOException("refresh failed") })
        assertFailsWith<IllegalStateException> { recovery.begin(archive) }
        assertTrue(Files.exists(journal))
        val restart = DesktopImportRecovery(root)
        var calls = 0
        assertTrue(restart.recover {
            assertTrue(Files.exists(journal))
            assertContentEquals(manifest, it.getValue("chickenday.json"))
            calls++
        })
        assertEquals(1, calls)
        assertFalse(Files.exists(journal))
        assertTrue(Files.exists(archive))
        restart.checkWritable()
        assertTrue(restart.recover { fail("Must not replay twice") })
    }

    @Test fun invalidJournalAndInnerCourseFailureLeaveRecoveryBlocked() = fixture { root, journal, _ ->
        Files.writeString(journal, "../outside.chickenday")
        val recovery = DesktopImportRecovery(root)
        assertFalse(recovery.recover { fail("No path outside backups") })
        assertEquals("../outside.chickenday", Files.readString(journal))
        val inner = DesktopImportRecovery(root)
        assertFalse(inner.recoverCourses { throw IOException("database unavailable") })
        assertContains(assertNotNull(inner.warning.value), "课表")
        assertFalse(inner.recover { fail("Outer rollback must not run after inner failure") })
        assertFalse(inner.available)
    }
}

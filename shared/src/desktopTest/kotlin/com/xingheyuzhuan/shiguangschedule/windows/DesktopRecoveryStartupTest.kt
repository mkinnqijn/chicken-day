package com.xingheyuzhuan.shiguangschedule.windows

import com.xingheyuzhuan.shiguangschedule.cloud.DesktopCloudSync
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoStore
import com.xingheyuzhuan.shiguangschedule.initKoin
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

class DesktopRecoveryStartupTest {
    @Test fun missingOrMalformedImageBlocksSyncAndWritesBeforeOpeningTodoDatabase() {
        initKoin()
        val root = Files.createTempDirectory("chickenday-restart-")
        try {
            val file = "before-import-12345.chickenday"
            val archive = Files.createDirectories(root.resolve("backups")).resolve(file)
            val journal = Files.writeString(root.resolve("import-pending"), file)
            val path = root.resolve("todo_database")
            val invalidRecords = """{"version":1,"records":{"unknown/1":{}},"settings":{},"desktop":{}}"""
            for (json in listOf(null, "{", invalidRecords)) {
                if (json != null) Files.write(archive, ZipUtils.createZip(mapOf("chickenday.json" to json.encodeToByteArray())))
                DesktopTodoStore(path.toString()).use { store ->
                    val cloud = DesktopCloudSync(store, DesktopImportRecovery(root))
                    assertContains(assertNotNull(cloud.importRecovery.warning.value), file)
                    cloud.requestSync()
                    runBlocking {
                        assertFalse(cloud.syncNow())
                        assertFailsWith<IllegalStateException> {
                            cloud.exclusive { fail("Writes must be blocked until rollback succeeds") }
                        }
                    }
                    assertFalse(store.snapshot.value.loaded)
                    assertFalse(Files.exists(path))
                    assertEquals(file, Files.readString(journal))
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}

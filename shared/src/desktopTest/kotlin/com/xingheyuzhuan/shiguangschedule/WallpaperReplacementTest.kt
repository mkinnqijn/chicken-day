package com.xingheyuzhuan.shiguangschedule

import com.xingheyuzhuan.shiguangschedule.ui.settings.style.replaceWallpaperFile
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.test.*

class WallpaperReplacementTest {
    @Test fun fileAndReferenceFailuresKeepOldWallpaper() = runBlocking {
        val directory = Files.createTempDirectory("wallpaper-test").toString().toPath()
        val fs = FileSystem.SYSTEM
        val old = directory / "wallpaper_old.jpg"
        try {
            fs.write(old) { writeUtf8("old") }
            var reference = old.toString()
            assertFails { replaceWallpaperFile(fs, directory / "missing", old, byteArrayOf(1)) { reference = it } }
            assertEquals(old.toString(), reference)
            assertFails { replaceWallpaperFile(fs, directory, old, byteArrayOf(2)) { error("settings write") } }
            assertEquals(listOf(old), fs.list(directory))
            assertEquals("old", fs.read(old) { readUtf8() })
            replaceWallpaperFile(fs, directory, old, byteArrayOf(3)) {
                assertTrue(fs.exists(old))
                assertTrue(fs.exists(it.toPath()))
                reference = it
            }
            assertEquals(listOf(reference.toPath()), fs.list(directory))
        } finally {
            fs.deleteRecursively(directory)
        }
    }
}

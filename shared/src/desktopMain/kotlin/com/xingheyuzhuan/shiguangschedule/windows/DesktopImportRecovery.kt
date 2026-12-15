package com.xingheyuzhuan.shiguangschedule.windows

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.ZipFile

internal const val DESKTOP_BACKUP_LIMIT = 128 * 1024 * 1024

/** A failed rollback is sticky for this process. Only a successful restart may reopen writes. */
internal class DesktopImportRecovery(private val root: Path) {
    private val journal = root.resolve("import-pending")
    private val problem = MutableStateFlow<String?>(null)
    val warning = problem.asStateFlow()
    val available get() = problem.value == null

    fun checkWritable() = check(available) { "数据恢复尚未完成，已暂停编辑和同步。" }

    fun recoverCourses(restore: () -> Unit): Boolean = try {
        restore()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        problem.value = "上次课表导入未完成，恢复日志仍保存在课表数据库内。请保留应用数据，确认磁盘可写且空间充足后重启重试。"
        false
    }

    suspend fun checkTodoDatabase(open: suspend () -> Unit): Boolean {
        if (!available) return false
        return try {
            open()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            problem.value = "待办数据库无法打开，已暂停编辑和同步。请保留应用数据，排查后重启。\n" +
                error.message.orEmpty()
            false
        }
    }

    fun begin(archive: Path) {
        checkWritable()
        check(Files.notExists(journal, NOFOLLOW_LINKS)) { "上次导入尚未恢复，不能覆盖恢复记录。" }
        // Never commit an import if its rollback image cannot be read back within the limits.
        checkedEntries(archive)
        atomicWrite(journal) { Files.writeString(it, archive.fileName.toString()) }
    }

    fun finish() = Files.delete(journal)

    /** Called inside the cloud mutex, or before any workers have been started. */
    suspend fun recover(required: Boolean = false, restore: suspend (Map<String, ByteArray>) -> Unit): Boolean {
        if (!available) return false
        var reason = "导入恢复记录不可读。请保留 import-pending 和 backups 目录，检查目录权限和磁盘空间后重启。"
        return try {
            if (!required && Files.notExists(journal, NOFOLLOW_LINKS)) return true
            require(Files.isRegularFile(journal, NOFOLLOW_LINKS) && Files.size(journal) in 1L..128L)
            val name = Files.readString(journal)
            require(name.matches(Regex("before-import-[0-9]+[.]chickenday")))
            reason = "上次导入中断，无法恢复 backups/$name。请保留 import-pending，找回该原始备份或修复文件访问权限后重启。"
            restore(checkedEntries(root.resolve("backups").resolve(name)))
            finish()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            problem.value = reason
            false
        }
    }

    private fun checkedEntries(archive: Path): Map<String, ByteArray> {
        require(Files.isRegularFile(archive, NOFOLLOW_LINKS) && Files.size(archive) in 1L..DESKTOP_BACKUP_LIMIT.toLong())
        // ZipInputStream can accept an archive truncated just after the manifest. The native
        // rollback image must also have its central directory and pass every entry's CRC.
        return ZipFile(archive.toFile()).use { zip ->
            require(zip.size() in 1..500)
            var remaining = DESKTOP_BACKUP_LIMIT
            val entries = mutableMapOf<String, ByteArray>()
            for (entry in zip.entries().asSequence()) {
                require(!entry.isDirectory && entry.name !in entries && entry.size in 0L..remaining.toLong())
                val data = zip.getInputStream(entry).use { it.readNBytes(entry.size.toInt() + 1) }
                require(data.size.toLong() == entry.size && CRC32().apply { update(data) }.value == entry.crc)
                remaining -= data.size
                entries[entry.name] = data
            }
            require("chickenday.json" in entries)
            entries
        }
    }
}

/** Do not open the normal stores here: they migrate databases and materialize recurring tasks. */
internal fun desktopRecoveryPreview(root: Path): List<String> {
    fun read(file: String, query: String, kind: String): List<String> {
        val path = root.resolve("databases").resolve(file)
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return listOf("$kind：未找到数据库")
        return try {
            BundledSQLiteDriver().open(path.toString(), SQLITE_OPEN_READONLY).use { db ->
                db.prepare(query).use { rows ->
                    buildList {
                        while (rows.step()) add("$kind · ${rows.getText(0)}")
                        if (isEmpty()) add("$kind：暂无记录")
                    }
                }
            }
        } catch (_: Exception) {
            listOf("$kind：暂时无法读取")
        }
    }
    return read("main_app_database", "SELECT name FROM courses ORDER BY day, startSection LIMIT 30", "课程") +
        read("todo_database", "SELECT title FROM todo_items WHERE deletedAt IS NULL ORDER BY id DESC LIMIT 30", "待办")
}

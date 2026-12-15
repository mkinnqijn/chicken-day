package com.xingheyuzhuan.shiguangschedule.cloud

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nevoit.cresto.data.todo.TodoDatabase
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.todo.reminder.TodoReminderChange
import com.nevoit.cresto.data.todo.reminder.todoReminderChanges
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.repository.BackupModule
import com.xingheyuzhuan.shiguangschedule.data.repository.BackupRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.SCHEDULE_STYLE_DATASTORE_FILE_NAME
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.FilterOutputStream
import java.security.KeyStore
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class TodoRoomSql(
    private val room: TodoDatabase,
    private val remindersCommitted: suspend (List<TodoReminderChange>) -> Unit = {}
) : SyncSql {
    override suspend fun <T> transaction(block: suspend (SyncSqlConnection) -> T): T = room.withTransaction {
        block(Access(room.openHelper.writableDatabase))
    }

    override suspend fun <T> writeTransaction(block: suspend (SyncSqlConnection) -> T): T {
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) {
            val dao = room.todoDao()
            val (result, reminderChanges) = transaction { db ->
                val before = dao.getReminderTodosSnapshot()
                val result = block(db)
                result to todoReminderChanges(before, dao.getReminderTodosSnapshot())
            }
            // AlarmManager is external to Room. A rollback calls nothing; coroutine
            // teardown after a commit must not discard that commit's alarm changes.
            if (reminderChanges.isNotEmpty()) remindersCommitted(reminderChanges)
            result
        }
    }

    private class Access(private val db: SupportSQLiteDatabase) : SyncSqlConnection {
        override suspend fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> =
            db.query(SimpleSQLiteQuery(sql, args.toTypedArray())).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.columnNames.withIndex().associate { (index, name) ->
                        name to when (cursor.getType(index)) {
                            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                            Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                            Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(index)
                            else -> null
                        }
                    })
                }
            }

        override suspend fun execute(sql: String, args: List<Any?>) = db.execSQL(sql, args.toTypedArray())
    }
}

internal class AndroidCloudVault(private val root: File) : CloudSessionVault, LocalAccountBinding {
    private val file = AtomicFile(File(root, "session.bin"))
    private val owner = File(root, "library-owner").toOkioPath()

    override suspend fun read(): CloudSession? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        require(bytes.size > 28 && bytes[0] == 1.toByte())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(1, 13)))
        return Json.decodeFromString(cipher.doFinal(bytes, 13, bytes.size - 13).decodeToString())
    }

    override suspend fun write(session: CloudSession?) {
        if (session == null) {
            file.delete()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val bytes = byteArrayOf(1) + cipher.iv + cipher.doFinal(Json.encodeToString(session).encodeToByteArray())
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    override suspend fun bind(userId: String): Boolean {
        val fs = FileSystem.SYSTEM
        if (fs.exists(owner)) return fs.read(owner) { readUtf8() } == userId
        fs.writeAtomically(owner, userId.encodeToByteArray())
        return true
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "chicken-day-cloud-session"
        return (keyStore.getKey(alias, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
    }
}

internal class AndroidSyncBackup(private val context: Context, private val storage: AppStorage,
                                 private val backup: BackupRepository, private val todos: TodoRepository,
                                 private val root: File) {
    val archive = File(root, "chicken-day-before-cloud.zip")

    suspend fun create() {
        if (archive.isFile && archive.length() > 0) return
        check(root.isDirectory || root.mkdirs())
        val coursePackage = requireNotNull(backup.createFullSoftwareBackup(BackupModule.entries))
        val settings = coursePackage.payloadMap.mapKeys { "${it.key}.cbor" } +
            ("meta.json" to Json.encodeToString(coursePackage.meta).encodeToByteArray())
        val courseZip = ZipUtils.createZip(settings)
        check(courseZip.isNotEmpty())
        val todosJson = todos.exportToJson()
        val snapshots = listOf("main_app_database", "todo_database").mapNotNull { name ->
            val original = File(if (name == "todo_database") context.getDatabasePath(name).path else storage.getDatabasePath(name))
            if (!original.isFile) return@mapNotNull null
            val copy = File(root, "$name.snapshot")
            if (copy.exists()) check(copy.delete())
            SQLiteDatabase.openDatabase(original.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("VACUUM INTO ?", arrayOf(copy.absolutePath))
            }
            SQLiteDatabase.openDatabase(copy.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0) == "ok")
                }
            }
            copy to "exact/$name"
        }
        val outputFile = AtomicFile(archive)
        val output = outputFile.startWrite()
        try {
            val stream = object : FilterOutputStream(output) {
                override fun close() = flush()
                override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
            }
            ZipOutputStream(stream).use { zip ->
                zip.entry("courses.zip") { zip.write(courseZip) }
                zip.entry("todos.json") { zip.write(todosJson.encodeToByteArray()) }
                for ((file, name) in snapshots) zip.entry(name) { file.inputStream().use { it.copyTo(zip) } }
                val supportFiles = listOf(SCHEDULE_STYLE_DATASTORE_FILE_NAME, "datastore/app_settings.preferences_pb")
                val appFiles = context.filesDir
                for (name in supportFiles) {
                    val file = File(appFiles, name)
                    if (file.isFile) zip.entry("exact/files/$name") { file.inputStream().use { it.copyTo(zip) } }
                }
                for (file in appFiles.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("wallpaper_") }) {
                    zip.entry("exact/files/${file.name}") { file.inputStream().use { it.copyTo(zip) } }
                }
            }
            output.fd.sync()
            outputFile.finishWrite(output)
        } catch (e: Exception) {
            outputFile.failWrite(output)
            throw e
        } finally {
            snapshots.forEach { it.first.delete() }
        }
    }

    private inline fun ZipOutputStream.entry(name: String, write: () -> Unit) {
        putNextEntry(ZipEntry(name))
        write()
        closeEntry()
    }
}

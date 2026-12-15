package com.xingheyuzhuan.shiguangschedule.windows

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport
import com.xingheyuzhuan.shiguangschedule.data.repository.*
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okio.ByteString.Companion.toByteString
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.zip.ZipInputStream

private val portableOptions = setOf("close.tray","widget.top","widget.overdue","widget.limit","language","calendar.auto",
    "chicken-agenda.sort","chicken-agenda.descending","chicken-agenda.mark-today","chicken-agenda.mark-overdue",
    "chicken-agenda.completion-sound","recognition.url","recognition.text","recognition.image","home.tab",
    "widget.mode","bounds.main","bounds.widget","max.main","max.widget") + Hotkeys.defaults.keys.map { "key.$it" }

internal object DesktopBackup {
    private val koin get() = KoinPlatform.getKoin()
    private val prefs get() = koin.get<DataStore<Preferences>>(named("AppSettings"))
    private const val limit = DESKTOP_BACKUP_LIMIT
    fun readZip(bytes: ByteArray, maxBytes:Int = limit): Map<String,ByteArray> {
        require(bytes.size<=limit && maxBytes in 1..limit)
        var remaining=maxBytes
        return buildMap {
            ZipInputStream(bytes.inputStream()).use { zip ->
                while(true) {
                    val entry=zip.nextEntry ?: break
                    if(entry.isDirectory) continue
                    require(size<500 && !containsKey(entry.name)) { "备份包含重复或过多条目" }
                    val content=zip.readNBytes(remaining+1)
                    remaining-=content.size
                    require(remaining>=0) { "备份展开后过大" }
                    put(entry.name,content)
                }
            }
        }
    }
    private fun packPrefs(settings: Preferences): JsonObject = buildJsonObject {
        for((key,value) in settings.asMap()) {
            val encoded = when(value) {
                is Boolean -> JsonPrimitive(value)
                is Int -> JsonPrimitive(value)
                is Long -> JsonPrimitive(value)
                is Float -> JsonPrimitive(value)
                is Double -> JsonPrimitive(value)
                is ByteArray -> JsonPrimitive(java.util.Base64.getEncoder().encodeToString(value))
                is String -> JsonPrimitive(value)
                is Set<*> -> JsonArray(value.filterIsInstance<String>().map(::JsonPrimitive))
                else -> continue
            }
            val type = when(value) { is Boolean->"b";is Int->"i";is Long->"l";is Float->"f";is Double->"d";is ByteArray->"bytes";is Set<*>->"ss";else->"s" }
            put(key.name,JsonArray(listOf(JsonPrimitive(type),encoded)))
        }
    }
    private fun decodePrefs(data: JsonObject) = mutablePreferencesOf().apply {
        val out = this
        for((name, raw) in data) {
            val pair=raw.jsonArray
            require(pair.size==2 && name.length in 1..150)
            val v=pair[1]
            when(pair[0].jsonPrimitive.content) {
                "b"->out[booleanPreferencesKey(name)]=v.jsonPrimitive.boolean
                "i"->out[intPreferencesKey(name)]=v.jsonPrimitive.int
                "l"->out[longPreferencesKey(name)]=v.jsonPrimitive.long
                "f"->out[floatPreferencesKey(name)]=v.jsonPrimitive.float
                "d"->out[doublePreferencesKey(name)]=v.jsonPrimitive.double
                "bytes"->out[byteArrayPreferencesKey(name)]=java.util.Base64.getDecoder().decode(v.jsonPrimitive.content)
                "s"->out[stringPreferencesKey(name)]=v.jsonPrimitive.content
                "ss"->out[stringSetPreferencesKey(name)]=v.jsonArray.map {it.jsonPrimitive.content}.toSet()
                else->error("未知偏好类型")
            }
        }
    }
    private suspend fun capture(cloud:DesktopCloudSync): ByteArray {
        val snapshot=cloud.library.snapshot()
        val manifest=buildJsonObject {
            put("version",1);put("records",JsonObject(snapshot));put("settings",packPrefs(prefs.data.first()))
            put("desktop",buildJsonObject {
                for(key in portableOptions) { WindowsPrefs.value(key)?.let { put(key,it) } }
            })
        }
        val files=mutableMapOf("chickenday.json" to manifest.toString().encodeToByteArray())
        val root=koin.get<AppStorage>().filesDir.toFile().toPath().resolve("cloud-v1/media")
        for((key,row) in snapshot) if(key.startsWith("wallpaper/")) {
            val hash=row.getValue("sha256").jsonPrimitive.content
            require(hash.matches(Regex("[0-9a-f]{64}")))
            files["media/$hash"]=Files.readAllBytes(root.resolve(hash))
        }
        return ZipUtils.createZip(files)
    }
    suspend fun export(cloud:DesktopCloudSync,file:File) = cloud.exclusive {
        val bytes=capture(cloud)
        atomicWrite(file.toPath().toAbsolutePath()){ Files.write(it,bytes) }
    }
    suspend fun import(cloud:DesktopCloudSync,file:File):String = cloud.exclusive {
        require(file.length() in 1..limit.toLong()) { "文件为空或超过大小限制" }
        val bytes=file.readBytes()
        val zip=if(bytes.take(2)==listOf(80.toByte(),75.toByte())) readZip(bytes) else emptyMap()
        val json=if(zip.isEmpty()) syncJson.parseToJsonElement(bytes.decodeToString()).jsonObject else null
        require("chickenday.json" in zip || "meta.json" in zip || "courses.zip" in zip || json?.let {"todos" in it || "courses" in it || "config" in it}==true) { "无法识别的备份" }
        val recovery=Files.createDirectories(dataRoot.resolve("backups")).resolve("before-import-${Instant.now().toEpochMilli()}.chickenday")
        val previous=capture(cloud)
        atomicWrite(recovery){Files.write(it,previous)}
        cloud.importRecovery.begin(recovery)
        try {
            val message=when {
                "chickenday.json" in zip -> restoreLibrary(cloud,zip)
                "courses.zip" in zip -> {
                    restoreCourseZip(readZip(zip.getValue("courses.zip")))
                    cloud.agendaBackup.restore(zip.getValue("todos.json"))
                    "已恢复课程和待办"
                }
                "meta.json" in zip -> {restoreCourseZip(zip);"已恢复课程备份"}
                json?.containsKey("todos")==true -> "已导入 ${cloud.agendaBackup.restore(bytes)} 项待办"
                else -> {
                    val id=koin.get<AppSettingsRepository>().getAppSettingsOnce().currentCourseTableId
                    require(id.isNotBlank()){"请先在课表管理中创建课表"}
                    val text=bytes.decodeToString()
                    if(json?.containsKey("personalization")==true) koin.get<PersonalizedCourseTransferRepository>().import(id,text)
                    else koin.get<CourseConversionRepository>().importCourseTableFromJson(id,CourseImportExport.json.decodeFromString(text))
                    "已导入当前课表"
                }
            }
            cloud.library.refreshAfterMerge()
            cloud.importRecovery.finish()
            cloud.requestSync()
            cloud.agendaCalendarWarning.value?.let { "$message。$it" } ?: message
        } catch (failure: Exception) {
            // Cancellation of the import dialog must not release the mutex midway through rollback.
            withContext(NonCancellable) { recoverInterrupted(cloud, required = true) }
            throw failure
        }
    }

    /** Recover the durable pre-import image before the sync worker or any window can write. */
    suspend fun recoverInterrupted(cloud: DesktopCloudSync, required: Boolean = false): Boolean =
        cloud.importRecovery.recover(required) { zip ->
            restoreLibrary(cloud, zip, exact = true)
            cloud.library.refreshAfterMerge()
        }

    // Exact restore removes absent rows. Reject unknown/mismatched identities before either
    // database is opened, rather than treating an unsupported record set as an empty backup.
    private fun validateRollback(records: Map<String, JsonObject>) {
        val tables = allSyncTables.associateBy { it.name }
        for ((key, body) in records) {
            val kind = key.substringBefore('/')
            val id = when (kind) {
                "course_preference" -> {
                    body.getValue("value")
                    syncUuid(kind, body.getValue("name").jsonPrimitive.content)
                }
                "course_style" -> {
                    body.getValue("wire_v1").jsonPrimitive
                    syncUuid(kind, "main")
                }
                "wallpaper" -> syncUuid(kind, "course")
                else -> {
                    val table = tables.getValue(kind)
                    require(body.keys == table.columns.toSet() && body.values.all { it is JsonPrimitive })
                    syncUuid(kind, *table.primaryKey.map { body.getValue(it).jsonPrimitive.content }.toTypedArray())
                }
            }
            require(key == RecordKey(kind, id).encoded)
        }
    }

    private suspend fun restoreLibrary(cloud:DesktopCloudSync,zip:Map<String,ByteArray>,exact:Boolean=false):String {
        val manifest=syncJson.parseToJsonElement(zip.getValue("chickenday.json").decodeToString()).jsonObject
        require(manifest["version"]?.jsonPrimitive?.int==1) { "不支持此备份版本" }
        val incoming=manifest.getValue("records").jsonObject.mapValues {it.value.jsonObject}
        // A malformed settings block or missing media must not be discovered after applying SQL.
        val settings = decodePrefs(manifest.getValue("settings").jsonObject)
        val desktop = manifest.getValue("desktop").jsonObject.filterKeys { it in portableOptions }
            .mapValues { it.value.jsonPrimitive.content }
        if (exact) validateRollback(incoming)
        else for ((key, body) in incoming) {
            validateDesktopBackupDates(key.substringBefore('/')) { column ->
                body[column]?.jsonPrimitive?.contentOrNull
            }
        }
        val media=koin.get<AppStorage>().filesDir.toFile().toPath().resolve("cloud-v1/media")
        for((key,body) in incoming) if(key.startsWith("wallpaper/")) {
            val hash=body.getValue("sha256").jsonPrimitive.content
            val bytes=zip.getValue("media/$hash")
            require(bytes.toByteString().sha256().hex()==hash) {"壁纸校验失败"}
            Files.createDirectories(media);atomicWrite(media.resolve(hash)){Files.write(it,bytes)}
        }
        val old=cloud.library.snapshot()
        val changed: Map<String,JsonObject?> = incoming.filter { (k,v)->old[k]!=v } +
            (if (exact) (old.keys-incoming.keys).associateWith { null } else emptyMap())
        cloud.library.apply(old,changed)
        prefs.edit { current ->
            if (exact) current.clear()
            current += settings
        }
        if (exact) (portableOptions - desktop.keys).forEach(WindowsPrefs::remove)
        desktop.forEach { (k,v)->WindowsPrefs.put(k,v) }
        cloud.agendaPreferences.reload()
        return "已恢复 ${changed.size} 条变更"
    }
    private suspend fun restoreCourseZip(files:Map<String,ByteArray>) {
        val meta=syncJson.decodeFromString<BackupMeta>(files.getValue("meta.json").decodeToString())
        val values=meta.modules.associate { it.key to files.getValue(it.key+".cbor") }
        koin.get<BackupRepository>().restoreFullSoftwareBackup(AppBackupPackage(meta,values)).getOrThrow()
    }
}

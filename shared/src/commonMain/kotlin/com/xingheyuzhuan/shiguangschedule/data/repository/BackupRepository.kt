package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.room3.withWriteTransaction
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTable
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableDao
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.CourseTableImportModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.ImportCourseJsonModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.SingleTablePack
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport.TotalAppBackupEnvelope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.backup_err_empty
import shiguangschedule.shared.generated.resources.backup_err_version_too_new
import kotlin.time.Clock

/**
 * 模块化备份定义
 */
enum class BackupModule(val key: String) {
    COURSE("course"),
    STYLE("style")
}

/**
 * 各模块的物理隔离载体
 */
data class AppBackupPackage(
    val meta: BackupMeta,
    val payloadMap: Map<String, ByteArray>
)

@Serializable
data class BackupMeta(
    val backupTimestamp: Long,
    val appVersionCode: Int,
    val appVersionName: String,
    val modules: List<ModuleInfo>,
    val generation: String? = null
)

@Serializable
data class ModuleInfo(
    val key: String,
    val schemaVersion: Int
)

/**
 * 备份与恢复的中央总仓库（KMP 共享层）
 * 职责：调度各业务模块的原子化备份与恢复，确保全软件数据的一致性与扩展性。
 */
@Single
class BackupRepository(
    private val database: MainAppDatabase,
    @Named("AppVersionCode") private val appVersionCode: Int,
    @Named("AppVersionName") private val appVersionName: String,
    private val courseTableDao: CourseTableDao,
    private val courseTableRepository: CourseTableRepository,
    private val courseConversionRepository: CourseConversionRepository,
    private val appSettingsRepository: AppSettingsRepository,
    private val styleSettingsRepository: StyleSettingsRepository
) {

    /**
     * 构建全软件多模块统一内存备份包
     */
    suspend fun createFullSoftwareBackup(modules: List<BackupModule>): AppBackupPackage? = withContext(Dispatchers.IO) {
        try {
            val payloadMap = mutableMapOf<String, ByteArray>()
            val moduleInfos = mutableListOf<ModuleInfo>()

            modules.forEach { module ->
                when (module) {
                    BackupModule.COURSE -> {
                        exportAllCourseTablesCbor()?.let {
                            payloadMap[module.key] = it
                            moduleInfos.add(ModuleInfo(module.key, CourseImportExport.COURSE_SCHEMA_VERSION))
                        }
                    }
                    BackupModule.STYLE -> {
                        exportAppStyleBytes()?.let {
                            payloadMap[module.key] = it
                            moduleInfos.add(ModuleInfo(module.key, StyleSettingsRepository.STYLE_SCHEMA_VERSION))
                        }
                    }
                }
            }

            if (payloadMap.isEmpty() || modules.any { it.key !in payloadMap }) return@withContext null

            AppBackupPackage(
                meta = BackupMeta(
                    backupTimestamp = Clock.System.now().toEpochMilliseconds(),
                    appVersionCode = appVersionCode,
                    appVersionName = appVersionName,
                    modules = moduleInfos
                ),
                payloadMap = payloadMap
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 原子化分发恢复网关
     */
    suspend fun restoreFullSoftwareBackup(backupPackage: AppBackupPackage): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            backupPackage.meta.modules.forEach { info ->
                require(info.key in backupPackage.payloadMap) { "Missing backup module: ${info.key}" }
                when (info.key) {
                    BackupModule.COURSE.key -> {
                        if (info.schemaVersion > CourseImportExport.COURSE_SCHEMA_VERSION) {
                            return@withContext Result.failure(IllegalStateException(getString(Res.string.backup_err_version_too_new)))
                        }
                    }
                    BackupModule.STYLE.key -> {
                        if (info.schemaVersion > StyleSettingsRepository.STYLE_SCHEMA_VERSION) {
                            return@withContext Result.failure(IllegalStateException(getString(Res.string.backup_err_version_too_new)))
                        }
                    }
                }
            }
            val keys = backupPackage.meta.modules.map { it.key }
            require(keys.all { key -> BackupModule.entries.any { it.key == key } }) { "Unknown backup module" }
            require(keys.isNotEmpty() && keys.distinct().size == keys.size) { "Invalid backup manifest" }
            val courses = if (BackupModule.COURSE.key in keys)
                decodeCourses(backupPackage.payloadMap.getValue(BackupModule.COURSE.key)) else null
            val style = if (BackupModule.STYLE.key in keys)
                decodeStyle(backupPackage.payloadMap.getValue(BackupModule.STYLE.key)) else null
            val previousSelection = if (courses != null) appSettingsRepository.storedCourseSelection() else null
            val previousStyle = if (style != null) styleSettingsRepository.exportRawStyleBytes() else null
            var selectionWritten = false
            var styleWritten = false
            try {
                database.withWriteTransaction<Unit> {
                    if (courses != null) {
                        replaceCourseTables(courses)
                        val selected = courses.allTables.firstOrNull { it.tableId == courses.currentCourseTableId }
                            ?: courses.allTables.first()
                        appSettingsRepository.setStoredCourseSelection(selected.tableId)
                        selectionWritten = true
                    }
                    if (style != null) {
                        styleSettingsRepository.restoreRawStyleBytes(style).getOrThrow()
                        styleWritten = true
                    }
                }
            } catch (failure: Exception) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    if (styleWritten && previousStyle != null)
                        styleSettingsRepository.restoreRawStyleBytes(previousStyle).exceptionOrNull()?.let(failure::addSuppressed)
                    if (selectionWritten)
                        runCatching { appSettingsRepository.setStoredCourseSelection(previousSelection) }
                            .exceptionOrNull()?.let(failure::addSuppressed)
                }
                throw failure
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // 1. 课表核心业务通道

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun exportAllCourseTablesCbor(): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val allTablesFromDb = courseTableRepository.getAllCourseTables().first()
            if (allTablesFromDb.isEmpty()) return@withContext null
            val appSettings = appSettingsRepository.getAppSettingsOnce()

            val tablePacks = allTablesFromDb.map { table ->
                val exportModel = courseConversionRepository.exportCourseTableToJson(table.id, includeDependencies = false)
                    ?: return@withContext null
                SingleTablePack(table.id, table.name, table.createdAt, exportModel)
            }

            val envelope = TotalAppBackupEnvelope(
                backupTimestamp = Clock.System.now().toEpochMilliseconds(),
                appVersionCode = CourseImportExport.COURSE_SCHEMA_VERSION,
                currentCourseTableId = appSettings.currentCourseTableId,
                allTables = tablePacks,
                scheduleLibrary = database.exportScheduleLibrary(
                    tablePacks.mapNotNull { it.tableData.schedule }, tablePacks.map { it.tableId }.toSet()
                )
            )

            CourseImportExport.cbor.encodeToByteArray(TotalAppBackupEnvelope.serializer(), envelope)
        } catch (e: Exception) {
            null
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun decodeCourses(bytes: ByteArray): TotalAppBackupEnvelope {
        require(bytes.isNotEmpty()) { getString(Res.string.backup_err_empty) }
        val envelope = CourseImportExport.cbor.decodeFromByteArray(TotalAppBackupEnvelope.serializer(), bytes)
        require(envelope.appVersionCode <= CourseImportExport.COURSE_SCHEMA_VERSION) { getString(Res.string.backup_err_version_too_new) }
        require(envelope.allTables.isNotEmpty()) { getString(Res.string.backup_err_empty) }
        val ids = mutableSetOf<String>()
        val courseIds = mutableSetOf<String>()
        for (pack in envelope.allTables) {
            require(ids.add(pack.tableId)) { "Duplicate table ID: ${pack.tableId}" }
            for (course in pack.tableData.courses) require(courseIds.add(course.id)) { "Duplicate course ID: ${course.id}" }
        }
        return envelope
    }

    private suspend fun replaceCourseTables(envelope: TotalAppBackupEnvelope) {
        val previousIds = courseTableDao.getTableIds()
        courseTableDao.deleteAll()

        envelope.allTables.forEach { pack ->
            courseTableDao.insert(CourseTable(pack.tableId, pack.tableName, pack.createdAt))
            val importModel = CourseTableImportModel(
                courses = pack.tableData.courses.map {
                    ImportCourseJsonModel(it.id, it.name, it.teacher, it.position, it.day, it.startSection, it.endSection, it.weeks, it.isCustomTime, it.customStartTime, it.customEndTime, it.color, it.remark, widgetShortName = it.widgetShortName)
                },
                timeSlots = pack.tableData.timeSlots,
                config = pack.tableData.config,
                schedule = pack.tableData.schedule
            )
            courseConversionRepository.importCourseTable(pack.tableId, importModel, fullRestore = true)
        }
        val bindings = envelope.allTables.mapNotNull { pack ->
            pack.tableData.schedule?.let { pack.tableId to it }
        }.toMap()
        database.restoreSchedules(
            bindings, envelope.scheduleLibrary ?: CourseImportExport.ScheduleLibrary(),
            envelope.allTables.map { it.tableId }.toSet(), courseConversionRepository::validateTimeSlotsOrThrow
        )
        previousIds.forEach { courseTableDao.deleteUnusedExclusiveTimeTable(it) }
    }

    // 2. 个性化样式核心业务通道

    /**
     * 导出样式独立通道
     */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun exportAppStyleBytes(): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val rawProtoBytes = styleSettingsRepository.exportRawStyleBytes()
            val envelope = StyleBackupEnvelope(
                backupTimestamp = Clock.System.now().toEpochMilliseconds(),
                appVersionCode = StyleSettingsRepository.STYLE_SCHEMA_VERSION,
                styleProtoBytes = rawProtoBytes
            )
            CourseImportExport.cbor.encodeToByteArray(StyleBackupEnvelope.serializer(), envelope)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 样式恢复独立通道
     */
    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun decodeStyle(bytes: ByteArray): ByteArray {
        require(bytes.isNotEmpty()) { getString(Res.string.backup_err_empty) }
        val envelope = CourseImportExport.cbor.decodeFromByteArray(StyleBackupEnvelope.serializer(), bytes)
        require(envelope.appVersionCode <= StyleSettingsRepository.STYLE_SCHEMA_VERSION) { getString(Res.string.backup_err_version_too_new) }
        return envelope.styleProtoBytes
    }
}

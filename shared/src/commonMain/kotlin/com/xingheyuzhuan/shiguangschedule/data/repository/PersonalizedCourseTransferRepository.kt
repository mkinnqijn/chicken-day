package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.room3.withWriteTransaction
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.AppThemeMode
import com.xingheyuzhuan.shiguangschedule.data.model.CourseAppearance
import com.xingheyuzhuan.shiguangschedule.data.model.CoursePersonalization
import com.xingheyuzhuan.shiguangschedule.data.model.PersonalizedCourseFile
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.koin.core.annotation.Single
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Single
class PersonalizedCourseTransferRepository(
    private val database: MainAppDatabase,
    private val courseConversionRepository: CourseConversionRepository,
    private val appSettingsRepository: AppSettingsRepository,
    private val styleSettingsRepository: StyleSettingsRepository,
    private val appStorage: AppStorage
) {
    private val transfer = Mutex()
    private val files = FileSystem.SYSTEM

    suspend fun export(tableId: String): String? = withContext(Dispatchers.IO) {
        transfer.withLock {
            val table = courseConversionRepository.exportCourseTableToJson(tableId) ?: return@withLock null
            val config = appSettingsRepository.getCourseConfigOnce(tableId)
            val appearance = CourseAppearance.fromSettings(appSettingsRepository.getAppSettingsOnce())
            val style = styleSettingsRepository.getStyleProto()
            val wallpaper = style.background_image_path.orEmpty().takeIf(String::isNotBlank)?.let { path ->
                files.read(path.toPath()) { readByteArray() }.also(::requireWallpaper).toByteString().base64()
            }
            PersonalizedCourseFile.encode(
                table,
                CoursePersonalization(
                    version = PersonalizedCourseFile.VERSION,
                    appearance = appearance,
                    showWeekends = config?.showWeekends ?: false,
                    style = ScheduleGridStyleProto.ADAPTER.encode(style.copy(background_image_path = ""))
                        .toByteString().base64(),
                    wallpaper = wallpaper
                )
            )
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    suspend fun import(tableId: String, text: String): Unit = withContext(Dispatchers.IO) {
        transfer.withLock {
            val (table, bundle) = PersonalizedCourseFile.decode(text)
            require(table.config != null)
            require(AppThemeMode.fromString(bundle.appearance.themeMode) != null)
            val style = ScheduleGridStyleProto.ADAPTER.decode(requireNotNull(bundle.style.decodeBase64()))
            val wallpaper = bundle.wallpaper?.let { encoded ->
                requireNotNull(encoded.decodeBase64()).toByteArray().also(::requireWallpaper)
            }
            val oldStyle = styleSettingsRepository.getStyleProto()
            val oldAppearance = CourseAppearance.fromSettings(appSettingsRepository.getAppSettingsOnce())
            val newWallpaper = wallpaper?.let { appStorage.filesDir / "wallpaper_${Uuid.random()}.jpg" }
            currentCoroutineContext().ensureActive()

            // Finish the write or its rollback even if the user leaves the import screen.
            withContext<Unit>(NonCancellable) {
                var appStyleAttempted = false
                var appAppearanceAttempted = false
                try {
                    if (newWallpaper != null) {
                        files.write(newWallpaper, mustCreate = true) { write(requireNotNull(wallpaper)) }
                    }
                    database.withWriteTransaction<Unit> {
                        require(database.courseTableDao().getCourseTableById(tableId) != null)
                        courseConversionRepository.importCourseTable(tableId, table, bundle.showWeekends)
                        appStyleAttempted = true
                        styleSettingsRepository.applyCourseStyle(style.copy(background_image_path = newWallpaper?.toString().orEmpty()))
                        appAppearanceAttempted = true
                        appSettingsRepository.applyCourseAppearance(bundle.appearance)
                    }
                } catch (error: Exception) {
                    if (appAppearanceAttempted) {
                        runCatching { appSettingsRepository.applyCourseAppearance(oldAppearance) }
                            .exceptionOrNull()?.let(error::addSuppressed)
                    }
                    val restoredStyle = runCatching {
                        if (appStyleAttempted) styleSettingsRepository.applyCourseStyle(oldStyle)
                    }
                    restoredStyle.exceptionOrNull()?.let(error::addSuppressed)
                    if (restoredStyle.isSuccess && newWallpaper != null) {
                        runCatching { files.delete(newWallpaper) }
                            .exceptionOrNull()?.let(error::addSuppressed)
                    }
                    throw error
                }

                oldStyle.background_image_path.orEmpty().takeIf(String::isNotBlank)?.toPath()?.let { path ->
                    if (path.parent == appStorage.filesDir && path.name.startsWith("wallpaper_")) {
                        runCatching { files.delete(path) }
                    }
                }
            }
        }
    }

    private fun requireWallpaper(bytes: ByteArray) {
        require(bytes.size >= 4 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
            bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte())
    }
}

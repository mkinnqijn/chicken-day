package com.xingheyuzhuan.shiguangschedule.data.repository

import com.xingheyuzhuan.shiguangschedule.cloud.MAX_WALLPAPER_BYTES
import com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.AppThemeMode
import com.xingheyuzhuan.shiguangschedule.data.model.CourseAppearance
import com.xingheyuzhuan.shiguangschedule.data.model.CoursePersonalization
import com.xingheyuzhuan.shiguangschedule.data.model.PersonalizedCourseFile
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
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
                val wallpaperPath = path.toPath()
                if (!files.exists(wallpaperPath)) return@let null
                runCatching {
                    files.read(wallpaperPath) { readByteArray() }.also(::requireWallpaper).toByteString().base64()
                }.getOrNull()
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
                val maxBase64Length = ((MAX_WALLPAPER_BYTES + 2) / 3) * 4 + 4
                require(encoded.length <= maxBase64Length) { "Wallpaper exceeds size limit" }
                requireNotNull(encoded.decodeBase64()).toByteArray().also(::requireWallpaper)
            }
            val newWallpaper = wallpaper?.let { appStorage.filesDir / "wallpaper_${Uuid.random()}.jpg" }
            CourseImportJournal(database, appSettingsRepository, styleSettingsRepository).write(
                selection = false, style = true, personalized = true,
                filesDir = appStorage.filesDir, newWallpaper = newWallpaper
            ) {
                require(database.courseTableDao().getCourseTableById(tableId) != null)
                courseConversionRepository.importCourseTable(tableId, table, bundle.showWeekends)
                if (newWallpaper != null) {
                    val bytes = requireNotNull(wallpaper)
                    // Okio's FileHandle isn't a Kotlin AutoCloseable on Native.
                    val handle = files.openReadWrite(newWallpaper, mustCreate = true)
                    try {
                        handle.write(0, bytes, 0, bytes.size)
                        handle.flush()
                    } finally {
                        handle.close()
                    }
                }
                styleSettingsRepository.applyCourseStyle(style.copy(background_image_path = newWallpaper?.toString().orEmpty()))
                appSettingsRepository.applyCourseAppearance(bundle.appearance)
            }
        }
    }

    private fun requireWallpaper(bytes: ByteArray) {
        require(bytes.size in 4..MAX_WALLPAPER_BYTES && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
            bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte())
    }
}

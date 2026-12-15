package com.xingheyuzhuan.shiguangschedule.service

import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.WidgetRepository
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.koin.core.annotation.Single
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import kotlin.time.Clock

internal const val IOS_WIDGET_SNAPSHOT_UPDATED = "IosWidgetSnapshotUpdated"

@Single
internal class IosWidgetSnapshotExporter(
    private val widgetRepository: WidgetRepository,
    private val styleSettingsRepository: StyleSettingsRepository
) {
    private var lastExport: String? = null

    @OptIn(ExperimentalForeignApi::class)
    suspend fun exportSnapshot(styleOnly: Boolean = false) {
        val appGroup = NSBundle.mainBundle.objectForInfoDictionaryKey("ScheduleAppGroup") as? String
        if (appGroup.isNullOrBlank()) return
        platform.Foundation.NSUserDefaults(suiteName = appGroup)?.setObject(
            com.xingheyuzhuan.shiguangschedule.ui.settings.additional.PlatformLocaleManager.getCurrentLanguageTag(),
            forKey = "widget-language"
        )
        val groupPath = NSFileManager.defaultManager
            .containerURLForSecurityApplicationGroupIdentifier(appGroup)?.path?.toPath() ?: return
        val target = groupPath / "schedule-widget.json"
        val temporary = groupPath / "schedule-widget.tmp"
        val files = FileSystem.SYSTEM

        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val throughDate = if (styleOnly) {
            val previous = lastExport ?: return
            kotlinx.datetime.LocalDate.parse(iosWidgetJson.decodeFromString<IosWidgetSnapshot>(previous).dataThroughDate)
        } else today.plus(IOS_WIDGET_CACHE_DAYS - 1, DateTimeUnit.DAY)
        val courses = widgetRepository.getWidgetCoursesByDateRange(
            startDate = today.toString(),
            endDate = throughDate.toString()
        ).first()
        val snapshot = buildIosWidgetSnapshot(
            settings = widgetRepository.getAppSettingsFlow().first(),
            courses = courses,
            style = styleSettingsRepository.getStyleOnce(),
            dataThroughDate = throughDate.toString()
        )
        val encoded = iosWidgetJson.encodeToString(snapshot)
        if (lastExport == encoded && files.exists(target)) return

        try {
            files.write(temporary) { writeUtf8(encoded) }
            files.atomicMove(temporary, target)
        } finally {
            files.delete(temporary, mustExist = false)
        }
        lastExport = encoded
        NSNotificationCenter.defaultCenter.postNotificationName(
            aName = IOS_WIDGET_SNAPSHOT_UPDATED,
            `object` = null
        )
    }
}

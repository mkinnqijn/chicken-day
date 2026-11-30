package com.xingheyuzhuan.shiguangschedule.service

import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.WidgetRepository
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.koin.core.annotation.Single
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.create
import kotlin.time.Clock

internal const val IOS_WIDGET_SNAPSHOT_UPDATED = "IosWidgetSnapshotUpdated"

@Single
internal class IosWidgetSnapshotExporter(
    private val widgetRepository: WidgetRepository,
    private val styleSettingsRepository: StyleSettingsRepository
) {
    private var lastExport: String? = null

    @OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
    suspend fun exportSnapshot() {
        val appGroup = NSBundle.mainBundle.objectForInfoDictionaryKey("ScheduleAppGroup") as? String
        if (appGroup.isNullOrBlank()) return
        val files = NSFileManager.defaultManager
        val url = files.containerURLForSecurityApplicationGroupIdentifier(appGroup)
            ?.URLByAppendingPathComponent("schedule-widget.json") ?: return

        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val throughDate = today.plus(IOS_WIDGET_CACHE_DAYS - 1, DateTimeUnit.DAY)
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
        if (lastExport == encoded && url.path?.let(files::fileExistsAtPath) == true) return

        val bytes = encoded.encodeToByteArray()
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        if (data.writeToURL(url, atomically = true)) {
            lastExport = encoded
            NSNotificationCenter.defaultCenter.postNotificationName(
                aName = IOS_WIDGET_SNAPSHOT_UPDATED,
                `object` = null
            )
        } else {
            println("Unable to write the WidgetKit schedule snapshot")
        }
    }
}

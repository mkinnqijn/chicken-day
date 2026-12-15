package com.xingheyuzhuan.shiguangschedule.service

import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Single
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSSystemTimeZoneDidChangeNotification
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationSignificantTimeChangeNotification

private enum class RefreshReason { SYSTEM, COURSE_DATA, STYLE }

@Single
internal class IosSyncReceiver(
    private val synchronizer: WidgetDataSynchronizer,
    private val styles: StyleSettingsRepository,
    private val scheduler: IosCourseNotificationScheduler,
    private val exporter: IosWidgetSnapshotExporter
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val outputLock = Mutex()
    private val systemChanges = Channel<Unit>(Channel.CONFLATED)

    // This Koin singleton follows the app process lifetime.
    private val observers = listOf(
        UIApplicationDidBecomeActiveNotification,
        UIApplicationSignificantTimeChangeNotification,
        NSSystemTimeZoneDidChangeNotification
    ).map { name ->
        NSNotificationCenter.defaultCenter.addObserverForName(name, null, null) {
            systemChanges.trySend(Unit)
        }
    }

    init {
        synchronizer.startSync()
        systemChanges.trySend(Unit)
        scope.launch {
            merge(
                systemChanges.receiveAsFlow().map { RefreshReason.SYSTEM },
                synchronizer.syncCompletedFlow.map { RefreshReason.COURSE_DATA },
                styles.styleUpdatedFlow.map { RefreshReason.STYLE }
            ).collect { reason ->
                outputLock.withLock {
                    runRefresh("widget export") {
                        if (reason == RefreshReason.SYSTEM) synchronizer.syncNow(false)
                        exporter.exportSnapshot(styleOnly = reason == RefreshReason.STYLE)
                    }
                    if (reason != RefreshReason.STYLE) runRefresh("course reminders") { scheduler.rebuildNotifications() }
                }
            }
        }
    }

    // Finish writing the course snapshot before completing a BGAppRefresh task.
    suspend fun refreshAfterCloudSync() = outputLock.withLock {
        synchronizer.syncNow(notifyCompletion = false)
        exporter.exportSnapshot()
        runRefresh("course reminders") { scheduler.rebuildNotifications() }
    }

    private suspend fun runRefresh(label: String, refresh: suspend () -> Unit) {
        try {
            refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            println("iOS $label failed: ${error.message}")
        }
    }
}

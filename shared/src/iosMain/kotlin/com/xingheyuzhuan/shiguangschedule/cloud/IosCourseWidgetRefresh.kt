package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal enum class IosCourseSyncResult(val wireValue: String) {
    Synced("synced"), LocalOnly("localOnly"), Failed("failed")
}

// Hold the same gate as foreground sync, background fetch and logout, including
// the local fallback. Never publish a partial merge while another pass runs.
internal suspend fun refreshIosCourseWidget(
    gate: Mutex,
    sync: suspend () -> IosCourseSyncResult,
    refreshLocal: suspend () -> Unit,
): IosCourseSyncResult {
    return try {
        withTimeoutOrNull(15_000L) {
            gate.withLock {
                val result = withTimeoutOrNull(10_000L) { sync() } ?: IosCourseSyncResult.Failed
                // A successful cloud pass already waited for the course snapshot.
                if (result != IosCourseSyncResult.Synced) refreshLocal()
                result
            }
        } ?: IosCourseSyncResult.Failed
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        IosCourseSyncResult.Failed
    }
}

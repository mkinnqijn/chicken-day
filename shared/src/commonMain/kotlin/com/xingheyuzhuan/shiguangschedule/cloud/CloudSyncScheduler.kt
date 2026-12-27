package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.time.Clock
import kotlin.time.Instant

const val CLOUD_SYNC_INTERVAL_MINUTES = 10L

/** Serializes sync and keeps one pending pass, including events received during a pass. */
class CloudSyncScheduler(
    scope: CoroutineScope,
    allowed: Flow<Boolean> = flowOf(true),
    private val perform: suspend () -> Boolean
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private data class Pending(
        val requested: Boolean = false,
        val waiters: List<CompletableDeferred<Boolean>> = emptyList()
    )

    private val pending = MutableStateFlow(Pending())

    init {
        scope.launch {
            allowed.collectLatest { enabled ->
                if (!enabled) return@collectLatest
                if (pending.value.requested) wake.trySend(Unit)
                for (signal in wake) {
                    val batch = pending.getAndUpdate { Pending() }
                    if (!batch.requested) continue
                    var success = false
                    try {
                        success = perform()
                    } catch (cancelled: CancellationException) {
                        // A suspended platform resumes the interrupted pass from its checkpoint.
                        request()
                        throw cancelled
                    } finally {
                        batch.waiters.forEach { it.complete(success) }
                    }
                }
            }
        }
    }

    fun request() {
        pending.update { it.copy(requested = true) }
        wake.trySend(Unit)
    }

    suspend fun awaitSync(): Boolean {
        val result = CompletableDeferred<Boolean>()
        pending.update { it.copy(requested = true, waiters = it.waiters + result) }
        wake.trySend(Unit)
        return try {
            result.await()
        } finally {
            pending.update { it.copy(waiters = it.waiters - result) }
        }
    }
}

class CloudSyncReport(
    private val files: FileSystem,
    private val successFile: Path,
    private val platformFailureReason: (Exception) -> String? = { null }
) {
    val status = MutableStateFlow<CloudStatus>(CloudStatus.Idle)
    val lastSuccess = MutableStateFlow<Instant?>(null)

    fun restoreSuccessTime() {
        if (lastSuccess.value == null) {
            lastSuccess.value = runCatching { files.read(successFile) { Instant.parse(readUtf8()) } }.getOrNull()
        }
    }

    suspend fun sync(perform: suspend () -> Int): Boolean {
        status.value = CloudStatus.Working
        return try {
            val conflicts = perform()
            val now = Clock.System.now()
            lastSuccess.value = now
            runCatching { files.writeAtomically(successFile, now.toString().encodeToByteArray()) }
            status.value = CloudStatus.Synced(conflicts)
            true
        } catch (cancelled: CancellationException) {
            status.value = CloudStatus.Idle
            throw cancelled
        } catch (error: Exception) {
            fail(error)
            false
        }
    }

    fun fail(error: Exception) {
        val reason = platformFailureReason(error) ?: when (error) {
            is CloudHttpError -> when (error.status) {
                401, 403 -> "登录已失效或没有云端访问权限。"
                429 -> "云端请求过于频繁，请稍后重试。"
                in 500..599 -> "云端服务暂时不可用。"
                else -> "云端拒绝了同步请求（HTTP ${error.status}）。"
            }
            is IOException -> "网络或本机存储暂时不可用（${error::class.simpleName}）。"
            else -> "同步暂时无法完成（${error::class.simpleName}）。"
        }
        status.value = CloudStatus.Failed(reason)
    }
}

/** A successful Realtime join emits a catch-up hint, including after reconnecting. */
suspend fun watchCloudRealtime(
    account: CloudAccount,
    api: SupabaseApi,
    user: String,
    requestSync: () -> Unit
) {
    var retryMillis = 3_000L
    var rejectedToken: String? = null
    while (true) {
        var currentToken: String? = null
        try {
            val token = account.accessToken(user, rejectedToken = rejectedToken)
            currentToken = token
            rejectedToken = null
            withTimeoutOrNull(5 * 60_000L) {
                api.realtime(user, token).collect {
                    retryMillis = 3_000L
                    requestSync()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RealtimeRejectedException) {
            rejectedToken = currentToken
            delay(retryMillis)
            retryMillis = (retryMillis * 2).coerceAtMost(30_000L)
            continue
        } catch (_: Exception) {
            delay(retryMillis)
            retryMillis = (retryMillis * 2).coerceAtMost(30_000L)
            continue
        }
        // Also back off when the server closes normally.
        delay(1_000L)
    }
}

package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

interface CloudSessionVault {
    suspend fun read(): CloudSession?
    suspend fun write(session: CloudSession?)
}

/** One local library is explicitly bound to one cloud account; additional devices bind independently. */
interface LocalAccountBinding {
    suspend fun bind(userId: String): Boolean
}

class LocalAccountMismatch : IllegalStateException("This local library belongs to a different cloud account.")

class CloudAccount(private val api: SupabaseApi, private val vault: CloudSessionVault,
                   private val binding: LocalAccountBinding) {
    private val mutex = Mutex()
    private var initialized = false
    private val mutableSession = MutableStateFlow<CloudSession?>(null)
    val session = mutableSession.asStateFlow()

    suspend fun restore() = mutex.withLock {
        if (initialized) return@withLock
        val restored = vault.read()
        if (restored != null && binding.bind(restored.user.id)) mutableSession.value = restored
        initialized = true
    }

    suspend fun login(email: String, password: String) = mutex.withLock { adopt(api.login(email, password)) }

    suspend fun register(email: String, password: String): Boolean = mutex.withLock {
        val result = api.register(email, password) ?: return@withLock false
        adopt(result)
        true
    }

    suspend fun confirmEmail(email: String, otp: String) = mutex.withLock { adopt(api.confirmEmail(email, otp)) }

    suspend fun requestReset(email: String) = api.sendPasswordReset(email)

    suspend fun resetPassword(email: String, otp: String, password: String) = api.resetPassword(email, otp, password)

    suspend fun logout() {
        val previous = mutex.withLock {
            val previous = mutableSession.value
            vault.write(null)
            mutableSession.value = null
            previous
        }
        if (previous != null) revoke(previous)
    }

    suspend fun accessToken(userId: String, rejectedToken: String? = null): String = mutex.withLock {
        val current = mutableSession.value?.takeIf { it.user.id == userId } ?: throw CloudHttpError(401)
        if (current.accessToken != rejectedToken && current.expiresAt > Clock.System.now().epochSeconds + 60) {
            return@withLock current.accessToken
        }
        val renewed = withContext(NonCancellable) {
            val refreshed = try {
                api.refresh(current.refreshToken)
            } catch (error: CloudHttpError) {
                if (error.status == 401 || error.errorCode in setOf("refresh_token_not_found", "refresh_token_already_used",
                        "session_not_found", "session_expired")) {
                    vault.write(null)
                    mutableSession.value = null
                }
                throw error
            }
            check(refreshed.user.id == userId)
            vault.write(refreshed)
            mutableSession.value = refreshed
            refreshed
        }
        renewed.accessToken
    }

    suspend fun <T> authorized(userId: String, call: suspend (String) -> T): T {
        val token = accessToken(userId)
        return try {
            call(token)
        } catch (e: CloudHttpError) {
            if (e.status != 401) throw e
            call(accessToken(userId, rejectedToken = token))
        }
    }

    fun transport(userId: String): CloudTransport = object : CloudTransport {
        override suspend fun pull(after: Long, limit: Int) = authorized(userId) { token ->
            api.transport { token }.pull(after, limit)
        }

        override suspend fun push(deviceId: String, batch: CloudBatch) = authorized(userId) { token ->
            api.transport { token }.push(deviceId, batch)
        }
    }

    suspend fun conflictHistory(): ByteArray {
        val uid = mutableSession.value?.user?.id ?: throw CloudHttpError(401)
        val cloud = transport(uid)
        val conflicts = mutableListOf<CloudChange>()
        var cursor = 0L
        do {
            val page = cloud.pull(cursor, 250)
            conflicts.addAll(page.filter { it.conflict != null })
            page.lastOrNull()?.let { cursor = it.cursor }
        } while (page.size == 250)
        return syncJson.encodeToString(conflicts).encodeToByteArray()
    }

    private suspend fun adopt(newSession: CloudSession) {
        if (!binding.bind(newSession.user.id)) {
            revoke(newSession)
            throw LocalAccountMismatch()
        }
        vault.write(newSession)
        initialized = true
        mutableSession.value = newSession
    }

    private suspend fun revoke(session: CloudSession) {
        try {
            api.logout(session.accessToken)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // A local logout succeeds even if the device is disconnected.
        }
    }
}

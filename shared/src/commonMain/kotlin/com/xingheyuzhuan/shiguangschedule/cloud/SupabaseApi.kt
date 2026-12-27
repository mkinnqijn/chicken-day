package com.xingheyuzhuan.shiguangschedule.cloud

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.contentType
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import kotlin.time.Clock
import kotlin.uuid.Uuid

data class SupabaseConfig(val url: String, val publicKey: String) {
    init {
        val endpoint = URLBuilder(url).build()
        require(endpoint.protocol == URLProtocol.HTTPS && endpoint.host.isNotBlank() &&
            endpoint.user == null && endpoint.password == null && endpoint.parameters.isEmpty() &&
            endpoint.fragment.isEmpty() && endpoint.encodedPath.trim('/').isEmpty())
        val legacyRole = if (publicKey.startsWith("eyJ")) runCatching {
            val payload = requireNotNull(publicKey.split('.')[1].decodeBase64()).utf8()
            syncJson.parseToJsonElement(payload).jsonObject["role"]?.jsonPrimitive?.content
        }.getOrNull() else null
        require(publicKey.startsWith("sb_publishable_") || legacyRole == "anon") {
            "A Supabase publishable or anon key is required"
        }
    }
}

@Serializable
data class CloudUser(val id: String, val email: String? = null)

@Serializable
data class CloudSession(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Long,
    val user: CloudUser,
    val expiresAt: Long = 0
)

class CloudHttpError(val status: Int, val errorCode: String? = null) :
    IllegalStateException("Cloud request failed ($status)")

class RealtimeRejectedException(message: String) : IllegalStateException(message)

class SupabaseApi(private val config: SupabaseConfig) {
    private val client = HttpClient {
        followRedirects = false
        install(WebSockets)
        install(HttpTimeout) {
            requestTimeoutMillis = 45_000
            connectTimeoutMillis = 15_000
        }
    }

    private fun url(path: String) = "${config.url.trimEnd('/')}/$path"

    private suspend fun json(path: String, data: JsonObject?, token: String? = null,
                             method: HttpMethod = HttpMethod.Post): String {
        val response = client.request(url(path)) {
            this.method = method
            header("apikey", config.publicKey)
            token?.let { bearerAuth(it) }
            if (data != null) {
                contentType(ContentType.Application.Json)
                setBody(data.toString())
            }
        }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            val code = runCatching { syncJson.parseToJsonElement(body).jsonObject["error_code"]?.jsonPrimitive?.content }
                .getOrNull()
            throw CloudHttpError(response.status.value, code)
        }
        return body
    }

    private fun body(vararg fields: Pair<String, String>) = buildJsonObject {
        for ((key, value) in fields) put(key, value)
    }

    private fun session(body: String): CloudSession = syncJson.decodeFromString<CloudSession>(body).let {
        Uuid.parse(it.user.id)
        it.copy(expiresAt = Clock.System.now().epochSeconds + it.expiresIn)
    }

    suspend fun register(email: String, password: String): CloudSession? {
        val response = json("auth/v1/signup", body("email" to email, "password" to password))
        return if ("access_token" in syncJson.parseToJsonElement(response).jsonObject) session(response) else null
    }

    suspend fun login(email: String, password: String): CloudSession = session(json("auth/v1/token?grant_type=password",
        body("email" to email, "password" to password)))

    suspend fun refresh(refreshToken: String): CloudSession = session(json("auth/v1/token?grant_type=refresh_token",
        body("refresh_token" to refreshToken)))

    suspend fun confirmEmail(email: String, otp: String): CloudSession = verify(email, otp, "signup")

    suspend fun sendPasswordReset(email: String) {
        json("auth/v1/recover", body("email" to email))
    }

    suspend fun resetPassword(email: String, otp: String, newPassword: String) {
        val recovery = verify(email, otp, "recovery")
        try {
            json("auth/v1/user", body("password" to newPassword), recovery.accessToken, HttpMethod.Put)
        } finally {
            try {
                logout(recovery.accessToken)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (_: Exception) {
                // The recovery credentials are never persisted.
            }
        }
    }

    private suspend fun verify(email: String, otp: String, type: String): CloudSession =
        session(json("auth/v1/verify", body("email" to email, "token" to otp, "type" to type)))

    suspend fun logout(token: String) {
        json("auth/v1/logout?scope=local", null, token)
    }

    fun transport(accessToken: suspend () -> String): CloudTransport = object : CloudTransport {
        override suspend fun pull(after: Long, limit: Int): List<CloudChange> = syncJson.decodeFromString(
            json("rest/v1/rpc/chicken_sync_pull", buildJsonObject {
                put("p_after", after)
                put("p_limit", limit)
            }, accessToken()))

        override suspend fun push(deviceId: String, batch: CloudBatch): Boolean = syncJson.decodeFromString(
            json("rest/v1/rpc/chicken_sync_push", buildJsonObject {
                put("p_device", deviceId)
                put("p_batch", batch.id)
                put("p_changes", syncJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(
                    CloudMutation.serializer()), batch.changes))
            }, accessToken()))
    }

    fun realtime(userId: String, token: String): Flow<Unit> = channelFlow {
        val endpoint = URLBuilder(url("realtime/v1/websocket")).apply {
            protocol = URLProtocol.WSS
            parameters.append("apikey", config.publicKey)
            parameters.append("vsn", "1.0.0")
        }.buildString()
        client.webSocket(endpoint) {
            val topic = "realtime:chicken-sync-$userId"
            val filter = buildJsonObject {
                put("event", "*")
                put("schema", "public")
                put("table", "chicken_sync_heads")
                put("filter", "user_id=eq.$userId")
            }
            send(Frame.Text(message(topic, "phx_join", "1", buildJsonObject {
                put("access_token", token)
                put("config", buildJsonObject { put("postgres_changes", JsonArray(listOf(filter))) })
            })))
            val heartbeat = launch {
                var count = 1
                while (true) {
                    delay(20_000)
                    send(Frame.Text(message("phoenix", "heartbeat", (++count).toString(), buildJsonObject {})))
                }
            }
            try {
                for (frame in incoming) {
                    if (frame !is Frame.Text) continue
                    val event = syncJson.parseToJsonElement(frame.readText()).jsonObject
                    if (event["topic"]?.jsonPrimitive?.content != topic) continue
                    when (event["event"]?.jsonPrimitive?.content) {
                        "postgres_changes" -> trySend(Unit)
                        "system" -> {
                            val status = event["payload"]?.jsonObject?.get("status")?.jsonPrimitive?.content
                            if (status == "ok") trySend(Unit)
                            else if (status == "error") throw RealtimeRejectedException("Cloud notification system error")
                        }
                        "phx_reply" -> {
                            val status = event["payload"]?.jsonObject?.get("status")?.jsonPrimitive?.content
                            if (status != "ok") throw RealtimeRejectedException("Cloud notification subscription rejected")
                            trySend(Unit) // Catch any change committed while connecting.
                        }
                        "phx_error", "phx_close" -> error("Cloud notification connection closed")
                    }
                }
            } finally {
                heartbeat.cancel()
            }
        }
    }

    private fun message(topic: String, event: String, ref: String, payload: JsonObject) = buildJsonObject {
        put("topic", topic)
        put("event", event)
        put("ref", ref)
        put("payload", payload)
    }.toString()

    suspend fun uploadWallpaper(userId: String, sha256: String, bytes: ByteArray, token: String) {
        require(bytes.size in 1..MAX_WALLPAPER_BYTES && bytes.toByteString().sha256().hex() == sha256)
        val response = client.request(wallpaperUrl(userId, sha256, authenticated = false)) {
            method = HttpMethod.Post
            header("apikey", config.publicKey)
            bearerAuth(token)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
        if (response.status.value in 200..299) return
        if (response.status.value in listOf(400, 409) && response.bodyAsText().contains("Duplicate", ignoreCase = true)) {
            downloadWallpaper(userId, sha256, token)
            return
        }
        throw CloudHttpError(response.status.value)
    }

    suspend fun downloadWallpaper(userId: String, sha256: String, token: String): ByteArray {
        val response = client.request(wallpaperUrl(userId, sha256, authenticated = true)) {
            header("apikey", config.publicKey)
            bearerAuth(token)
        }
        if (response.status.value !in 200..299) throw CloudHttpError(response.status.value)
        val bytes = response.bodyAsBytes()
        require(bytes.size in 1..MAX_WALLPAPER_BYTES && bytes.toByteString().sha256().hex() == sha256) {
            "Wallpaper integrity check failed"
        }
        return bytes
    }

    private fun wallpaperUrl(userId: String, sha256: String, authenticated: Boolean): String {
        require(sha256.matches(Regex("[0-9a-f]{64}")))
        val path = "chicken-day-files/${Uuid.parse(userId)}/wallpaper/$sha256"
        return url("storage/v1/object/${if (authenticated) "authenticated/" else ""}$path")
    }
}

internal const val MAX_WALLPAPER_BYTES = 16 * 1024 * 1024

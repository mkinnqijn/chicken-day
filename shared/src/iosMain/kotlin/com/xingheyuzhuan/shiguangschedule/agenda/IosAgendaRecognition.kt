package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaReminder
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import com.xingheyuzhuan.shiguangschedule.tool.SecureCrypto
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Url
import io.ktor.http.URLProtocol
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.Foundation.NSUserDefaults
import shiguangschedule.shared.generated.resources.*
import kotlin.io.encoding.Base64

internal data class AgendaAiSettings(
    val address: String = "",
    val textModel: String = "",
    val imageModel: String = ""
) {
    fun endpoint(): String? {
        val value = address.trim().trimEnd('/')
        val url = runCatching { Url(value) }.getOrNull() ?: return null
        if (!value.startsWith("https://", ignoreCase = true) || url.protocol != URLProtocol.HTTPS ||
            url.host.isBlank() || url.user != null || url.password != null || '?' in value || '#' in value
        ) return null
        return when {
            value.endsWith("/chat/completions") -> value
            value.endsWith("/v1") -> "$value/chat/completions"
            else -> "$value/v1/chat/completions"
        }
    }
}

internal object IosAgendaAiPreferences {
    private val defaults = NSUserDefaults.standardUserDefaults
    private val secure = SecureCrypto()
    fun settings() = AgendaAiSettings(
        defaults.stringForKey("agenda-ai.address").orEmpty(),
        defaults.stringForKey("agenda-ai.text-model").orEmpty(),
        defaults.stringForKey("agenda-ai.image-model").orEmpty()
    )
    fun key(): String? = secure.readAgendaAiKey()
    fun save(settings: AgendaAiSettings, replacementKey: String?) {
        if (replacementKey != null) secure.writeAgendaAiKey(replacementKey.trim().ifEmpty { null })
        defaults.setObject(settings.address.trim(), forKey = "agenda-ai.address")
        defaults.setObject(settings.textModel.trim(), forKey = "agenda-ai.text-model")
        defaults.setObject(settings.imageModel.trim(), forKey = "agenda-ai.image-model")
    }
}

internal typealias RecognizedAgendaTodo = AgendaReviewItem<IosTodoDraft>
internal class AgendaAiError(val explanation: StringResource, val status: Int? = null) : Exception()

internal val agendaAiClient by lazy {
    AgendaAiClient(HttpClient(Darwin) {
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 45_000
            connectTimeoutMillis = 15_000
        }
    })
}

internal suspend fun agendaImageDataUrl(bitmap: ImageBitmap): String = withContext(Dispatchers.Default) {
    val image = Image.makeFromBitmap(bitmap.asSkiaBitmap())
    val bytes = try {
        val data = requireNotNull(image.encodeToData(EncodedImageFormat.JPEG, 82))
        try {
            data.bytes
        } finally {
            data.close()
        }
    } finally {
        image.close()
    }
    require(bytes.isNotEmpty() && bytes.size <= 12_000_000)
    "data:image/jpeg;base64," + Base64.encode(bytes)
}

internal class AgendaAiClient(private val client: HttpClient) {
    suspend fun extract(
        settings: AgendaAiSettings,
        key: String?,
        text: String?,
        imageDataUrl: String?,
        now: LocalDateTime,
        groups: List<IosAgendaGroup>
    ): List<RecognizedAgendaTodo> {
        val endpoint = settings.endpoint() ?: throw AgendaAiError(Res.string.ios_agenda_ai_endpoint_missing)
        val model = (if (imageDataUrl == null) settings.textModel else settings.imageModel).trim()
        if (model.isBlank() || key.isNullOrBlank()) {
            throw AgendaAiError(Res.string.ios_agenda_ai_model_or_key_missing)
        }
        val instruction = """
            当前本地时间 $now。请从用户提供的文字或图片中提取待办事项。
            只返回 JSON 对象，包含 quantity（数量）和 items（待办数组）。
            每项必须包含 title（不含时间和地点）和 date（yyyy-MM-dd，没有日期用今天）。
            有明确时间或地点时填写 startTime、endTime（HH:mm）与 location。
            只有截止时间时只填 endTime。已完成的事项填 isCompleted=true。
            若提及分组，仅可使用这些名称：${groups.joinToString("、") { it.name }}。
            若明确提到提醒，可填写 reminderMode（BeforeStart 或 BeforeDueDate），
            reminderOffsetMinutes、reminderDayOffset、reminderTime（HH:mm）。
            子待办用 subTasks 字符串数组。无待办时返回空 items 数组。
        """.trimIndent()
        val input: JsonElement = if (imageDataUrl == null) {
            JsonPrimitive(requireNotNull(text).trim().take(40_000))
        } else buildJsonArray {
            add(buildJsonObject { put("type", "text"); put("text", "请提取图片中的待办事项") })
            add(buildJsonObject {
                put("type", "image_url")
                putJsonObject("image_url") { put("url", imageDataUrl) }
            })
        }
        val request = buildJsonObject {
            put("model", model)
            put("temperature", 0.1)
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", instruction) })
                add(buildJsonObject { put("role", "user"); put("content", input) })
            }
        }
        val response = client.post(endpoint) {
            contentType(ContentType.Application.Json)
            bearerAuth(key)
            setBody(request.toString())
        }
        if (response.status.value !in 200..299) throw AgendaAiError(Res.string.ios_agenda_ai_http_error, response.status.value)
        val responseBody = response.bodyAsText()
        val result = runCatching { parseResponse(responseBody, groups) }.getOrElse {
            throw AgendaAiError(Res.string.ios_agenda_ai_bad_response)
        }
        if (result.isEmpty()) throw AgendaAiError(Res.string.ios_agenda_ai_no_results)
        return result
    }

    private fun parseResponse(body: String, groups: List<IosAgendaGroup>): List<RecognizedAgendaTodo> {
        val envelope = Json.parseToJsonElement(body).jsonObject
        val content = envelope["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        if (content == "Error: No tasks") return emptyList()
        val payload = content.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return Json.parseToJsonElement(payload).jsonObject.getValue("items").jsonArray.mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            fun field(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
                (row[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeUnless(String::isBlank)
            }
            fun time(key: String) = field(key)?.let {
                runCatching { LocalTime.parse(it.padStart(5, '0')) }.getOrNull()
            }
            val date = field("date")?.agendaDate() ?: return@mapNotNull null
            val title = field("title") ?: return@mapNotNull null
            val start = time("startTime")
            val end = time("endTime")?.takeIf { start == null || it >= start }
            val reminder = when (field("reminderMode")) {
                "BeforeStart" -> field("reminderOffsetMinutes")?.toLongOrNull()?.takeIf { start != null && it >= 0 }
                    ?.let { IosAgendaReminder("BeforeStart", offsetMinutes = it) }
                "BeforeDueDate" -> time("reminderTime")?.let {
                    IosAgendaReminder("BeforeDueDate", dayOffset = field("reminderDayOffset")?.toLongOrNull()
                        ?.coerceIn(0, 366) ?: 0, time = it.toString())
                }
                else -> null
            }
            val group = field("group", "groupName", "group_name")
            val children = (row["subTasks"] ?: row["subtasks"] ?: row["sub_tasks"]) as? JsonArray
            RecognizedAgendaTodo(
                IosTodoDraft(title = title.take(300), dueDate = date.toString(), startTime = start?.toString(),
                    endTime = end?.toString(), groupId = groups.firstOrNull { it.name == group }?.id,
                    location = field("location", "place", "address").orEmpty(), reminder = reminder),
                children.orEmpty().mapNotNull { child ->
                    val text = when (child) {
                        is JsonPrimitive -> child.contentOrNull
                        is JsonObject -> listOf("title", "text", "description", "name").firstNotNullOfOrNull {
                            (child[it] as? JsonPrimitive)?.contentOrNull
                        }
                        else -> null
                    }
                    text?.trim()?.takeIf(String::isNotEmpty)
                }.distinct(),
                completed = field("isCompleted", "completed")?.toBooleanStrictOrNull() == true
            )
        }
    }
}

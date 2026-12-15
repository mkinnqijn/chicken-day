package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AgendaAiClientTest {
    private val settings = AgendaAiSettings("https://mock.invalid/v1", "configured-text", "configured-vision")
    private val now = LocalDateTime.parse("2026-12-04T12:00")

    @Test
    fun keepsAllCandidatesAndEndOnlyDeadlines() = runBlocking {
        val rows = buildJsonArray {
            repeat(51) { index -> add(buildJsonObject {
                put("title", "task-$index")
                put("date", "2026-12-04")
                put("endTime", "15:00")
                put("isCompleted", index == 50)
            }) }
        }
        val payload = buildJsonObject { put("items", rows) }.toString()
        val body = buildJsonObject {
            putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", payload) } } }
        }
        val http = HttpClient(MockEngine { respond(body.toString()) })
        try {
            val result = AgendaAiClient(http).extract(settings, "synthetic", "tasks", null, now, emptyList())
            assertEquals(51, result.size)
            assertEquals(null, result.last().draft.startTime)
            assertEquals("15:00", result.last().draft.endTime)
            assertEquals(true, result.last().completed)
        } finally {
            http.close()
        }
    }

    @Test
    fun sendsMultimodalAndTextRequestsAndParsesDrafts() = runBlocking {
        val image = "data:image/jpeg;base64,ZmFrZQ=="
        val requests = mutableListOf<JsonObject>()
        val response = """
            {"choices":[{"message":{"content":"{\"quantity\":1,\"items\":[{\"title\":\"复习\",\"date\":\"2026-12-04\",\"startTime\":\"09:30\",\"location\":\"图书馆\",\"group\":\"学习\",\"subTasks\":[\"带资料\"]}]}"}}]}
        """.trimIndent()
        val http = HttpClient(MockEngine { request ->
            assertEquals("https://mock.invalid/v1/chat/completions", request.url.toString())
            assertEquals("Bearer synthetic-test-key", request.headers[HttpHeaders.Authorization])
            requests += Json.parseToJsonElement((request.body as TextContent).text).jsonObject
            respond(response)
        })
        try {
            val ai = AgendaAiClient(http)
            val groups = listOf(IosAgendaGroup(7, "学习", 0, 0))
            val vision = ai.extract(settings, "synthetic-test-key", null, image, now, groups)
            val text = ai.extract(settings, "synthetic-test-key", "整理课程材料", null, now, groups)
            val model = vision.single()
            assertEquals(vision, text)
            assertEquals("图书馆", model.draft.location)
            assertEquals(7L, model.draft.groupId)
            assertEquals(listOf("带资料"), model.children)
            assertEquals("configured-vision", requests[0].getValue("model").jsonPrimitive.content)
            val data = requests[0].getValue("messages").jsonArray[1].jsonObject.getValue("content").jsonArray[1].jsonObject
            assertEquals(image, data.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content)
            assertEquals("configured-text", requests[1].getValue("model").jsonPrimitive.content)
            assertEquals("整理课程材料", requests[1].getValue("messages").jsonArray[1].jsonObject.getValue("content").jsonPrimitive.content)
            assertFailsWith<AgendaAiError> { ai.extract(settings, null, "test", null, now, emptyList()) }
            assertEquals(2, requests.size)
        } finally {
            http.close()
        }
    }
}

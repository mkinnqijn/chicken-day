package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.ui.graphics.ImageBitmap
import com.nevoit.cresto.feature.recognition.AiTodoExtractor
import com.nevoit.cresto.feature.settings.util.SettingsManager
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import com.xingheyuzhuan.shiguangschedule.agenda.asDataUrl
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class DesktopRecognitionWireTest {
    @Test fun configuredWindowsExtractorPostsTextAndRealJpegToLocalService() {
        val keyPath = Files.createTempDirectory("chicken-recognition-tls").resolve("server.p12")
        val password = "synthetic-password"
        val keytool = Path.of(System.getProperty("java.home"), "bin", "keytool.exe").toString()
        val process = ProcessBuilder(keytool, "-genkeypair", "-keyalg", "RSA", "-alias", "localhost",
            "-dname", "CN=localhost", "-ext", "SAN=DNS:localhost", "-validity", "1", "-storetype", "PKCS12",
            "-keystore", keyPath.toString(), "-storepass", password, "-noprompt").redirectErrorStream(true).start()
        assertTrue(process.waitFor(20, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue(), process.inputStream.bufferedReader().readText())

        val keys = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(keyPath).use { load(it, password.toCharArray()) } }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, password.toCharArray()) }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        val tls = SSLContext.getInstance("TLS").apply { init(km.keyManagers, tm.trustManagers, null) }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { httpsConfigurator = HttpsConfigurator(tls) }
        val previousFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
        val keysToRestore = listOf("recognition.url", "recognition.text", "recognition.image", "recognition.secret")
        val previousSettings = keysToRestore.associateWith(WindowsPrefs::value)
        val requests = CopyOnWriteArrayList<Pair<String?, JsonObject>>()
        server.createContext("/v1/chat/completions") { request ->
            request.use { exchange ->
                requests += exchange.requestHeaders.getFirst("Authorization") to
                    Json.parseToJsonElement(exchange.requestBody.readAllBytes().decodeToString()).jsonObject
                val response = buildJsonObject {
                    putJsonArray("choices") { add(buildJsonObject {
                        putJsonObject("message") { put("role", "assistant"); put("content", """{"quantity":1,"items":[{"title":"CI 待办","date":"2027-01-15","location":"CI 地点","subTasks":["CI 子事项"]}]}""") }
                    }) }
                }.toString().encodeToByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.write(response)
            }
        }
        server.start()
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.socketFactory)
            SettingsManager.save("https://localhost:" + server.address.port + "/v1", "ci-only-test-key", "ci-text", "ci-vision")
            assertNotEquals("ci-only-test-key", WindowsPrefs.value("recognition.secret"))
            val (text, image) = runBlocking {
                val client = AiTodoExtractor()
                val textResult = client.extractFromText("合成待办文字")
                val imageResult = client.extractFromImage(asDataUrl(ImageBitmap(16, 16)))
                textResult.items.single() to imageResult.items.single()
            }
            assertEquals(text, image)
            assertEquals("CI 地点", image.location)
            assertEquals(listOf("CI 子事项"), image.subTasks)
            assertEquals(listOf("ci-text", "ci-vision"), requests.map { it.second.getValue("model").jsonPrimitive.content })
            assertTrue(requests.all { it.first == "Bearer ci-only-test-key" })
            val textInput = requests[0].second.getValue("messages").jsonArray.last().jsonObject.getValue("content")
            assertEquals("合成待办文字", textInput.jsonPrimitive.content)
            val url = requests[1].second.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonArray
                .map { it.jsonObject }.single { it.getValue("type").jsonPrimitive.content == "image_url" }
                .getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content
            assertTrue(url.startsWith("data:image/jpeg;base64,"))
            val bytes = Base64.getDecoder().decode(url.substringAfter(','))
            assertTrue(bytes.take(3) == listOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()))
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(previousFactory)
            server.stop(0)
            Files.deleteIfExists(keyPath)
            Files.deleteIfExists(keyPath.parent)
            previousSettings.forEach { (key, value) ->
                if (value == null) WindowsPrefs.remove(key) else WindowsPrefs.put(key, value)
            }
        }
    }
}

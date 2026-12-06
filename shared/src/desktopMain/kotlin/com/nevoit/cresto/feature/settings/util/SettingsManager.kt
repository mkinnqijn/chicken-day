package com.nevoit.cresto.feature.settings.util

import com.nevoit.cresto.feature.recognition.AiTodoExtractorSettings
import com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs
import com.xingheyuzhuan.shiguangschedule.tool.SecureCrypto
import kotlinx.serialization.json.*

internal object SettingsManager : AiTodoExtractorSettings {
    override val aiApiKey: String get() {
        val ciphertext = WindowsPrefs.value("recognition.secret") ?: return ""
        val plaintext = SecureCrypto().decrypt(ciphertext,"DPAPI") ?: return ""
        val stored = runCatching { Json.parseToJsonElement(plaintext).jsonObject }.getOrNull() ?: return ""
        return stored["key"]?.jsonPrimitive?.content.orEmpty().takeIf {
            stored["url"]?.jsonPrimitive?.content == recognitionUrl
        }.orEmpty()
    }
    val recognitionUrl get() = WindowsPrefs.get("recognition.url", "")
    override val aiApiUrl get() = recognitionUrl.trimEnd('/').let { url ->
        if (url.endsWith("/v1")) "$url/chat/completions" else url
    }
    override val aiTextModel get() = WindowsPrefs.get("recognition.text","glm-4-flash")
    override val aiMultimodalModel get() = WindowsPrefs.get("recognition.image","glm-4-flash")
    fun save(url: String, secret: String?, text: String, image: String) {
        val address = url.trim()
        require(address.isBlank() || java.net.URI(address).let {
            it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() &&
                it.userInfo == null && it.rawQuery == null && it.rawFragment == null
        })
        val replacement = secret ?: if (address != recognitionUrl) "" else null
        val encrypted = replacement?.let {
            if (it.isBlank()) "" else {
                val credential = buildJsonObject { put("url", address); put("key", it) }.toString()
                requireNotNull(SecureCrypto().encrypt(credential)).encryptedData
            }
        }
        WindowsPrefs.put("recognition.url", address)
        WindowsPrefs.put("recognition.text", text.trim())
        WindowsPrefs.put("recognition.image", image.trim())
        encrypted?.let { WindowsPrefs.put("recognition.secret", it) }
    }

    fun clearKey() = WindowsPrefs.remove("recognition.secret")
}

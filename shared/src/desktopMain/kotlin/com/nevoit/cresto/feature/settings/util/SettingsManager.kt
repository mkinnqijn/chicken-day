package com.nevoit.cresto.feature.settings.util

import com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs
import com.xingheyuzhuan.shiguangschedule.tool.SecureCrypto
import kotlinx.serialization.json.*

internal object SettingsManager {
    val aiApiKey: String get() {
        val ciphertext = WindowsPrefs.value("recognition.secret") ?: return ""
        val plaintext = SecureCrypto().decrypt(ciphertext,"DPAPI") ?: return ""
        val stored = runCatching { Json.parseToJsonElement(plaintext).jsonObject }.getOrNull() ?: return ""
        return stored["key"]?.jsonPrimitive?.content.orEmpty().takeIf {
            stored["url"]?.jsonPrimitive?.content == aiApiUrl
        }.orEmpty()
    }
    val aiApiUrl get() = WindowsPrefs.get("recognition.url","")
    val aiTextModel get() = WindowsPrefs.get("recognition.text","glm-4-flash")
    val aiMultimodalModel get() = WindowsPrefs.get("recognition.image","glm-4-flash")
    fun save(url: String, secret: String, text: String, image: String) {
        require(url.isBlank() || java.net.URI(url).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }) { "请输入 HTTPS 服务地址" }
        val credential = buildJsonObject { put("url",url.trim()); put("key",secret) }.toString()
        val encrypted = if (secret.isBlank()) "" else requireNotNull(SecureCrypto().encrypt(credential)).encryptedData
        WindowsPrefs.put("recognition.url",url.trim())
        WindowsPrefs.put("recognition.text",text.trim())
        WindowsPrefs.put("recognition.image",image.trim())
        WindowsPrefs.put("recognition.secret",encrypted)
    }
}

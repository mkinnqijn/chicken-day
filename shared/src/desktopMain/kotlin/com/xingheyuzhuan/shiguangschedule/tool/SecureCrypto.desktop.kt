package com.xingheyuzhuan.shiguangschedule.tool

import com.sun.jna.platform.win32.Crypt32Util
import com.xingheyuzhuan.shiguangschedule.windows.atomicWrite
import com.xingheyuzhuan.shiguangschedule.windows.dataRoot
import java.nio.file.Files
import java.util.Base64

@org.koin.core.annotation.Single
actual class SecureCrypto actual constructor() {
    private val session = dataRoot.resolve("session.dpapi")
    internal fun readCloudSession(): String? = if (Files.exists(session))
        runCatching { Crypt32Util.cryptUnprotectData(Files.readAllBytes(session)).decodeToString() }.getOrNull() else null
    internal fun writeCloudSession(value: String?) {
        if (value == null) Files.deleteIfExists(session)
        else atomicWrite(session) { Files.write(it, Crypt32Util.cryptProtectData(value.encodeToByteArray())) }
    }
    actual fun encrypt(data: String): CryptoResult? = runCatching {
        CryptoResult(Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(data.encodeToByteArray())), "DPAPI")
    }.getOrNull()
    actual fun discard(reference: CryptoResult) = Unit

    actual fun decrypt(encryptedData: String, ivString: String): String? = runCatching {
        require(ivString == "DPAPI")
        Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(encryptedData)).decodeToString()
    }.getOrNull()
}

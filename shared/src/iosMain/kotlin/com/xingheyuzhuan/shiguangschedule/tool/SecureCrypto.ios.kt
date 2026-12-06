package com.xingheyuzhuan.shiguangschedule.tool

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CValuesRef
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.interpretObjCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.objcPtr
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import org.koin.core.annotation.Single
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.errSecItemNotFound
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecRandomDefault
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

private const val KEYCHAIN_SERVICE = "com.mkinnqijn.chickenday.securecrypto"
private const val IV_MARKER = "ios-keychain-v1"
private const val TOKEN_BYTES = 32

@Single
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual class SecureCrypto {
    internal fun readCloudSession(): String? = loadPassword("cloud-session")?.toUtf8String()

    internal fun readAgendaAiKey(): String? = loadPassword("agenda-ai-key")?.toUtf8String()

    internal fun writeAgendaAiKey(value: String?) = writeNamedPassword("agenda-ai-key", value)

    internal fun writeCloudSession(value: String?) = writeNamedPassword("cloud-session", value)

    private fun writeNamedPassword(account: String, value: String?) {
        val query = keychainQuery(account)
        try {
            if (value == null) {
                val result = SecItemDelete(query)
                check(result == errSecSuccess || result == errSecItemNotFound)
                return
            }
            val data = requireNotNull(value.toNSData())
            val attributes = createKeychainDictionary()
            val result = try {
                CFDictionaryAddValue(attributes, kSecValueData, data.asCFValue())
                SecItemUpdate(query, attributes)
            } finally {
                CFRelease(attributes)
            }
            if (result == errSecItemNotFound) check(savePassword(account, data)) else check(result == errSecSuccess)
        } finally {
            CFRelease(query)
        }
    }

    actual fun encrypt(data: String): CryptoResult? {
        if (data.isEmpty()) return null

        val account = generateToken() ?: return null
        val passwordData = data.toNSData() ?: return null

        return if (savePassword(account, passwordData)) {
            CryptoResult(encryptedData = account, iv = IV_MARKER)
        } else {
            null
        }
    }

    actual fun discard(reference: CryptoResult) {
        if (reference.iv != IV_MARKER || reference.encryptedData.length != 44) return
        val query = keychainQuery(reference.encryptedData)
        try { SecItemDelete(query) } finally { CFRelease(query) }
    }

    actual fun decrypt(encryptedData: String, ivString: String): String? {
        if (encryptedData.isEmpty() || ivString.isEmpty()) return null
        if (ivString != IV_MARKER) return null

        return loadPassword(encryptedData)?.toUtf8String()
    }

    private fun generateToken(): String? {
        val bytes = ByteArray(TOKEN_BYTES)
        val status = bytes.usePinned { pinned ->
            SecRandomCopyBytes(kSecRandomDefault, bytes.size.convert(), pinned.addressOf(0))
        }
        if (status != errSecSuccess) return null

        return bytes.toNSData()?.base64EncodedStringWithOptions(0u)
    }

    private fun savePassword(account: String, data: NSData): Boolean {
        val addQuery = keychainQuery(account, includeValueData = data)
        return try {
            SecItemAdd(addQuery, null) == errSecSuccess
        } finally {
            CFRelease(addQuery)
        }
    }

    private fun loadPassword(account: String): NSData? = memScoped {
        val result = alloc<CFTypeRefVar>()
        val query = keychainLoadQuery(account)

        val status = try {
            SecItemCopyMatching(query, result.ptr)
        } finally {
            CFRelease(query)
        }
        if (status != errSecSuccess) {
            return@memScoped null
        }
        val value = result.ptr.pointed.value ?: return@memScoped null
        val data = interpretObjCPointer<NSData>(value.rawValue)
        CFRelease(value)
        data
    }

    private fun keychainQuery(account: String, includeValueData: NSData? = null): CFMutableDictionaryRef =
        createKeychainDictionary().apply {
            CFDictionaryAddValue(this, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(this, kSecAttrService, nsString(KEYCHAIN_SERVICE).asCFValue())
            CFDictionaryAddValue(this, kSecAttrAccount, nsString(account).asCFValue())
            if (includeValueData != null) {
                CFDictionaryAddValue(this, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                CFDictionaryAddValue(this, kSecValueData, includeValueData.asCFValue())
            }
        }

    private fun createKeychainDictionary(): CFMutableDictionaryRef {
        val query = CFDictionaryCreateMutable(
            kCFAllocatorDefault,
            0,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        )!!
        return query
    }

    private fun keychainLoadQuery(account: String): CFMutableDictionaryRef {
        val query = keychainQuery(account)
        CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
        return query
    }

    private fun nsString(value: String): NSString = NSString.create(string = value)

    private fun Any.asCFValue(): CValuesRef<*> = interpretCPointer<CPointed>(objcPtr())!!

    private fun String.toNSData(): NSData? =
        NSString.create(string = this).dataUsingEncoding(NSUTF8StringEncoding)

    private fun ByteArray.toNSData(): NSData? = usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.convert())
    }

    private fun NSData.toUtf8String(): String? {
        val bytes = bytes ?: return null
        return NSString.create(
            bytes = bytes,
            length = length,
            encoding = NSUTF8StringEncoding
        )?.toString()
    }
}

package com.xingheyuzhuan.shiguangschedule.windows

import com.xingheyuzhuan.shiguangschedule.cloud.SupabaseConfig
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlinx.coroutines.flow.MutableStateFlow

internal val dataRoot: Path by lazy {
    val override = System.getProperty("chickenday.data") ?: System.getenv("CHICKENDAY_DATA_DIR")
    val dir = override?.let(Path::of) ?: Path.of(System.getenv("LOCALAPPDATA"), "ChickenDay")
    Files.createDirectories(dir.toAbsolutePath())
}

internal fun atomicWrite(path: Path, write: (Path) -> Unit) {
    val target = path.toAbsolutePath()
    val parent = requireNotNull(target.parent) { "Target path must have a parent directory: $target" }
    Files.createDirectories(parent)
    val temporary = Files.createTempFile(parent, ".chickenday-", ".tmp")
    try {
        write(temporary)
        var attempts = 0
        while (true) {
            try {
                try {
                    Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
                }
                return
            } catch (error: AccessDeniedException) {
                attempts++
                if (attempts >= 3) throw error
                Thread.sleep(40L)
            }
        }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal object WindowsPrefs {
    private val path = dataRoot.resolve("desktop.properties")
    private val properties = Properties().apply {
        if (Files.exists(path)) Files.newInputStream(path).use(::load)
    }
    val changes = MutableStateFlow(0L)
    fun value(key: String): String? = properties.getProperty(key)
    fun get(key: String, fallback: String) = properties.getProperty(key, fallback)
    fun getBoolean(key: String, fallback: Boolean) = get(key, fallback.toString()).toBooleanStrictOrNull() ?: fallback
    @Synchronized fun put(key: String, value: String) {
        if (properties.getProperty(key) == value) return
        val updated = Properties().also { it.putAll(properties); it.setProperty(key, value) }
        atomicWrite(path) { file -> Files.newOutputStream(file).use { updated.store(it, null) } }
        properties.setProperty(key, value)
        changes.value++
    }
    @Synchronized fun remove(key: String) {
        if (!properties.containsKey(key)) return
        val updated = Properties().also { it.putAll(properties); it.remove(key) }
        atomicWrite(path) { file -> Files.newOutputStream(file).use { updated.store(it, null) } }
        properties.remove(key)
        changes.value++
    }
    fun putBoolean(key: String, value: Boolean) = put(key, value.toString())
    fun cloudConfig(): SupabaseConfig? {
        val url = get("cloud.url", System.getenv("CHICKEN_SUPABASE_URL").orEmpty()).trim()
        val key = get("cloud.key", System.getenv("CHICKEN_SUPABASE_PUBLISHABLE_KEY").orEmpty()).trim()
        return if (url.isBlank() || key.isBlank()) null else runCatching { SupabaseConfig(url, key) }.getOrNull()
    }
}

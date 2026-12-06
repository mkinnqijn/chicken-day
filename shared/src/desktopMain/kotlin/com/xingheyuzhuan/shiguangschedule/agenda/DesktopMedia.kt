package com.xingheyuzhuan.shiguangschedule.agenda
import org.jetbrains.skia.Image
import com.xingheyuzhuan.shiguangschedule.windows.WindowsRuntime
import kotlinx.coroutines.*
import javax.sound.sampled.*
import java.nio.file.Files
import java.io.File
import java.util.Base64

internal suspend fun recognizeAgendaImage(source: File): String = withContext(Dispatchers.IO) {
    val file = Files.createTempFile("chickenday-ocr-", ".png")
    try {
        Image.makeFromEncoded(source.readBytes()).use { img ->
            requireNotNull(img.encodeToData()).use { Files.write(file,it.bytes) }
        }
        WindowsRuntime.invoke("ocr",file.toString())
    } finally { Files.deleteIfExists(file) }
}
internal fun playCompletionSound() {
    kotlin.concurrent.thread(isDaemon = true) {
        runCatching {
            val source = requireNotNull(WindowsRuntime::class.java.getResource("/agenda-complete.wav"))
            AudioSystem.getAudioInputStream(source).use { input ->
                val clip = AudioSystem.getClip()
                clip.addLineListener { if (it.type == LineEvent.Type.STOP) clip.close() }
                clip.open(input)
                clip.start()
            }
        }
    }
}

internal suspend fun asDataUrl(file: File): String = withContext(Dispatchers.IO) {
    val bytes = file.readBytes()
    val type = when {
        bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte() -> "jpeg"
        bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes.decodeToString(1, 4) == "PNG" -> "png"
        bytes.size >= 12 && bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP" -> "webp"
        bytes.size >= 6 && bytes.decodeToString(0, 6) in setOf("GIF87a", "GIF89a") -> "gif"
        else -> error("Unsupported image format")
    }
    "data:image/$type;base64," + Base64.getEncoder().encodeToString(bytes)
}

internal fun com.nevoit.cresto.data.utils.EventItem.toDraft(groups: List<com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaGroup>) =
    com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft(
        title = title, dueDate = date.takeIf { runCatching { java.time.LocalDate.parse(it) }.isSuccess },
        startTime = startTime?.takeIf { runCatching { java.time.LocalTime.parse(it) }.isSuccess },
        endTime = endTime?.takeIf { runCatching { java.time.LocalTime.parse(it) }.isSuccess },
        location = location.orEmpty(), groupId = groups.firstOrNull { it.name == group }?.id,
        reminder = reminderMode?.takeIf { it in setOf("BeforeStart","BeforeDueDate") }?.let {
            com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaReminder(it,reminderOffsetMinutes?.toLong(),reminderDayOffset?.toLong(),reminderTime)
        })

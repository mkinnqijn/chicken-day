package com.xingheyuzhuan.shiguangschedule.agenda
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.Image
import com.xingheyuzhuan.shiguangschedule.windows.WindowsRuntime
import kotlinx.coroutines.*
import javax.sound.sampled.*
import java.nio.file.Files

internal suspend fun recognizeAgendaImage(bitmap: ImageBitmap): String = withContext(Dispatchers.IO) {
    val file = Files.createTempFile("chickenday-ocr-", ".png")
    try {
        Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { img ->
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

internal suspend fun asDataUrl(bitmap: ImageBitmap): String = withContext(Dispatchers.IO) {
    Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
        requireNotNull(image.encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG,82)).use {
            "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(it.bytes)
        }
    }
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

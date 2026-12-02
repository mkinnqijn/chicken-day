package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal fun agendaDraftFromText(input: String, today: LocalDate): DesktopTodoDraft {
    val text = input.trim().take(40_000)
    val dates = explicitDate.findAll(text).mapNotNull { match ->
        runCatching {
            LocalDate(match.groupValues[1].toIntOrNull() ?: today.year,
                match.groupValues[2].toInt(), match.groupValues[3].toInt())
        }.getOrNull()
    }.distinct().toList()
    val due = dates.firstOrNull() ?: relativeDay.find(text)?.let {
        today.plus(when (it.value) {
            "今天", "今日" -> 0
            "明天", "明日" -> 1
            else -> 2
        }, DateTimeUnit.DAY)
    }
    val clocks = writtenTime.findAll(text).mapNotNull { match ->
        runCatching { LocalTime(match.groupValues[1].toInt(), match.groupValues[2].toInt()) }.getOrNull()
    }.toList()
    val title = text.lineSequence()
        .map { line -> explicitDate.replace(writtenTime.replace(relativeDay.replace(line, ""), ""), "") }
        .map { it.trim(' ', '，', '、', '：', ':', '。', '；', '-', '—', '至') }
        .firstOrNull { it.isNotBlank() } ?: text.lineSequence().firstOrNull().orEmpty()
    val startTime = clocks.firstOrNull()
    val endDate = dates.getOrNull(1)?.takeIf { due != null && it >= due }
    val endTime = clocks.getOrNull(1)?.takeIf {
        startTime == null || it >= startTime || endDate != null && endDate != due
    }
    return DesktopTodoDraft(title.take(100), due?.toString(), endDate?.toString(), startTime?.toString().takeIf { due != null },
        endTime?.toString().takeIf { due != null }, notes = text.takeIf { it != title }.orEmpty())
}

private val explicitDate = Regex("""(?:(\d{4})[-/年.])?(\d{1,2})[-/月.](\d{1,2})(?:日|号)?""")
private val writtenTime = Regex("""(?<!\d)(\d{1,2})[：:](\d{2})(?!\d)""")
private val relativeDay = Regex("今天|今日|明天|明日|后天|後天")

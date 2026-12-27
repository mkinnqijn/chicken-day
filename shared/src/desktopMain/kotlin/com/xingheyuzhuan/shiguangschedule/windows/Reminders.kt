package com.xingheyuzhuan.shiguangschedule.windows

import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.agenda.agendaMorningReminderTime
import com.xingheyuzhuan.shiguangschedule.data.db.widget.WidgetCourse
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import kotlinx.serialization.json.*
import java.time.*
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow

private val notificationProfile: String by lazy {
    val path = dataRoot.toRealPath().toString().lowercase(Locale.ROOT)
    val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
    Base64.getUrlEncoder().withoutPadding().encodeToString(digest).take(6)
}

private val illegalXmlControlChars = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")

internal data class Reminder(val target: String, val title: String, val detail: String, val time: Instant,
    val persistent: Boolean = false, val strong: Boolean = false) {
    private fun xml(value: String) = value
        .replace(illegalXmlControlChars, "")
        .replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
    fun payload(): JsonObject {
        val uri = "chickenday://"
        val open = uri + "open/" + target
        fun action(label: String, verb: String) = "<action content=\"$label\" activationType=\"protocol\" arguments=\"${xml(uri+verb+"/"+target)}\"/>"
        val actions = action("延后 10 分钟","snooze") + if (target.startsWith("todo/")) action("标记完成","complete") else ""
        val scenario = if (persistent) " scenario=\"reminder\"" else ""
        val audio = if (strong) "<audio src=\"ms-winsoundevent:Notification.Reminder\"/>" else ""
        val document = "<toast$scenario activationType=\"protocol\" launch=\"${xml(open)}\"><visual><binding template=\"ToastGeneric\"><text>${xml(title)}</text><text>${xml(detail)}</text></binding></visual><actions>$actions</actions>$audio</toast>"
        val hash = MessageDigest.getInstance("SHA-256").digest((document + time.epochSecond).toByteArray())
        val id = notificationProfile + Base64.getUrlEncoder().withoutPadding().encodeToString(hash).take(9)
        return buildJsonObject { put("id",id); put("time",time.epochSecond); put("xml",document) }
    }
}

internal object Reminders {
    val error = MutableStateFlow("")
    fun todoTime(todo: DesktopTodo, zone: ZoneId): Instant? = runCatching {
        val reminder = todo.draft.reminder ?: return null
        val start = LocalDate.parse(todo.dueDate ?: return null)
        when(reminder.mode) {
            "BeforeStart" -> start.atTime(LocalTime.parse(todo.startTime ?: return null)).atZone(zone).toInstant()
                .minusSeconds(60 * (reminder.offsetMinutes ?: 0).coerceIn(0,525600))
            "BeforeDueDate" -> (todo.endDate?.let(LocalDate::parse) ?: start).minusDays((reminder.dayOffset ?: 0).coerceIn(0,366))
                .atTime(LocalTime.parse(reminder.time ?: agendaMorningReminderTime)).atZone(zone).toInstant()
            else -> null
        }
    }.getOrNull()
    // A placeholder snapshot must never clear notifications already registered with Windows.
    fun whenLoaded(snapshot: DesktopAgendaSnapshot, courses: List<WidgetCourse>?, settings: AppSettingsModel?,
                   zone: ZoneId = ZoneId.systemDefault()): List<Reminder>? {
        if (!snapshot.loaded || courses == null || settings == null) return null
        return wanted(snapshot.visibleTodos(), courses, settings, zone = zone)
    }

    fun wanted(todos: List<DesktopTodo>, courses: List<WidgetCourse>, settings: AppSettingsModel,
        now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): List<Reminder> {
        if (WindowsPrefs.getBoolean("paused", false)) return emptyList()
        val rows = mutableListOf<Reminder>()
        fun add(target: String, title: String, body: String, at: Instant?, options: DesktopAgendaReminder? = null) {
            val snooze = WindowsPrefs.get("snooze.$target","").toLongOrNull()?.let(Instant::ofEpochSecond)
            val effective = snooze?.takeIf { it > now } ?: at ?: return
            if (effective > now) rows += Reminder(target,title,body,effective,options?.persistent == true,options?.strong == true)
        }
        todos.filter { !it.completed && !it.deleted && it.draft.reminder != null }.forEach { add("todo/${it.id}",it.title,it.location.ifBlank { it.notes.ifBlank { "待办提醒" } },todoTime(it,zone),it.draft.reminder) }
        if (settings.reminderEnabled) courses.filterNot { it.isSkipped }.forEach {
            val time = runCatching { LocalDateTime.parse(it.date+"T"+it.startTime).atZone(zone).toInstant().minusSeconds(60L*settings.remindBeforeMinutes) }.getOrNull()
            add("course/"+it.id,it.name,listOf(it.startTime,it.position).filter(String::isNotBlank).joinToString(" · "),time)
        }
        return rows.sortedBy { it.time }.take(256)
    }
    private val applyLock = Any()
    fun apply(rows: List<Reminder>) = synchronized(applyLock) {
        val batch = buildJsonObject {
            put("profile", notificationProfile)
            put("rows", JsonArray(rows.map(Reminder::payload)))
        }
        WindowsRuntime.invoke("schedule", batch.toString())
    }
}

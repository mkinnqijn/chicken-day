package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaReminder
import com.xingheyuzhuan.shiguangschedule.cloud.IosSubTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Hidden picker values stay in the editor only, never in a saved or exported task. */
@ConsistentCopyVisibility
internal data class IosEditorSchedule private constructor(
    val dueDate: String?,
    private val lastDate: String?,
    private val from: String?,
    private val until: String?,
    val reminder: IosEditorReminder,
    val multiDay: Boolean = lastDate != null,
    val allDay: Boolean = from == null && until == null,
    val range: Boolean = until != null
) {
    constructor(draft: IosTodoDraft) : this(
        draft.dueDate, draft.endDate, draft.startTime, draft.endTime, IosEditorReminder(draft.reminder)
    )

    val endDate get() = lastDate.takeIf { multiDay }
    val startTime get() = from.takeUnless { allDay }
    val endTime get() = until.takeIf { range && !allDay }
    val date get() = dueDate?.agendaDate()
    fun shownStart(fallback: LocalTime) = from ?: fallback.toString().takeIf { allDay }
    val validRange: Boolean get() {
        val first = date ?: return dueDate == null && endDate == null && startTime == null && endTime == null
        val last = endDate?.let { it.agendaDate() ?: return false } ?: first
        val start = startTime?.let { it.editorTime() ?: return false }
        val end = endTime?.let { it.editorTime() ?: return false }
        // An imported deadline without a start time must survive edits to other fields.
        return last >= first && (last > first || start == null || end == null || end >= start)
    }

    fun selectDate(selected: LocalDate?): IosEditorSchedule {
        if (selected == null) return IosEditorSchedule(null, null, null, null, reminder.copy(mode = null))
        return copy(dueDate = selected.toString(), lastDate = lastDate?.let {
            maxOf(it.agendaDate() ?: selected, selected).toString()
        })
    }

    fun selectLastDate(selected: LocalDate, today: LocalDate): IosEditorSchedule {
        val first = date ?: today
        return copy(dueDate = first.toString(), lastDate = maxOf(first, selected).toString(), multiDay = true)
    }

    fun multiDay(enabled: Boolean, today: LocalDate) =
        if (enabled) selectLastDate(lastDate?.agendaDate() ?: date ?: today, today)
        else copy(multiDay = false)

    fun allDay(enabled: Boolean, today: LocalDate, fallback: LocalTime) =
        if (enabled) copy(allDay = true, range = false, reminder = reminder.withoutStart())
        else copy(dueDate = dueDate ?: today.toString(), allDay = false, from = from ?: fallback.toString())

    fun range(enabled: Boolean, today: LocalDate, fallback: LocalTime): IosEditorSchedule {
        val timed = allDay(false, today, fallback)
        if (!enabled) return timed.copy(range = false)
        val start = timed.startTime?.editorTime() ?: fallback
        val end = until?.editorTime()?.takeIf { it >= start || (multiDay && lastDate != timed.dueDate) }
            ?: if (start.hour == 23) maxOf(start, LocalTime(23, 59)) else LocalTime(start.hour + 1, start.minute)
        return timed.copy(until = end.toString(), range = true)
    }

    fun selectStart(value: String?, today: LocalDate) =
        if (value == null) copy(from = null, allDay = !range, reminder = reminder.withoutStart())
        else copy(dueDate = dueDate ?: today.toString(), allDay = false, from = value)

    fun selectEnd(value: String?, today: LocalDate) =
        if (value == null) copy(until = null, range = false, allDay = startTime == null)
        else copy(dueDate = dueDate ?: today.toString(), allDay = false, range = true, until = value)

    fun withReminder(value: IosEditorReminder, today: LocalDate) = copy(
        reminder = value, dueDate = dueDate ?: today.toString().takeIf { value.mode != null }
    )

    fun applyTo(draft: IosTodoDraft) = draft.copy(
        dueDate = date?.toString(), endDate = endDate?.agendaDate()?.toString(),
        startTime = startTime?.editorTime()?.toString(), endTime = endTime?.editorTime()?.toString(),
        reminder = reminder.toReminder()
    )
}

internal fun roundedEditorStart(now: LocalTime) =
    LocalTime((now.hour + if (now.minute >= 30) 1 else 0).coerceAtMost(23), 0)

internal fun String.editorTime(): LocalTime? = runCatching { LocalTime.parse(trim()) }.getOrNull()

internal data class IosEditorReminder(
    val mode: String?,
    val minutes: String,
    val days: String,
    val time: String,
    val persistent: Boolean,
    val strong: Boolean
) {
    constructor(initial: IosAgendaReminder?) : this(
        initial?.mode, initial?.offsetMinutes?.toString() ?: "10", initial?.dayOffset?.toString() ?: "0",
        initial?.time ?: agendaMorningReminderTime, initial?.persistent == true, initial?.strong == true
    )

    fun withoutStart() = if (mode == "BeforeStart") copy(mode = null) else this
    fun beforeStart(offset: Int) = copy(mode = "BeforeStart", minutes = offset.toString())
    fun morning() = copy(mode = "BeforeDueDate", days = "0", time = agendaMorningReminderTime)
    fun validFor(schedule: IosEditorSchedule): Boolean = when (mode) {
        null -> true
        "BeforeStart" -> schedule.date != null && schedule.startTime?.editorTime() != null &&
            minutes.toLongOrNull()?.let { it in 0L..10_080L } == true
        "BeforeDueDate" -> schedule.date != null && time.editorTime() != null &&
            days.toLongOrNull()?.let { it in 0L..366L } == true
        else -> false
    }

    fun toReminder() = when (mode) {
        "BeforeStart" -> IosAgendaReminder(mode, offsetMinutes = minutes.toLongOrNull(),
            persistent = persistent, strong = strong)
        "BeforeDueDate" -> IosAgendaReminder(mode, dayOffset = days.toLongOrNull(),
            time = time.editorTime()?.toString(), persistent = persistent, strong = strong)
        else -> null
    }
}

/** Both swipe actions and checkbox changes are reversible until the parent is saved. */
internal data class IosEditorChildren(
    val text: Map<Long, String>,
    val additions: String,
    val checked: Map<Long, Boolean> = emptyMap(),
    val promoted: Set<Long> = emptySet(),
    val removed: Set<Long> = emptySet(),
    private val originalText: Map<Long, String> = text
) {
    constructor(rows: List<IosSubTodo>, additions: List<String>) : this(
        rows.associate { it.id to it.description }, additions.joinToString("\n")
    )

    fun check(id: Long, value: Boolean, original: Boolean) =
        copy(checked = if (value == original) checked - id else checked + (id to value))

    fun promote(id: Long) = if (text[id].isNullOrBlank()) this
        else copy(promoted = promoted + id, removed = removed - id)

    fun remove(id: Long) = copy(removed = removed + id, promoted = promoted - id)
    fun undo(id: Long) = copy(removed = removed - id, promoted = promoted - id)

    fun edits() = AgendaChildEdits(
        text = buildMap {
            for ((id, title) in this@IosEditorChildren.text) {
                // Leave untouched rows out so a concurrent update is not overwritten.
                if (id in removed) put(id, emptyList())
                else if (id in promoted || title != originalText[id]) put(id, listOf(title))
            }
            put(null, additions.lines())
        },
        checked = checked.filterKeys { it !in removed && !text[it].isNullOrBlank() },
        promoted = promoted
    )
}

package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.AgendaTodo
import org.jetbrains.compose.resources.DrawableResource
import shiguangschedule.shared.generated.resources.*

internal enum class AgendaSort(val icon: DrawableResource) {
    Created(Res.drawable.agenda_rank),
    Due(Res.drawable.agenda_calendar),
    Flag(Res.drawable.agenda_flag),
    Title(Res.drawable.agenda_character)
}

internal fun sortAgendaRows(
    rows: List<AgendaTodo>, option: AgendaSort, descending: Boolean,
    compareTitle: (String, String) -> Int
): List<AgendaTodo> {
    fun <T : Comparable<T>> ordered(a: T, b: T) = if (descending) b.compareTo(a) else a.compareTo(b)
    return rows.sortedWith { a, b ->
        if (a.draft.pinned != b.draft.pinned) return@sortedWith b.draft.pinned.compareTo(a.draft.pinned)
        if (a.completed != b.completed) return@sortedWith a.completed.compareTo(b.completed)
        if (a.completed) return@sortedWith compareValues(b.completedAt, a.completedAt)

        val optionResult = when (option) {
            AgendaSort.Created -> 0
            AgendaSort.Due -> when {
                a.dueDate == null && b.dueDate == null -> 0
                a.dueDate == null -> 1
                b.dueDate == null -> -1
                else -> ordered(a.dueDate.orEmpty(), b.dueDate.orEmpty()).takeUnless { it == 0 }
                    ?: ordered(a.startTime ?: a.endTime ?: "00:00", b.startTime ?: b.endTime ?: "00:00")
            }
            AgendaSort.Flag -> when {
                a.draft.flag == b.draft.flag -> 0
                a.draft.flag == 0L -> 1
                b.draft.flag == 0L -> -1
                else -> ordered(b.draft.flag, a.draft.flag)
            }
            AgendaSort.Title -> compareTitle(a.title, b.title)
                .let { if (descending) -it else it }
        }
        optionResult.takeUnless { it == 0 }
            ?: ordered(a.createdAt, b.createdAt).takeUnless { it == 0 }
            ?: ordered(a.id, b.id)
    }
}

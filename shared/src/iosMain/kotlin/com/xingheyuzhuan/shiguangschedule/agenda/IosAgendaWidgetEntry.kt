package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft

// Each delivery has its own identity, including repeated taps on the same URL.
internal sealed interface IosAgendaWidgetOpen {
    class Add : IosAgendaWidgetOpen
    class Todo(val id: Long) : IosAgendaWidgetOpen
}

internal data class IosAgendaListFilter(
    val groupId: Long?,
    val onlyUngrouped: Boolean,
    val query: String
) {
    private fun includesGroup(id: Long?) =
        if (onlyUngrouped) id == null else groupId == null || id == groupId

    private fun includesTitle(title: String) =
        query.isBlank() || title.contains(query.trim(), ignoreCase = true)

    fun includes(draft: IosTodoDraft) = includesGroup(draft.groupId) && includesTitle(draft.title)

    // Widget quick-add is intentionally ungrouped by default. Keep existing filters
    // unless they would hide the just-committed task.
    fun revealing(draft: IosTodoDraft) = copy(
        groupId = groupId.takeIf { includesGroup(draft.groupId) },
        onlyUngrouped = onlyUngrouped && includesGroup(draft.groupId),
        query = query.takeIf { includesTitle(draft.title.trim()) }.orEmpty()
    )
}

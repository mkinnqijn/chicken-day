package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft

internal val desktopFlagLabels = listOf("无", "红", "橙", "黄", "绿", "蓝", "紫", "灰")

/** Search, select all and both ways of starting a draft share the same group scope. */
internal data class DesktopAgendaFilter(val groupId: Long?, val ungrouped: Boolean, val query: String) {
    fun includes(row: DesktopTodo): Boolean {
        val groupMatches = if (ungrouped) row.draft.groupId == null
            else groupId == null || row.draft.groupId == groupId
        return groupMatches && row.title.contains(query, ignoreCase = true)
    }

    fun newDraft(date: String) = DesktopTodoDraft(dueDate = date, groupId = groupId.takeUnless { ungrouped })
}

internal fun DesktopTodo.matchesOverview(day: String, query: String): Boolean =
    covers(day) && (title.contains(query, true) ||
        listOfNotNull(location.takeIf(String::isNotBlank), group).joinToString(" · ").contains(query, true))

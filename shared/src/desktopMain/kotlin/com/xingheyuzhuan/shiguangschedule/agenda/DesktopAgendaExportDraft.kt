package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopSubTodo

internal fun DesktopTodo.forCalendar(draft: DesktopTodoDraft, edits: AgendaChildEdits) = copy(
    draft = draft,
    children = edits.preview(children, DesktopSubTodo::id, DesktopSubTodo::description, DesktopSubTodo::completed, ::DesktopSubTodo)
)

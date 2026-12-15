package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.IosSubTodo

internal fun IosTodo.forCalendar(draft: IosTodoDraft, edits: AgendaChildEdits) = copy(
    draft = draft,
    children = edits.preview(children, IosSubTodo::id, IosSubTodo::description, IosSubTodo::completed, ::IosSubTodo)
)

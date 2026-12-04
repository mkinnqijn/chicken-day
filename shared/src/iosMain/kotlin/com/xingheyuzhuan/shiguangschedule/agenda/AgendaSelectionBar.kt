package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import shiguangschedule.shared.generated.resources.*

@Composable
internal fun AgendaSelectionBar(
    trash: Boolean, rows: List<IosTodo>, background: Color,
    duplicate: () -> Unit, merge: () -> Unit, flag: (Long) -> Unit, calendar: () -> Unit,
    complete: () -> Unit, restore: () -> Unit, delete: () -> Unit
) {
    var more by remember { mutableStateOf(false) }
    var flags by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (trash) {
            AgendaIconButton(Res.drawable.agenda_arrow_counterclockwise, "恢复", { if (rows.isNotEmpty()) restore() }, background = background)
        } else {
            Box {
                AgendaIconButton(Res.drawable.agenda_ellipsis, "更多", { more = rows.isNotEmpty() }, background = background)
                DropdownMenu(more, { more = false }) {
                    AgendaMenuRow("复制", Res.drawable.agenda_duplicate) { more = false; duplicate() }
                    if (rows.size >= 2) AgendaMenuRow("合并", Res.drawable.agenda_combine_as_one) { more = false; merge() }
                }
            }
            Row(Modifier.background(background, CircleShape)) {
                Box {
                    AgendaIconButton(Res.drawable.agenda_flag, "标记", { flags = rows.isNotEmpty() })
                    DropdownMenu(flags, { flags = false }) {
                        listOf("红", "橙", "黄", "绿", "蓝", "紫", "灰", "无").forEachIndexed { index, label ->
                            val value = (index + 1) % 8
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = {
                                Icon(org.jetbrains.compose.resources.painterResource(if (value == 0) Res.drawable.agenda_flag else Res.drawable.agenda_flag_fill),
                                    null, Modifier.size(24.dp), tint = agendaFlagColors.getOrNull(value - 1) ?: MaterialTheme.colorScheme.onSurface)
                            }, onClick = { flags = false; flag(value.toLong()) })
                        }
                    }
                }
                AgendaIconButton(Res.drawable.agenda_calendar_add, "添加到系统日历", { if (rows.isNotEmpty()) calendar() })
                AgendaIconButton(Res.drawable.agenda_checkmark_circle, if (rows.isNotEmpty() && rows.all { it.completed }) "取消完成" else "完成",
                    { if (rows.isNotEmpty()) complete() })
            }
        }
        AgendaIconButton(Res.drawable.agenda_trash, if (trash) "彻底删除" else "删除", { if (rows.isNotEmpty()) delete() },
            background = background, tint = MaterialTheme.colorScheme.error)
    }
}

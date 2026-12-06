package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.AgendaTodo
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import shiguangschedule.shared.generated.resources.*

@Composable
internal fun AgendaSelectionBar(
    trash: Boolean, rows: List<AgendaTodo>, background: Color,
    duplicate: () -> Unit, merge: () -> Unit, flag: (Long) -> Unit, calendar: () -> Unit,
    complete: () -> Unit, restore: () -> Unit, delete: () -> Unit
) {
    var more by remember { mutableStateOf(false) }
    var flags by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (trash) {
            AgendaIconButton(Res.drawable.agenda_arrow_counterclockwise, stringResource(Res.string.ios_agenda_restore), { if (rows.isNotEmpty()) restore() }, background = background)
        } else {
            Box {
                AgendaIconButton(Res.drawable.agenda_ellipsis, stringResource(Res.string.ios_agenda_more), { more = rows.isNotEmpty() }, background = background)
                DropdownMenu(more, { more = false }) {
                    AgendaMenuRow(stringResource(Res.string.action_copy), Res.drawable.agenda_duplicate) { more = false; duplicate() }
                    if (rows.size >= 2) AgendaMenuRow(stringResource(Res.string.ios_agenda_merge), Res.drawable.agenda_combine_as_one) { more = false; merge() }
                }
            }
            Row(Modifier.background(background, CircleShape)) {
                Box {
                    AgendaIconButton(Res.drawable.agenda_flag, stringResource(Res.string.ios_agenda_flag), { flags = rows.isNotEmpty() })
                    DropdownMenu(flags, { flags = false }) {
                        val colors = stringArrayResource(Res.array.ios_agenda_flag_colors)
                        (1..7).plus(0).forEach { value ->
                            DropdownMenuItem(text = { Text(colors[value]) }, leadingIcon = {
                                Icon(org.jetbrains.compose.resources.painterResource(if (value == 0) Res.drawable.agenda_flag else Res.drawable.agenda_flag_fill),
                                    null, Modifier.size(24.dp), tint = agendaFlagColors.getOrNull(value - 1) ?: MaterialTheme.colorScheme.onSurface)
                            }, onClick = { flags = false; flag(value.toLong()) })
                        }
                    }
                }
                AgendaIconButton(Res.drawable.agenda_calendar_add, stringResource(Res.string.ios_agenda_sync_calendar), { if (rows.isNotEmpty()) calendar() })
                AgendaIconButton(Res.drawable.agenda_checkmark_circle, stringResource(if (rows.isNotEmpty() && rows.all { it.completed }) Res.string.ios_agenda_mark_incomplete else Res.string.ios_agenda_done),
                    { if (rows.isNotEmpty()) complete() })
            }
        }
        AgendaIconButton(Res.drawable.agenda_trash, stringResource(if (trash) Res.string.ios_agenda_permanent_delete_action else Res.string.ios_agenda_remove), { if (rows.isNotEmpty()) delete() },
            background = background, tint = MaterialTheme.colorScheme.error)
    }
}

package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.datetime.number
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import shiguangschedule.shared.generated.resources.*
import kotlin.math.roundToInt

internal enum class AgendaSort(val label: String, val icon: DrawableResource) {
    Created("默认", Res.drawable.agenda_rank),
    Due("日期", Res.drawable.agenda_calendar),
    Flag("标记", Res.drawable.agenda_flag),
    Title("标题", Res.drawable.agenda_character)
}

internal fun sortAgendaRows(rows: List<DesktopTodo>, option: AgendaSort, descending: Boolean): List<DesktopTodo> {
    val collator = if (option == AgendaSort.Title) java.text.Collator.getInstance(java.util.Locale.SIMPLIFIED_CHINESE) else null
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
            AgendaSort.Title -> requireNotNull(collator).compare(a.title, b.title)
                .let { if (descending) -it else it }
        }
        optionResult.takeUnless { it == 0 }
            ?: ordered(a.createdAt, b.createdAt).takeUnless { it == 0 }
            ?: ordered(a.id, b.id)
    }
}

@Composable
internal fun AgendaIconButton(
    icon: DrawableResource,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = Color.Transparent,
    tint: Color = MaterialTheme.colorScheme.primary
) {
    Box(
        modifier.size(48.dp).clip(CircleShape).background(background)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), label, Modifier.size(32.dp), tint = tint)
    }
}

@Composable
internal fun AgendaSearch(query: String, onChange: (String) -> Unit, close: () -> Unit) {
    val color = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    Row(
        Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(color.surface)
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(Res.drawable.agenda_magnifying_glass), null, Modifier.size(28.dp), tint = color.primary)
        BasicTextField(
            value = query,
            onValueChange = onChange,
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp).focusRequester(focus),
            textStyle = TextStyle(color = color.onSurface, fontSize = 16.sp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            cursorBrush = SolidColor(color.primary),
            decorationBox = { input ->
                if (query.isEmpty()) Text("搜索当前列表", fontSize = 16.sp, color = color.onSurfaceVariant)
                input()
            }
        )
        Icon(
            painterResource(Res.drawable.agenda_cross), "关闭搜索",
            Modifier.size(24.dp).clip(CircleShape).clickable(role = Role.Button, onClick = close), tint = color.primary
        )
    }
}

@Composable
internal fun AgendaSortPopup(
    sort: AgendaSort,
    descending: Boolean,
    changeSort: (AgendaSort) -> Unit,
    changeDirection: (Boolean) -> Unit,
    close: () -> Unit
) {
    val color = MaterialTheme.colorScheme
    Popup(
        alignment = Alignment.TopStart,
        offset = with(LocalDensity.current) { IntOffset(0, 52.dp.roundToPx()) },
        onDismissRequest = close,
        properties = PopupProperties(focusable = true)
    ) {
        Column(Modifier.width(192.dp).clip(RoundedCornerShape(24.dp)).background(color.surfaceContainerHigh)
            .border(1.dp, color.outlineVariant, RoundedCornerShape(24.dp)).padding(6.dp)) {
            AgendaSort.entries.forEach { entry ->
                AgendaMenuRow(entry.label, entry.icon, sort == entry) { changeSort(entry); close() }
            }
            Spacer(Modifier.padding(horizontal = 8.dp).fillMaxWidth().height(1.dp).background(color.outlineVariant))
            AgendaMenuRow("升序", Res.drawable.agenda_chevron_up, !descending) { changeDirection(false); close() }
            AgendaMenuRow("降序", Res.drawable.agenda_chevron_down, descending) { changeDirection(true); close() }
        }
    }
}

@Composable
internal fun AgendaMenuRow(label: String, icon: DrawableResource, selected: Boolean = false, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = color.onSurface)
        Text(label, Modifier.weight(1f).padding(start = 8.dp), fontSize = 16.sp)
        if (selected) Icon(painterResource(Res.drawable.agenda_checkmark), "已选中", Modifier.size(20.dp), tint = color.primary)
    }
}

@Composable
internal fun AgendaGroupBar(
    groups: List<DesktopAgendaGroup>,
    currentFilter: Long?,
    onFilter: (Long?) -> Unit,
    onFolders: () -> Unit
) {
    val color = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(64.dp, 38.dp).clip(CircleShape).background(color.surface)
                .clickable(role = Role.Button, onClick = onFolders),
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(Res.drawable.agenda_folder), "待办分组", Modifier.size(28.dp), tint = color.onSurface)
        }
        Spacer(Modifier.width(8.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 12.dp)
        ) {
            item { AgendaGroupChip("全部", currentFilter == null) { onFilter(null) } }
            item { AgendaGroupChip("未分组", currentFilter == 0L) { onFilter(0L) } }
            items(groups, key = { it.id }) { group ->
                AgendaGroupChip(group.name, currentFilter == group.id) { onFilter(group.id) }
            }
        }
    }
}

@Composable
private fun AgendaGroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme
    val background by animateColorAsState(if (selected) color.primary else color.surface, tween(100))
    val foreground by animateColorAsState(if (selected) color.onPrimary else color.onSurface, tween(100))
    Box(
        Modifier.heightIn(min = 38.dp).clip(CircleShape).background(background)
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 16.sp, lineHeight = 22.sp, color = foreground, maxLines = 1)
    }
}

@Composable
internal fun AgendaSectionHeader(title: String, expanded: Boolean = true, toggle: (() -> Unit)? = null) {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f)
    val rotation by animateFloatAsState(if (expanded) 90f else 180f, tween(200))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            .then(if (toggle == null) Modifier else Modifier.clickable(onClick = toggle))
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, color = color, fontSize = 15.sp, lineHeight = 14.sp)
        if (toggle != null) Icon(
            painterResource(Res.drawable.agenda_forward_nav), if (expanded) "折叠" else "展开",
            Modifier.size(20.dp).rotate(rotation), tint = color
        )
    }
}

@Composable
internal fun AgendaHomeCard(
    item: DesktopTodo,
    selected: Boolean?,
    today: LocalDate,
    now: LocalTime,
    markToday: Boolean,
    markOverdue: Boolean,
    openSwipe: Long?,
    onSwipeChange: (Long?) -> Unit,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    onComplete: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onPin: () -> Unit,
    showDate: Boolean = true,
    onDeleteSeries: (() -> Unit)? = null
) {
    val color = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val actionsWidth = with(LocalDensity.current) { 112.dp.toPx() }
    var drag by remember { mutableFloatStateOf(0f) }
    val targetOffset = if (openSwipe == item.id) -actionsWidth else 0f
    val animatedOffset by animateFloatAsState(targetOffset, tween(180))
    val textColor = color.onSurface.copy(alpha = if (item.completed) .4f else 1f)
    val metadataColor = color.onSurface.copy(alpha = .4f)
    val due = remember(item, today, now, markToday, markOverdue) {
        agendaDateLabel(item, today, now, markToday, markOverdue)
    }

    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(shape)) {
        if (animatedOffset != 0f || drag != 0f) {
            Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.End) {
                AgendaSwipeAction(
                    if (item.draft.pinned) Res.drawable.agenda_pin_slash else Res.drawable.agenda_pin,
                    if (item.draft.pinned) "取消置顶" else "置顶", color.primary, onPin
                )
                AgendaSwipeAction(Res.drawable.agenda_trash, "删除", color.error, onDelete)
            }
        }
        Row(
            Modifier.offset { IntOffset((animatedOffset + drag).coerceIn(-actionsWidth, 0f).roundToInt(), 0) }
                .fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(color.surface)
                .then(if (selected == true) Modifier.border(3.dp, color.primary, shape) else Modifier)
                .then(if (selected != null) Modifier else Modifier.pointerInput(openSwipe, actionsWidth) {
                    detectHorizontalDragGestures(
                        onDragCancel = { drag = 0f },
                        onDragEnd = {
                            if (drag < -actionsWidth / 3f) onSwipeChange(item.id)
                            if (drag > actionsWidth / 3f) onSwipeChange(null)
                            drag = 0f
                        }
                    ) { change, amount ->
                        change.consume()
                        drag = (drag + amount).coerceIn(-actionsWidth, actionsWidth)
                    }
                })
                .combinedClickable(onLongClick = onLongClick, onClick = {
                    if (openSwipe == item.id) onSwipeChange(null) else onOpen()
                }).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AgendaCheckbox(item.completed, enabled = selected == null, onChecked = onComplete)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.draft.pinned) Icon(
                        painterResource(Res.drawable.agenda_pin_fill), "置顶", Modifier.size(18.dp), tint = textColor
                    )
                    Text(item.title, fontSize = 16.sp, lineHeight = 20.sp, color = textColor,
                        textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None)
                }
                val showDue = due != null && (showDate || due.kind == AgendaDateKind.Overdue)
                if (showDue || item.children.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (due != null && showDue) AgendaMetadata(
                            Res.drawable.agenda_calendar, due.label,
                            when (due.kind) {
                                AgendaDateKind.Overdue -> color.error
                                AgendaDateKind.Today -> Color(0xFFF0B100)
                                AgendaDateKind.Normal -> metadataColor
                            },
                            Modifier.weight(1f, fill = false)
                        )
                        if (showDue && item.children.isNotEmpty()) Text("·", color = metadataColor, fontSize = 14.sp)
                        if (item.children.isNotEmpty()) AgendaMetadata(
                            Res.drawable.agenda_mini_checkmark_seal,
                            "${item.children.count { it.completed }}/${item.children.size}", metadataColor
                        )
                    }
                }
                if (item.location.isNotBlank()) AgendaMetadata(
                    Res.drawable.agenda_location, item.location.trim(), metadataColor
                )
            }
            if (item.draft.flag != 0L) {
                Spacer(Modifier.width(12.dp))
                Icon(painterResource(Res.drawable.agenda_flag_fill), "标记", Modifier.size(24.dp),
                    tint = agendaFlagColors.getOrElse(item.draft.flag.toInt().minus(1)) { agendaFlagColors.last() })
            }
            if (selected == null) {
                var active by remember { mutableStateOf(false) }
                Box {
                    AgendaIconButton(Res.drawable.agenda_ellipsis, "待办操作", { active = true })
                    androidx.compose.material3.DropdownMenu(active, { active = false }) {
                        listOf("编辑" to onOpen, (if (item.draft.pinned) "取消置顶" else "置顶") to onPin,
                            "多选" to onLongClick, "删除" to onDelete).forEach { (label,action) ->
                            androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { active = false; action() })
                        }
                        if (onDeleteSeries != null) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("删除重复系列…") },
                                onClick = { active = false; onDeleteSeries() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgendaMetadata(icon: DrawableResource, label: String, tint: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
        Text(label, Modifier.padding(start = 2.dp), fontSize = 14.sp, lineHeight = 18.sp, color = tint,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AgendaSwipeAction(icon: DrawableResource, label: String, background: Color, action: () -> Unit) {
    Box(
        Modifier.width(56.dp).heightIn(min = 72.dp).background(background)
            .clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), label, Modifier.size(28.dp), tint = Color.White)
    }
}

@Composable
internal fun AgendaCheckbox(checked: Boolean, enabled: Boolean = true, onChecked: (Boolean) -> Unit) {
    val color = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (checked) color.primary else Color.Transparent, tween(150))
    val stroke by animateColorAsState(if (checked) Color.Transparent else color.onSurface.copy(alpha = .2f), tween(150))
    Box(
        Modifier.size(24.dp).clip(CircleShape).background(fill).border(2.dp, stroke, CircleShape)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChecked),
        contentAlignment = Alignment.Center
    ) {
        if (checked) Icon(painterResource(Res.drawable.agenda_checkbox_checkmark), null, Modifier.size(24.dp), tint = color.onPrimary)
    }
}

private val agendaFlagColors = listOf(
    Color(0xFFFB2C36), Color(0xFFFF6900), Color(0xFFF0B100), Color(0xFF00C950),
    Color(0xFF2B7FFF), Color(0xFFAD46FF), Color(0xFF6A7282)
)

private enum class AgendaDateKind { Normal, Today, Overdue }
private data class AgendaDateLabel(val label: String, val kind: AgendaDateKind)

private fun agendaDateLabel(item: DesktopTodo, today: LocalDate, now: LocalTime, markToday: Boolean, markOverdue: Boolean): AgendaDateLabel? {
    val start = item.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val end = item.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.takeIf { it > start } ?: start
    fun dateText(date: LocalDate): String {
        val datePart = "${date.month.number}/${date.day}"
        return if (date.year == today.year) datePart else "${date.year}/$datePart"
    }
    val firstTime = item.startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val lastTime = item.endTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    fun LocalTime.display() = toString().take(5)
    val time = if (firstTime != null && lastTime != null) "${firstTime.display()}-${lastTime.display()}"
        else (firstTime ?: lastTime)?.display()
    val range = start != end
    val date = if (range) "${dateText(start)}–${dateText(end)}" else dateText(start)
    val formatted = if (time == null) date else "$date $time"
    val overdueTime = (lastTime ?: firstTime)?.let { now > it } == true
    return when {
        item.completed -> AgendaDateLabel(formatted, AgendaDateKind.Normal)
        !range && start == today -> when {
            time == null -> if (markToday) AgendaDateLabel("今日到期", AgendaDateKind.Today)
                else AgendaDateLabel(date, AgendaDateKind.Normal)
            overdueTime -> AgendaDateLabel(
                if (markOverdue) "已逾期 · $time" else time,
                if (markOverdue) AgendaDateKind.Overdue else if (markToday) AgendaDateKind.Today else AgendaDateKind.Normal
            )
            firstTime != null && lastTime != null && now in firstTime..lastTime ->
                AgendaDateLabel("进行中 · $time", if (markToday) AgendaDateKind.Today else AgendaDateKind.Normal)
            else -> AgendaDateLabel(time, if (markToday) AgendaDateKind.Today else AgendaDateKind.Normal)
        }
        markOverdue && (end < today || range && end == today && overdueTime) ->
            AgendaDateLabel("已逾期 · $formatted", AgendaDateKind.Overdue)
        else -> AgendaDateLabel(formatted, AgendaDateKind.Normal)
    }
}

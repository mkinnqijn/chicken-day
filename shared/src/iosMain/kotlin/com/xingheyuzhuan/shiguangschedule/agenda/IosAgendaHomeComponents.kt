package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.localizedCompare
import shiguangschedule.shared.generated.resources.*

internal enum class AgendaSort(val label: StringResource, val icon: DrawableResource) {
    Created(Res.string.ios_agenda_sort_default, Res.drawable.agenda_rank),
    Due(Res.string.ios_agenda_date, Res.drawable.agenda_calendar),
    Flag(Res.string.ios_agenda_flag, Res.drawable.agenda_flag),
    Title(Res.string.ios_agenda_enter_title, Res.drawable.agenda_character)
}

internal fun sortAgendaRows(rows: List<IosTodo>, option: AgendaSort, descending: Boolean): List<IosTodo> {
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
            AgendaSort.Title -> NSString.create(string = a.title).localizedCompare(b.title).toInt()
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
    tint: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    iconSize: Dp = 32.dp
) {
    Box(
        modifier.size(48.dp).clip(CircleShape).background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), label, Modifier.size(iconSize), tint = tint)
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
        Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(agendaControlColor())
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(Res.drawable.agenda_magnifying_glass), null, Modifier.size(28.dp), tint = color.onSurfaceVariant)
        BasicTextField(
            value = query,
            onValueChange = onChange,
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp).focusRequester(focus),
            textStyle = TextStyle(color = color.onSurface, fontSize = 16.sp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            cursorBrush = SolidColor(color.primary),
            decorationBox = { input ->
                if (query.isEmpty()) Text(stringResource(Res.string.ios_agenda_search), fontSize = 16.sp, color = color.onSurfaceVariant)
                input()
            }
        )
        Icon(
            painterResource(Res.drawable.agenda_cross), stringResource(Res.string.ios_agenda_search_close),
            Modifier.size(24.dp).clip(CircleShape).clickable(role = Role.Button, onClick = close), tint = color.onSurfaceVariant
        )
    }
}

@Composable
internal fun AgendaSortPopup(
    open: Boolean,
    sort: AgendaSort,
    descending: Boolean,
    changeSort: (AgendaSort) -> Unit,
    changeDirection: (Boolean) -> Unit,
    close: () -> Unit
) {
    val color = MaterialTheme.colorScheme
    val visible = remember { MutableTransitionState(false) }.apply { targetState = open }
    if (!visible.currentState && !visible.targetState && visible.isIdle) return
    val transition = rememberTransition(visible, label = "Sort menu")
    val scale by transition.animateFloat(transitionSpec = {
        if (targetState) spring(.8f, 450f, .001f) else spring(.7f, 600f)
    }) { if (it) 1f else .4f }
    val alpha by transition.animateFloat { if (it) 1f else 0f }
    Popup(
        alignment = Alignment.TopStart,
        offset = with(LocalDensity.current) { IntOffset(44.dp.roundToPx(), 52.dp.roundToPx()) },
        onDismissRequest = close,
        properties = PopupProperties(focusable = true)
    ) {
        Column(Modifier.width(192.dp).graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = scale
            scaleY = scale
            this.alpha = alpha
        }.shadow(12.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))
            .background(color.surfaceContainerHigh)) {
            AgendaSort.entries.forEachIndexed { index, entry ->
                if (index != 0) AgendaDivider()
                AgendaMenuRow(stringResource(entry.label), entry.icon, sort == entry) { changeSort(entry); close() }
            }
            Spacer(Modifier.fillMaxWidth().height(6.dp).background(color.surfaceVariant))
            AgendaMenuRow(stringResource(Res.string.ios_agenda_sort_ascending), Res.drawable.agenda_chevron_up, !descending) { changeDirection(false); close() }
            AgendaDivider()
            AgendaMenuRow(stringResource(Res.string.ios_agenda_sort_descending), Res.drawable.agenda_chevron_down, descending) { changeDirection(true); close() }
        }
    }
}

@Composable
internal fun AgendaMenuRow(label: String, icon: DrawableResource, selected: Boolean = false, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(22.dp)) {
            if (selected) Icon(painterResource(Res.drawable.agenda_checkmark), stringResource(Res.string.ios_agenda_selected),
                Modifier.size(22.dp), tint = color.onSurface)
        }
        Text(label, Modifier.weight(1f).padding(horizontal = 6.dp), fontSize = 16.sp)
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = color.onSurface)
    }
}

@Composable
internal fun AgendaGroupBar(
    groups: List<IosAgendaGroup>,
    currentFilter: Long?,
    onFilter: (Long?) -> Unit,
    onFolders: () -> Unit
) {
    val color = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    LaunchedEffect(currentFilter) {
        val index = when (currentFilter) {
            null -> 0
            0L -> groups.size + 1
            else -> groups.indexOfFirst { it.id == currentFilter } + 1
        }
        if (list.layoutInfo.visibleItemsInfo.none { it.index == index } || list.firstVisibleItemIndex != index) {
            list.animateScrollToItem(index)
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(64.dp, 38.dp).clip(CircleShape).background(color.surface)
                .clickable(role = Role.Button, onClick = onFolders),
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(Res.drawable.agenda_folder), stringResource(Res.string.ios_agenda_groups), Modifier.size(28.dp), tint = color.onSurface)
        }
        Spacer(Modifier.width(8.dp))
        LazyRow(
            state = list,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 12.dp)
        ) {
            item { AgendaGroupChip(stringResource(Res.string.ios_agenda_all_groups), currentFilter == null) { onFilter(null) } }
            items(groups, key = { it.id }) { group ->
                AgendaGroupChip(group.name, currentFilter == group.id) { onFilter(group.id) }
            }
            item { AgendaGroupChip(stringResource(Res.string.ios_agenda_ungrouped), currentFilter == 0L) { onFilter(0L) } }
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
            painterResource(Res.drawable.agenda_forward_nav), if (expanded) stringResource(Res.string.ios_agenda_collapse) else stringResource(Res.string.ios_agenda_expand),
            Modifier.size(20.dp).rotate(rotation), tint = color
        )
    }
}

@Composable
internal fun AgendaHomeCard(
    item: IosTodo,
    selected: Boolean?,
    today: LocalDate,
    now: LocalTime,
    markToday: Boolean,
    markOverdue: Boolean,
    openSwipe: Long?,
    onSwipeChange: (Long?) -> Unit,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    onComplete: (Boolean, Offset) -> Unit,
    onDelete: () -> Unit,
    onPin: () -> Unit,
    allowPin: Boolean,
    showDate: Boolean = true
) {
    val color = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val selectionAlpha by animateFloatAsState(if (selected == true) 1f else 0f, tween(100))
    var center by remember { androidx.compose.runtime.mutableStateOf(Offset.Unspecified) }
    val textColor = color.onSurface
    val metadataColor = color.onSurface.copy(alpha = .4f)
    val due = agendaDateLabel(item, today, now, markToday, markOverdue)

    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(shape)) {
        AgendaSwipeRow(item.id, openSwipe, selected == null, item.draft.pinned, item.deleted, allowPin, onSwipeChange, onPin, onDelete) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 68.dp).clip(shape).background(color.surface)
                    .then(if (selectionAlpha > 0f) Modifier.border(3.dp, color.primary.copy(alpha = selectionAlpha), shape) else Modifier)
                    .combinedClickable(onLongClick = onLongClick, onClick = {
                        if (openSwipe == item.id) onSwipeChange(null) else onOpen()
                    }).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AgendaCheckbox(item.completed, enabled = selected == null && !item.deleted, onTapCenter = { center = it }) { onComplete(it, center) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (item.draft.pinned) Icon(
                            painterResource(Res.drawable.agenda_pin_fill), stringResource(Res.string.ios_agenda_pinned), Modifier.size(18.dp), tint = textColor
                        )
                        val strike = rememberAgendaStrike()
                        Text(item.title, modifier = Modifier.agendaStrike(strike, item.completed).testTag("agenda-todo-${item.id}"),
                            fontSize = 16.sp, lineHeight = 20.sp, color = textColor,
                            onTextLayout = { strike.layout = it })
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
                    Icon(painterResource(Res.drawable.agenda_flag_fill), stringResource(Res.string.ios_agenda_flag), Modifier.size(24.dp),
                        tint = agendaFlagColors.getOrElse(item.draft.flag.toInt().minus(1)) { agendaFlagColors.last() })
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

internal val agendaFlagColors = listOf(
    Color(0xFFFB2C36), Color(0xFFFF6900), Color(0xFFF0B100), Color(0xFF00C950),
    Color(0xFF2B7FFF), Color(0xFFAD46FF), Color(0xFF6A7282)
)

internal enum class AgendaDateKind { Normal, Today, Overdue }
internal data class AgendaDateLabel(val label: String, val kind: AgendaDateKind)

@Composable
internal fun agendaDateLabel(item: IosTodo, today: LocalDate, now: LocalTime, markToday: Boolean, markOverdue: Boolean): AgendaDateLabel? {
    val start = item.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val end = item.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.takeIf { it > start } ?: start
    fun dateText(date: LocalDate): String {
        val datePart = "${date.monthNumber}/${date.dayOfMonth}"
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
            time == null -> if (markToday) AgendaDateLabel(stringResource(Res.string.ios_agenda_due_today), AgendaDateKind.Today)
                else AgendaDateLabel(date, AgendaDateKind.Normal)
            overdueTime -> AgendaDateLabel(stringResource(Res.string.ios_agenda_overdue_at, time), AgendaDateKind.Overdue)
            firstTime != null && lastTime != null && now in firstTime..lastTime ->
                AgendaDateLabel(stringResource(Res.string.ios_agenda_in_progress_at, time), if (markToday) AgendaDateKind.Today else AgendaDateKind.Normal)
            else -> AgendaDateLabel(time, if (markToday) AgendaDateKind.Today else AgendaDateKind.Normal)
        }
        markOverdue && (end < today || range && end == today && overdueTime) ->
            AgendaDateLabel(stringResource(Res.string.ios_agenda_overdue_at, formatted), AgendaDateKind.Overdue)
        else -> AgendaDateLabel(formatted, AgendaDateKind.Normal)
    }
}

package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaReminder
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import com.xingheyuzhuan.shiguangschedule.cloud.RepeatEditScope
import com.xingheyuzhuan.shiguangschedule.ui.components.DatePickerModal
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import shiguangschedule.shared.generated.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IosAgendaEditor(
    item: IosTodo?,
    initial: IosTodoDraft,
    groups: List<IosAgendaGroup>,
    today: LocalDate,
    initialChildren: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSendCalendar: (() -> Unit)?,
    onCompleteChild: (Long, Boolean) -> Unit,
    onExtractText: () -> Unit,
    onExtractImage: () -> Unit,
    onSave: (IosTodoDraft, Map<Long?, List<String>>, RepeatEditScope) -> Unit
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var frequency by remember(initial) { mutableStateOf(initial.rule?.frequency) }
    var interval by remember(initial) { mutableStateOf(initial.rule?.interval ?: 1) }
    var weekdays by remember(initial) { mutableStateOf(initial.rule?.weekdays.orEmpty()) }
    var monthDays by remember(initial) { mutableStateOf(initial.rule?.monthDays.orEmpty()) }
    var months by remember(initial) { mutableStateOf(initial.rule?.months.orEmpty()) }
    var endsOn by remember(initial) { mutableStateOf(initial.rule?.end?.toString().orEmpty()) }
    var maxCount by remember(initial) { mutableStateOf(initial.rule?.count ?: 10) }
    var endMode by remember(initial) {
        mutableStateOf(when {
            initial.rule?.end != null -> RepeatEnd.Date
            initial.rule?.count != null -> RepeatEnd.Count
            else -> RepeatEnd.Never
        })
    }
    var strong by remember(initial) { mutableStateOf(initial.reminder?.strong == true) }
    var persistent by remember(initial) { mutableStateOf(initial.reminder?.persistent == true) }
    var chooseScope by remember { mutableStateOf(false) }
    var datePicker by remember { mutableStateOf<AgendaPickerRequest?>(null) }
    var timePicker by remember { mutableStateOf<AgendaPickerRequest?>(null) }

    var reminderMode by remember(initial) { mutableStateOf(initial.reminder?.mode) }
    var reminderOffset by remember(initial) {
        mutableStateOf((initial.reminder?.let { if (it.mode == "BeforeStart") it.offsetMinutes else it.dayOffset }
            ?: if (initial.reminder?.mode == "BeforeDueDate") 0 else 10).toString())
    }
    var reminderTime by remember(initial) { mutableStateOf(initial.reminder?.time ?: "09:00") }
    var children by remember(item?.id) {
        mutableStateOf(item?.children.orEmpty().associate { it.id to it.description })
    }
    var additionalChildren by remember(item?.id, initialChildren) { mutableStateOf(initialChildren.joinToString("\n")) }
    var advance by remember(item?.id) { mutableStateOf(item != null) }
    var flags by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    val startDate = draft.dueDate?.agendaDate()
    val endDate = draft.endDate?.agendaDate()
    val startTime = draft.startTime?.validTime()
    val endTime = draft.endTime?.validTime()
    val ruleEnd = endsOn.agendaDate().takeIf { endMode == RepeatEnd.Date }
    val anchor = initial.rule?.anchor ?: startDate ?: today
    val count = maxCount.takeIf { endMode == RepeatEnd.Count }
    val offset = reminderOffset.toLongOrNull()
    val reminderClock = reminderTime.validTime()
    val validRange = (draft.dueDate == null || startDate != null)
        && (draft.endDate == null || (startDate != null && endDate != null && endDate >= startDate))
        && (draft.startTime == null || (startDate != null && startTime != null))
        && (draft.endTime == null || (startDate != null && endTime != null))
        && (endDate != null && startDate != null && endDate > startDate || startTime == null || endTime == null || endTime >= startTime)
    val validRepeat = frequency == null || endMode != RepeatEnd.Date || (ruleEnd != null && ruleEnd >= anchor)
    val validReminder = when (reminderMode) {
        "BeforeStart" -> startDate != null && startTime != null && offset != null && offset in 0L..10_080L
        "BeforeDueDate" -> startDate != null && reminderClock != null && offset != null && offset in 0L..366L
        else -> true
    }

    val canSave = draft.title.isNotBlank() && validRange && validRepeat && validReminder
    val save: (RepeatEditScope) -> Unit = { editScope ->
        if (canSave) {
            val repeat = frequency?.let { selected ->
                AgendaRecurrence(selected, anchor, interval,
                    weekdays.takeIf { selected == AgendaFrequency.Weekly }.orEmpty(),
                    monthDays.takeIf { selected in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly) }.orEmpty(),
                    months.takeIf { selected == AgendaFrequency.Yearly }.orEmpty(), ruleEnd, count,
                    initial.rule?.createsNextOnCompletion ?: true)
            }
            val reminder = reminderMode?.let {
                IosAgendaReminder(it, offset.takeIf { _ -> it == "BeforeStart" },
                    offset.takeIf { _ -> it == "BeforeDueDate" },
                    reminderClock?.toString().takeIf { _ -> it == "BeforeDueDate" },
                    persistent = persistent, strong = strong)
            }
            val childEdits = children.mapKeys { it.key as Long? }.mapValues { listOf(it.value) } +
                (null to additionalChildren.lines())
            onSave(draft.copy(dueDate = startDate?.toString(), endDate = endDate?.toString(),
                startTime = startTime?.toString(), endTime = endTime?.toString(), rule = repeat, reminder = reminder), childEdits, editScope)
        }
    }
    val editorContent: @Composable (closeAfter: (() -> Unit) -> Unit) -> Unit = { close ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).imePadding()) {
            if (item == null) {
                var showInput by remember { mutableStateOf(false) }
                LaunchedEffect(advance) {
                    if (!advance) kotlinx.coroutines.delay(300)
                    showInput = !advance
                }
                val scale by animateFloatAsState(if (showInput) 1f else 0f,
                    if (showInput) spring(.8f, 300f, .001f) else tween(200))
                if (!advance || scale > .001f) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    .graphicsLayer { scaleX = scale; scaleY = scale; alpha = scale.coerceIn(0f, 1f) },
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f).height(48.dp)
                        .background(colors.surfaceVariant, RoundedCornerShape(12.dp))
                        .clickable(onClick = onExtractText).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart) {
                        Text("从文本中提取…", fontSize = 16.sp, color = colors.onSurfaceVariant)
                    }
                    AgendaIconButton(Res.drawable.agenda_photo, "从图像中提取", onExtractImage, background = colors.surface)
                }
            }
            Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                AgendaIconButton(Res.drawable.agenda_cross, "取消", { close(onDismiss) }, background = colors.surface)
                Text(if (item == null) "新建待办事项" else "待办详情", style = MaterialTheme.typography.titleLarge)
                AgendaIconButton(Res.drawable.agenda_checkmark, "完成", {
                    if (canSave) {
                        if (item?.ruleId != null) chooseScope = true
                        else close { save(RepeatEditScope.OnlyThis) }
                    }
                },
                    background = if (canSave) colors.primary else colors.surface,
                    tint = if (canSave) colors.onPrimary else colors.onSurfaceVariant)
            }
            Column(Modifier.heightIn(max = 620.dp).verticalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.surfaceVariant, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    BasicTextField(draft.title, { draft = draft.copy(title = it) }, Modifier.fillMaxWidth(),
                        singleLine = true, cursorBrush = SolidColor(colors.primary),
                        textStyle = TextStyle(fontSize = 16.sp, color = colors.onSurface),
                        decorationBox = { input ->
                            if (draft.title.isBlank()) Text("标题", color = colors.onSurfaceVariant)
                            input()
                        })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ advance = !advance }) { Text(if (advance) "收起高级选项" else "高级选项") }
                    TextButton({ flags = !flags }) { Text(if (draft.flag == 0L) "标记" else "标记 ${draft.flag}") }
                }
                if (flags) AgendaChoices("标记") {
                    for (flag in 0L..7L) FilterChip(draft.flag == flag,
                        { draft = draft.copy(flag = flag); flags = false },
                        { Text(listOf("无", "红", "橙", "黄", "绿", "蓝", "紫", "灰")[flag.toInt()]) })
                }
                if (!advance && item == null) {
                    Row {
                        TextButton({
                            datePicker = AgendaPickerRequest("日期", draft.dueDate) { chosen ->
                                draft = draft.copy(dueDate = chosen)
                            }
                        }) { Text("日期") }
                        TextButton({ draft = draft.copy(dueDate = today.toString()) }) { Text("今天") }
                        TextButton({ draft = draft.copy(dueDate = today.plus(1, kotlinx.datetime.DateTimeUnit.DAY).toString()) }) {
                            Text("明天")
                        }
                    }
                    draft.dueDate?.let { Text(it, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp)) }
                }
                AnimatedVisibility(visible = advance,
                    enter = slideInHorizontally(agendaSpring(300)) { it },
                    exit = slideOutHorizontally(agendaSpring(300)) { it }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onSendCalendar != null) TextButton(onSendCalendar) { Text("同步到系统日历") }
                        AgendaPickerRow("日期", draft.dueDate,
                            open = { datePicker = AgendaPickerRequest("日期", draft.dueDate) { draft = draft.copy(dueDate = it) } },
                            clear = { draft = draft.copy(dueDate = null, endDate = null, startTime = null, endTime = null); reminderMode = null })
                        AgendaPickerRow("结束日期", draft.endDate,
                            open = { datePicker = AgendaPickerRequest("结束日期", draft.endDate ?: draft.dueDate) {
                                draft = draft.copy(dueDate = draft.dueDate ?: today.toString(), endDate = it)
                            } }, clear = { draft = draft.copy(endDate = null) })
                        AgendaPickerRow("开始时间", draft.startTime,
                            open = { timePicker = AgendaPickerRequest("开始时间", draft.startTime) {
                                draft = draft.copy(dueDate = draft.dueDate ?: today.toString(), startTime = it)
                            } }, clear = { draft = draft.copy(startTime = null); if (reminderMode == "BeforeStart") reminderMode = null })
                        AgendaPickerRow("结束时间", draft.endTime,
                            open = { timePicker = AgendaPickerRequest("结束时间", draft.endTime ?: draft.startTime) {
                                draft = draft.copy(dueDate = draft.dueDate ?: today.toString(), endTime = it)
                            } }, clear = { draft = draft.copy(endTime = null) })
                        AgendaField("地点", draft.location) { draft = draft.copy(location = it) }
                        AgendaField("备注", draft.notes, singleLine = false) { draft = draft.copy(notes = it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(draft.pinned, { draft = draft.copy(pinned = !draft.pinned) }, { Text("置顶") })
                        }
                        AgendaChoices("分组") {
                            FilterChip(draft.groupId == null, { draft = draft.copy(groupId = null) }, { Text("未分组") })
                            groups.forEach { group ->
                                FilterChip(draft.groupId == group.id, { draft = draft.copy(groupId = group.id) }, { Text(group.name) })
                            }
                        }
                        AgendaChoices("重复") {
                            FilterChip(frequency == null, { frequency = null }, { Text("不重复") })
                            AgendaFrequency.entries.forEach { option ->
                                FilterChip(frequency == option, { frequency = option }, { Text(option.label) })
                            }
                        }
                        if (frequency != null) {
                            AgendaStepper("间隔", interval, 10_000) { interval = it }
                            if (frequency == AgendaFrequency.Weekly) AgendaChoices("星期（空白为与起始日一致）") {
                                DayOfWeek.entries.forEach { day ->
                                    FilterChip(day in weekdays, {
                                        weekdays = if (day in weekdays) weekdays - day else weekdays + day
                                    }, { Text("一二三四五六日"[day.ordinal].toString()) })
                                }
                            }
                            if (frequency in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly)) {
                                AgendaNumberChoices("每月日期", 1..31, monthDays) { monthDays = it }
                            }
                            if (frequency == AgendaFrequency.Yearly) {
                                AgendaNumberChoices("月份", 1..12, months) { months = it }
                            }
                            AgendaChoices("结束重复") {
                                RepeatEnd.entries.forEach { option ->
                                    FilterChip(endMode == option, {
                                        endMode = option
                                        if (option == RepeatEnd.Date && endsOn.isBlank()) {
                                            endsOn = anchor.plus(1, kotlinx.datetime.DateTimeUnit.MONTH).toString()
                                        }
                                    }, { Text(option.label) })
                                }
                            }
                            if (endMode == RepeatEnd.Date) AgendaPickerRow("重复截止日期", endsOn, open = {
                                datePicker = AgendaPickerRequest("重复截止日期", endsOn) { endsOn = it }
                            })
                            if (endMode == RepeatEnd.Count) AgendaStepper("重复次数", maxCount, 100_000) { maxCount = it }
                        }
                        AgendaChoices("提醒") {
                            FilterChip(reminderMode == null, { reminderMode = null }, { Text("关闭") })
                            FilterChip(reminderMode == "BeforeStart", {
                                reminderMode = "BeforeStart"
                                reminderOffset = "10"
                            },
                                { Text("开始前") })
                            FilterChip(reminderMode == "BeforeDueDate", {
                                reminderMode = "BeforeDueDate"
                                reminderOffset = "0"
                            },
                                { Text("截止日提醒") })
                        }
                        if (reminderMode != null) {
                            AgendaField(if (reminderMode == "BeforeStart") "提前（分钟）" else "提前（天）", reminderOffset) {
                                reminderOffset = it
                            }
                            if (reminderMode == "BeforeDueDate") AgendaPickerRow("提醒时间", reminderTime, open = {
                                timePicker = AgendaPickerRequest("提醒时间", reminderTime) { reminderTime = it }
                            })
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("强提醒")
                                Switch(strong, { strong = it })
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("持续提醒")
                                Switch(persistent, { persistent = it })
                            }
                            if (strong || persistent) Text("强提醒由系统控制。持续提醒会尝试追加有限次数的普通通知。",
                                style = MaterialTheme.typography.bodySmall)
                        }
                }
                }
                if (advance || item != null) {
                    for ((id, text) in children) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgendaCheckbox(item?.children?.firstOrNull { it.id == id }?.completed == true) { state ->
                                onCompleteChild(id, state)
                            }
                            Box(Modifier.weight(1f)) {
                                AgendaField("子待办（清空可移除）", text) { children = children + (id to it) }
                            }
                        }
                    }
                    AgendaField("新增子待办（每行一项）", additionalChildren, singleLine = false) { additionalChildren = it }
                }
                if (!validRange || !validRepeat || !validReminder) {
                    Text("请检查日期、时间、重复范围和提醒设置。", color = colors.error)
                }
            }
        }
    }
    if (item == null) {
        AgendaSheet(groups = false, dismiss = onDismiss) { close -> editorContent(close) }
    } else {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) { editorContent { after -> after() } }
        }
    }
    if (chooseScope) AlertDialog(onDismissRequest = { chooseScope = false }, title = { Text("编辑重复待办") },
        text = {
            Column {
                if (frequency == initial.rule?.frequency && interval == initial.rule?.interval &&
                    weekdays == initial.rule?.weekdays && monthDays == initial.rule?.monthDays &&
                    months == initial.rule?.months && ruleEnd == initial.rule?.end && count == initial.rule?.count ||
                    frequency == null) {
                    TextButton({ chooseScope = false; save(RepeatEditScope.OnlyThis) }) { Text("只改这次") }
                } else Text("更改重复规则时，请选择整个系列。")
                TextButton({ chooseScope = false; save(RepeatEditScope.EntireSeries) }) { Text("改整个系列") }
            }
        }, confirmButton = { TextButton({ chooseScope = false }) { Text("取消") } })
    datePicker?.let { picker ->
        val selected = picker.current?.agendaDate() ?: today
        DatePickerModal(onDateSelected = { millis ->
            millis?.let { picker.select(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date.toString()) }
        }, onDismiss = { datePicker = null }, initialDateMillis = selected.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
    }
    timePicker?.let { picker ->
        val selected = picker.current?.validTime() ?: LocalTime(9, 0)
        val state = rememberTimePickerState(initialHour = selected.hour, initialMinute = selected.minute, is24Hour = true)
        AlertDialog(onDismissRequest = { timePicker = null }, title = { Text(picker.label) },
            text = { TimePicker(state) }, confirmButton = {
                TextButton({
                    picker.select(LocalTime(state.hour, state.minute).toString())
                    timePicker = null
                }) { Text("确定") }
            }, dismissButton = { TextButton({ timePicker = null }) { Text("取消") } })
    }
}

@Composable
private fun AgendaField(label: String, value: String, singleLine: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) },
        singleLine = singleLine, maxLines = if (singleLine) 1 else 4)
}

@Composable
private fun AgendaChoices(label: String, content: @Composable () -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

private fun String.validTime(): LocalTime? = runCatching { LocalTime.parse(trim()) }.getOrNull()
private data class AgendaPickerRequest(val label: String, val current: String?, val select: (String) -> Unit)

private enum class RepeatEnd(val label: String) {
    Never("永不"), Date("指定日期"), Count("指定次数")
}

@Composable
private fun AgendaPickerRow(label: String, value: String?, open: () -> Unit, clear: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(open, modifier = Modifier.weight(1f)) {
            Text(label)
            value?.let { Text("  ${it.take(10)}") }
        }
        if (value != null && clear != null) TextButton(clear) { Text("清除") }
    }
}

@Composable
private fun AgendaStepper(label: String, value: Int, maximum: Int, change: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        TextButton({ change(value - 1) }, enabled = value > 1) { Text("−") }
        Text(value.toString())
        TextButton({ change(value + 1) }, enabled = value < maximum) { Text("+") }
    }
}

@Composable
private fun AgendaNumberChoices(label: String, options: IntRange, selected: Set<Int>, change: (Set<Int>) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    options.chunked(7).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            row.forEach { value ->
                FilterChip(value in selected, { change(if (value in selected) selected - value else selected + value) },
                    { Text(value.toString(), maxLines = 1) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

internal val AgendaFrequency.label get() = when (this) {
    AgendaFrequency.Daily -> "每天"
    AgendaFrequency.Weekly -> "每周"
    AgendaFrequency.Monthly -> "每月"
    AgendaFrequency.Yearly -> "每年"
}

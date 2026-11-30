package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaReminder
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import com.xingheyuzhuan.shiguangschedule.cloud.agendaInts
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

@Composable
internal fun IosAgendaEditor(
    item: IosTodo?,
    initial: IosTodoDraft,
    groups: List<IosAgendaGroup>,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSendCalendar: (() -> Unit)?,
    onSave: (IosTodoDraft, Map<Long?, List<String>>) -> Unit
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var frequency by remember(initial) { mutableStateOf(initial.rule?.frequency) }
    var interval by remember(initial) { mutableStateOf((initial.rule?.interval ?: 1).toString()) }
    var weekdays by remember(initial) { mutableStateOf(initial.rule?.weekdays.orEmpty()) }
    var monthDays by remember(initial) { mutableStateOf(initial.rule?.monthDays?.sorted()?.joinToString(",").orEmpty()) }
    var months by remember(initial) { mutableStateOf(initial.rule?.months?.sorted()?.joinToString(",").orEmpty()) }
    var endsOn by remember(initial) { mutableStateOf(initial.rule?.end?.toString().orEmpty()) }
    var maxCount by remember(initial) { mutableStateOf(initial.rule?.count?.toString().orEmpty()) }
    var reminderMode by remember(initial) { mutableStateOf(initial.reminder?.mode) }
    var reminderOffset by remember(initial) {
        mutableStateOf((initial.reminder?.let { if (it.mode == "BeforeStart") it.offsetMinutes else it.dayOffset }
            ?: if (initial.reminder?.mode == "BeforeDueDate") 0 else 10).toString())
    }
    var reminderTime by remember(initial) { mutableStateOf(initial.reminder?.time ?: "09:00") }
    var children by remember(item) {
        mutableStateOf(item?.children.orEmpty().associate { it.id to it.description })
    }
    var additionalChildren by remember(item) { mutableStateOf("") }

    val startDate = draft.dueDate?.agendaDate()
    val endDate = draft.endDate?.agendaDate()
    val startTime = draft.startTime?.validTime()
    val endTime = draft.endTime?.validTime()
    val ruleEnd = endsOn.trim().agendaDate()
    val anchor = initial.rule?.anchor ?: startDate ?: today
    val step = interval.toIntOrNull()
    val count = maxCount.toIntOrNull()
    val offset = reminderOffset.toLongOrNull()
    val reminderClock = reminderTime.validTime()
    val validRange = (draft.dueDate == null || startDate != null)
        && (draft.endDate == null || (startDate != null && endDate != null && endDate >= startDate))
        && (draft.startTime == null || (startDate != null && startTime != null))
        && (draft.endTime == null || (startDate != null && endTime != null))
        && (endDate != null && startDate != null && endDate > startDate || startTime == null || endTime == null || endTime >= startTime)
    val validRepeat = frequency == null || (step != null && step in 1..10_000 &&
        (endsOn.isBlank() || (ruleEnd != null && ruleEnd >= anchor)) &&
        (maxCount.isBlank() || count != null && count in 1..100_000) &&
        (frequency !in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly) || monthDays.validNumbers(1..31)) &&
        (frequency != AgendaFrequency.Yearly || months.validNumbers(1..12)))
    val validReminder = when (reminderMode) {
        "BeforeStart" -> startDate != null && startTime != null && offset != null && offset in 0L..10_080L
        "BeforeDueDate" -> startDate != null && reminderClock != null && offset != null && offset in 0L..366L
        else -> true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (item == null) "添加待办" else "编辑待办") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSendCalendar != null) TextButton(onSendCalendar) { Text("同步到系统日历") }
                AgendaField("标题", draft.title) { draft = draft.copy(title = it) }
                AgendaField("日期（YYYY-MM-DD）", draft.dueDate.orEmpty()) {
                    draft = draft.copy(dueDate = it.trim().ifBlank { null })
                }
                AgendaField("结束日期（可选）", draft.endDate.orEmpty()) {
                    draft = draft.copy(endDate = it.trim().ifBlank { null })
                }
                AgendaField("开始时间（HH:MM）", draft.startTime.orEmpty()) {
                    draft = draft.copy(startTime = it.trim().ifBlank { null })
                }
                AgendaField("结束时间（HH:MM）", draft.endTime.orEmpty()) {
                    draft = draft.copy(endTime = it.trim().ifBlank { null })
                }
                AgendaField("地点", draft.location) { draft = draft.copy(location = it) }
                AgendaField("备注", draft.notes, singleLine = false) { draft = draft.copy(notes = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(draft.pinned, { draft = draft.copy(pinned = !draft.pinned) }, { Text("置顶") })
                    FilterChip(draft.flag != 0L, { draft = draft.copy(flag = (draft.flag + 1) % 4) },
                        { Text(if (draft.flag == 0L) "无标记" else "标记 ${draft.flag}") })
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
                    AgendaField("间隔", interval) { interval = it }
                    if (frequency == AgendaFrequency.Weekly) AgendaChoices("星期（空白为与起始日一致）") {
                        DayOfWeek.entries.forEach { day ->
                            FilterChip(day in weekdays, {
                                weekdays = if (day in weekdays) weekdays - day else weekdays + day
                            }, { Text("一二三四五六日"[day.ordinal].toString()) })
                        }
                    }
                    if (frequency in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly)) {
                        AgendaField("日期（如 1,15，选填）", monthDays) { monthDays = it }
                    }
                    if (frequency == AgendaFrequency.Yearly) {
                        AgendaField("月份（如 1,7，选填）", months) { months = it }
                    }
                    AgendaField("重复截止日期（可选）", endsOn) { endsOn = it }
                    AgendaField("最多重复次数（可选）", maxCount) { maxCount = it }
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
                    if (reminderMode == "BeforeDueDate") AgendaField("提醒时间（HH:MM）", reminderTime) { reminderTime = it }
                }
                for ((id, text) in children) {
                    AgendaField("子待办（清空可移除）", text) { children = children + (id to it) }
                }
                AgendaField("新增子待办（每行一项）", additionalChildren, singleLine = false) { additionalChildren = it }
                if (!validRange || !validRepeat || !validReminder) {
                    Text("请检查日期、时间、重复范围和提醒设置。", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = draft.title.isNotBlank() && validRange && validRepeat && validReminder, onClick = {
                val repeat = frequency?.let { selected ->
                    AgendaRecurrence(selected, anchor, requireNotNull(step),
                        weekdays.takeIf { selected == AgendaFrequency.Weekly }.orEmpty(),
                        monthDays.agendaInts(1..31).takeIf { selected in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly) }.orEmpty(),
                        months.agendaInts(1..12).takeIf { selected == AgendaFrequency.Yearly }.orEmpty(), ruleEnd, count,
                        initial.rule?.createsNextOnCompletion ?: true)
                }
                val reminder = reminderMode?.let {
                    IosAgendaReminder(it, offset.takeIf { _ -> it == "BeforeStart" },
                        offset.takeIf { _ -> it == "BeforeDueDate" },
                        reminderClock?.toString().takeIf { _ -> it == "BeforeDueDate" },
                        persistent = initial.reminder?.persistent == true, strong = initial.reminder?.strong == true)
                }
                val childEdits = children.mapKeys { it.key as Long? }.mapValues { listOf(it.value) } +
                    (null to additionalChildren.lines())
                onSave(draft.copy(dueDate = startDate?.toString(), endDate = endDate?.toString(),
                    startTime = startTime?.toString(), endTime = endTime?.toString(), rule = repeat, reminder = reminder), childEdits)
            }) { Text("保存") }
        }, dismissButton = { TextButton(onDismiss) { Text("取消") } }
    )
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
private fun String.validNumbers(range: IntRange): Boolean =
    isBlank() || split(',').all { it.trim().toIntOrNull()?.let(range::contains) == true }

internal val AgendaFrequency.label get() = when (this) {
    AgendaFrequency.Daily -> "每天"
    AgendaFrequency.Weekly -> "每周"
    AgendaFrequency.Monthly -> "每月"
    AgendaFrequency.Yearly -> "每年"
}

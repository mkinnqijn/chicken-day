package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.ui.input.key.*
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.SheetValue
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.widthIn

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopAgendaReminder
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodo
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.DesktopRepeatScope
import com.xingheyuzhuan.shiguangschedule.windows.MonthPanel
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import com.xingheyuzhuan.shiguangschedule.cloud.agendaInts
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import shiguangschedule.shared.generated.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DesktopAgendaEditor(
    item: DesktopTodo?,
    initial: DesktopTodoDraft,
    groups: List<DesktopAgendaGroup>,
    today: LocalDate,
    prefilledChildren: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSendCalendar: ((DesktopTodoDraft, AgendaChildEdits) -> Unit)?,
    calendarNotice: String? = null,
    saving: Boolean = false,
    saveError: String? = null,
    onExtractText: (String) -> Unit,
    onExtractImage: () -> Unit,
    showRecognition: Boolean = item == null,
    recognizedImageText: String? = null,
    extracting: Boolean = false,
    onCancelExtraction: () -> Unit = {},
    extractionNotice: String? = null,
    onReadImageLocally: (() -> Unit)? = null,
    onDraftFromLocalText: ((String) -> Unit)? = null,
    onSave: (DesktopTodoDraft, AgendaChildEdits, DesktopRepeatScope) -> Unit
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
    var reminderTime by remember(initial) { mutableStateOf(initial.reminder?.time ?: agendaMorningReminderTime) }
    val initialChildren = remember(item?.id) { item?.children.orEmpty() }
    var children by remember(item?.id) { mutableStateOf(initialChildren.associate { it.id to it.description }) }
    var checked by remember(item?.id) { mutableStateOf(emptyMap<Long, Boolean>()) }
    var promoted by remember(item?.id) { mutableStateOf(emptySet<Long>()) }
    var additionalChildren by remember(item?.id, prefilledChildren) { mutableStateOf(prefilledChildren.joinToString("\n")) }
    var advance by remember(item?.id, showRecognition) { mutableStateOf(!showRecognition) }
    var flags by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<DesktopSchedulePicker?>(null) }
    var chooseScope by remember { mutableStateOf(false) }
    var strong by remember(initial) { mutableStateOf(initial.reminder?.strong == true) }
    var persistent by remember(initial) { mutableStateOf(initial.reminder?.persistent == true) }
    fun pickDate(label: String, selected: String?, apply: (String) -> Unit) {
        picker = DesktopSchedulePicker(label, selected?.agendaDate()?.toString() ?: today.toString(), false, apply)
    }
    fun pickTime(label: String, selected: String?, apply: (String) -> Unit) {
        picker = DesktopSchedulePicker(label, selected ?: "09:00", true, apply)
    }
    val colors = MaterialTheme.colorScheme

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

    val canSave = !saving && draft.title.isNotBlank() && validRange && validRepeat && validReminder
    val repeat = frequency?.takeIf { validRepeat }?.let { selected ->
        AgendaRecurrence(selected, anchor, requireNotNull(step),
            weekdays.takeIf { selected == AgendaFrequency.Weekly }.orEmpty(),
            monthDays.agendaInts(1..31).takeIf { selected in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly) }.orEmpty(),
            months.agendaInts(1..12).takeIf { selected == AgendaFrequency.Yearly }.orEmpty(), ruleEnd, count,
            initial.rule?.createsNextOnCompletion ?: true)
    }
    fun childEdits() = AgendaChildEdits(
        buildMap {
            for (child in initialChildren) {
                val name = children.getValue(child.id)
                if (child.id in promoted || name != child.description) put(child.id, listOf(name))
            }
            put(null, additionalChildren.lines())
        },
        checked, promoted
    )
    fun save(scope: DesktopRepeatScope) {
        if (canSave) {
            val reminder = reminderMode?.let {
                DesktopAgendaReminder(it, offset.takeIf { _ -> it == "BeforeStart" },
                    offset.takeIf { _ -> it == "BeforeDueDate" },
                    reminderClock?.toString().takeIf { _ -> it == "BeforeDueDate" },
                    persistent = persistent, strong = strong)
            }
            onSave(draft.copy(dueDate = startDate?.toString(), endDate = endDate?.toString(),
                startTime = startTime?.toString(), endTime = endTime?.toString(), rule = repeat, reminder = reminder), childEdits(), scope)
        }
    }
    fun confirmSave() {
        if (!canSave) return
        if (item?.draft?.rule != null) chooseScope = true else save(DesktopRepeatScope.OnlyThis)
    }
    val titleFocus = remember { FocusRequester() }
    var textToExtract by remember { mutableStateOf("") }
    LaunchedEffect(recognizedImageText) {
        if (recognizedImageText != null) textToExtract = recognizedImageText
    }
    val busy by rememberUpdatedState(saving)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || !busy })
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheet, sheetMaxWidth = 580.dp,
        containerColor = colors.background) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).imePadding().testTag("agenda-editor-sheet")
            .onPreviewKeyEvent {
                when {
                    it.type != KeyEventType.KeyDown || picker != null || chooseScope -> false
                    it.key == Key.Enter && it.isCtrlPressed && canSave -> { confirmSave(); true }
                    else -> false
                }
            }) {
            if (showRecognition) {
                if (extracting) {
                    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(Modifier.weight(1f))
                        TextButton(onCancelExtraction) { Text("取消识别") }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .background(colors.surfaceVariant, RoundedCornerShape(20.dp))
                        .padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(textToExtract, { textToExtract = it },
                            Modifier.weight(1f).testTag("agenda-recognition-input")
                                .semantics { contentDescription = "从文本中提取" }
                                .onPreviewKeyEvent {
                                    if (it.type == KeyEventType.KeyDown && it.key == Key.Enter &&
                                        !it.isCtrlPressed && textToExtract.isNotBlank()) {
                                        onExtractText(textToExtract)
                                        true
                                    } else false
                                }, singleLine = true, cursorBrush = SolidColor(colors.primary),
                            textStyle = TextStyle(fontSize = 16.sp, color = colors.onSurface),
                            decorationBox = { input ->
                                if (textToExtract.isBlank()) Text("从文本中提取…", color = colors.onSurfaceVariant)
                                input()
                            })
                        if (textToExtract.isBlank()) {
                            AgendaIconButton(Res.drawable.agenda_photo, "从图像中提取", onExtractImage)
                        } else TextButton({ onExtractText(textToExtract) }) { Text("提取") }
                    }
                }
                extractionNotice?.let { Text(it, Modifier.padding(bottom = 6.dp), color = colors.error,
                    style = MaterialTheme.typography.bodySmall) }
                if (recognizedImageText != null && onDraftFromLocalText != null && !extracting) {
                    TextButton({ onDraftFromLocalText(textToExtract) }, enabled = textToExtract.isNotBlank()) {
                        Text("按本机读取的文字建立草稿")
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                AgendaIconButton(Res.drawable.agenda_cross, "取消", { if (!busy) onDismiss() }, background = colors.surface)
                Text(if (item == null) "新建待办事项" else "待办详情", style = MaterialTheme.typography.titleLarge)
                AgendaIconButton(Res.drawable.agenda_checkmark, "完成", ::confirmSave,
                    background = if (canSave) colors.primary else colors.surface,
                    tint = if (canSave) colors.onPrimary else colors.onSurfaceVariant)
            }
            if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (saveError != null) Text(saveError, color = colors.error)
            Column(Modifier.heightIn(max = 620.dp).testTag("agenda-editor-form").verticalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.surfaceVariant, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    LaunchedEffect(Unit) { titleFocus.requestFocus() }
                    BasicTextField(draft.title, { draft = draft.copy(title = it) }, Modifier.fillMaxWidth()
                        .testTag("agenda-editor-title").focusRequester(titleFocus).onPreviewKeyEvent {
                            if (it.type == KeyEventType.KeyDown && it.key == Key.Enter && !it.isShiftPressed && canSave) {
                                confirmSave()
                                true
                            } else false
                        },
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
                        { Text(desktopFlagLabels[flag.toInt()]) })
                }
                if (!advance && item == null) {
                    Row {
                        TextButton({
                            pickDate("日期", draft.dueDate) { draft = draft.copy(dueDate = it) }
                        }) { Text("日期") }
                        TextButton({ draft = draft.copy(dueDate = today.toString()) }) { Text("今天") }
                        TextButton({ draft = draft.copy(dueDate = today.plus(1, kotlinx.datetime.DateTimeUnit.DAY).toString()) }) {
                            Text("明天")
                        }
                    }
                    draft.dueDate?.let { Text(it, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp)) }
                }
                if (advance) {
                    if (onSendCalendar != null) {
                        TextButton(enabled = !saving && validRange && startDate != null && draft.title.isNotBlank(),
                            onClick = { onSendCalendar(draft, childEdits()) }) { Text("生成 ICS 并打开日历应用") }
                        calendarNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    if (showRecognition && onReadImageLocally != null) {
                        TextButton(onReadImageLocally) { Text("仅用本机读取图片文字") }
                    }
                    DesktopScheduleButton("日期", draft.dueDate, {
                        pickDate("日期", draft.dueDate) { draft = draft.copy(dueDate = it) }
                    }, {
                        draft = draft.copy(dueDate = null, endDate = null, startTime = null, endTime = null)
                        reminderMode = null
                    })
                    DesktopScheduleButton("结束日期", draft.endDate, {
                        pickDate("结束日期", draft.endDate ?: draft.dueDate) {
                            draft = draft.copy(dueDate = draft.dueDate ?: today.toString(), endDate = it)
                        }
                    }, { draft = draft.copy(endDate = null) })
                    DesktopScheduleButton("开始时间", draft.startTime, {
                        pickTime("开始时间", draft.startTime) {
                            draft = draft.copy(dueDate = draft.dueDate ?: today.toString(), startTime = it)
                        }
                    }, {
                        draft = draft.copy(startTime = null)
                        if (reminderMode == "BeforeStart") reminderMode = null
                    })
                    DesktopScheduleButton("结束时间", draft.endTime, {
                        pickTime("结束时间", draft.endTime ?: draft.startTime) {
                            draft = draft.copy(dueDate = draft.dueDate ?: today.toString(), endTime = it)
                        }
                    }, { draft = draft.copy(endTime = null) })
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
                        DesktopScheduleButton("重复截止日期", endsOn.ifBlank { null }, {
                            pickDate("重复截止日期", endsOn.ifBlank { startDate?.toString() }) { endsOn = it }
                        }, { endsOn = "" })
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
                        }, { Text("截止日提醒") }, modifier = Modifier.testTag("agenda-due-reminder"))
                        if (startDate != null && startTime == null && endTime == null) {
                            FilterChip(
                                selected = reminderMode == "BeforeDueDate" && reminderOffset == "0" &&
                                    reminderTime == agendaMorningReminderTime,
                                onClick = {
                                    reminderMode = "BeforeDueDate"
                                    reminderOffset = "0"
                                    reminderTime = agendaMorningReminderTime
                                },
                                label = { Text("全天早晨") }
                            )
                        }
                    }
                    if (reminderMode != null) {
                        AgendaField(if (reminderMode == "BeforeStart") "提前（分钟）" else "提前（天）", reminderOffset) {
                            reminderOffset = it
                        }
                        if (reminderMode == "BeforeDueDate") DesktopScheduleButton("提醒时间", reminderTime, {
                            pickTime("提醒时间", reminderTime) { reminderTime = it }
                        })
                        AgendaChoices("通知方式") {
                            FilterChip(strong, { strong = !strong }, { Text("强提醒") })
                            FilterChip(persistent, { persistent = !persistent }, { Text("持续提醒") })
                        }
                        if (strong || persistent) Text(
                            "强提醒使用 Windows 提醒声音。持续提醒尝试停留到操作或关闭。呈现受通知权限和勿扰设置影响。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (advance || item != null) {
                    for (child in initialChildren) {
                        val id = child.id
                        val text = children.getValue(id)
                        val promote = id in promoted
                        val canPromote = !saving && text.isNotBlank()
                        fun changePromotion() {
                            promoted = if (promote) promoted - id else promoted + id
                        }
                        Row(Modifier.fillMaxWidth().pointerInput(id, canPromote, promote) {
                            if (canPromote) {
                                var distance = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { distance = 0f },
                                    onDragEnd = { if (distance < -56.dp.toPx() && !promote) changePromotion() }
                                ) { _, delta -> distance += delta }
                            }
                        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgendaCheckbox(checked[id] ?: child.completed, enabled = !saving) { state ->
                                checked = if (state == child.completed) checked - id else checked + (id to state)
                            }
                            Box(Modifier.weight(1f)) {
                                if (promote) Text("保存后提升：$text", color = colors.primary)
                                else AgendaField("子待办（清空可移除）", text) { children = children + (id to it) }
                            }
                            TextButton(enabled = canPromote, onClick = ::changePromotion) {
                                Text(if (promote) "撤销提升" else "提升")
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
    picker?.let { request ->
        DesktopPickerDialog(request) { picker = null }
    }
    if (chooseScope) AlertDialog(
        onDismissRequest = { chooseScope = false },
        title = { Text("编辑重复待办") },
        text = { Text(if (repeat == initial.rule || repeat == null)
            "请选择本次改动的范围。" else "更改重复规则需要应用到整个系列。") },
        confirmButton = {
            TextButton({ chooseScope = false; save(DesktopRepeatScope.EntireSeries) }) { Text("改整个系列") }
        },
        dismissButton = {
            TextButton({ chooseScope = false; save(DesktopRepeatScope.OnlyThis) },
                enabled = repeat == initial.rule || repeat == null) { Text("只改这次") }
        }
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


private data class DesktopSchedulePicker(
    val label: String, val initial: String, val isTime: Boolean, val select: (String) -> Unit
)

@Composable
private fun DesktopScheduleButton(label: String, value: String?, open: () -> Unit, clear: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(open, Modifier.weight(1f)) { Text(listOfNotNull(label, value).joinToString("  ")) }
        if (value != null && clear != null) TextButton(clear) { Text("清除$label") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DesktopPickerDialog(request: DesktopSchedulePicker, close: () -> Unit) {
    if (request.isTime) {
        val initial = request.initial.validTime() ?: LocalTime(9, 0)
        val time = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
        AlertDialog(onDismissRequest = close, title = { Text(request.label) }, text = { TimePicker(time) },
            dismissButton = { TextButton(close) { Text("取消") } },
            confirmButton = { TextButton({
                request.select(LocalTime(time.hour, time.minute).toString())
                close()
            }) { Text("确定") } })
    } else {
        var date by remember(request.initial) { mutableStateOf(java.time.LocalDate.parse(request.initial)) }
        AlertDialog(onDismissRequest = close, title = { Text(request.label) },
            text = { MonthPanel(date, yearControls = true) { date = it } },
            dismissButton = { TextButton(close) { Text("取消") } },
            confirmButton = {
                TextButton({ request.select(date.toString()); close() }) { Text("确定") }
            }
        )
    }
}

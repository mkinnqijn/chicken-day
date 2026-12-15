package com.xingheyuzhuan.shiguangschedule.agenda

import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.DrawableResource
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.selected
import com.xingheyuzhuan.shiguangschedule.ui.theme.ChickenDaySettingsToggle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosAgendaGroup
import com.xingheyuzhuan.shiguangschedule.cloud.IosSubTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoDraft
import com.xingheyuzhuan.shiguangschedule.cloud.agendaDate
import com.xingheyuzhuan.shiguangschedule.cloud.RepeatEditScope
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import shiguangschedule.shared.generated.resources.*

// Keep the native dialog and its accessibility owner alive when a widget
// switches between two details. Only the draft belongs to a single request.
@Composable
internal fun IosAgendaEditorHost(
    request: Any,
    detail: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    if (detail) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            key(request) { content() }
        }
    } else {
        // A new task owns its own quick-add sheet.
        key(request) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IosAgendaEditor(
    item: IosTodo?,
    initial: IosTodoDraft,
    groups: List<IosAgendaGroup>,
    today: LocalDate,
    initialChildren: List<String> = emptyList(),
    saving: Boolean,
    saveError: String?,
    onDismiss: () -> Unit,
    onSendCalendar: ((IosTodoDraft, AgendaChildEdits) -> Unit)?,
    onExtractText: () -> Unit,
    onExtractImage: () -> Unit,
    showRecognition: Boolean = item == null,
    calendarNotice: String? = null,
    onComplete: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onSave: (IosTodoDraft, AgendaChildEdits, RepeatEditScope) -> Unit
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var frequency by remember(initial) { mutableStateOf(initial.rule?.frequency) }
    var repeatMenu by remember { mutableStateOf(false) }
    var repeatBeforeCustom by remember { mutableStateOf<AgendaRepeatOptions?>(null) }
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
    var schedule by remember(initial) { mutableStateOf(IosEditorSchedule(initial)) }
    val defaultStart = remember(initial) {
        roundedEditorStart(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time)
    }
    var chooseScope by remember { mutableStateOf(false) }
    var datePicker by remember { mutableStateOf<AgendaPickerRequest?>(null) }
    var timePicker by remember { mutableStateOf<AgendaPickerRequest?>(null) }

    var children by remember(item?.id, initialChildren) {
        mutableStateOf(IosEditorChildren(item?.children.orEmpty(), initialChildren))
    }
    var advance by remember(item?.id, showRecognition) { mutableStateOf(item != null || !showRecognition) }
    val advancedPage = item == null && showRecognition && advance
    var expanded by remember { mutableStateOf<DetailField?>(null) }
    fun expand(field: DetailField) { expanded = field.takeUnless { expanded == it } }
    var quickPicker by remember { mutableStateOf<IosQuickPicker?>(null) }
    var requestedQuickFocus by remember { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val dateLabel = stringResource(Res.string.ios_agenda_choose_date)
    val titleLabel = stringResource(Res.string.ios_agenda_enter_title)
    val repeatEndLabel = stringResource(Res.string.ios_agenda_repeat_end_date)

    val startDate = schedule.date
    val ruleEnd = endsOn.agendaDate().takeIf { endMode == RepeatEnd.Date }
    val anchor = initial.rule?.anchor ?: startDate ?: today
    val count = maxCount.takeIf { endMode == RepeatEnd.Count }
    val validRepeat = frequency == null || endMode != RepeatEnd.Date || (ruleEnd != null && ruleEnd >= anchor)
    val validReminder = schedule.reminder.validFor(schedule)
    val canSave = !saving && draft.title.isNotBlank() && schedule.validRange && validRepeat && validReminder

    // Sending to Calendar and saving must see the same edited values, not the original row.
    fun currentDraft(): IosTodoDraft {
        val repeat = frequency?.let { selected ->
            AgendaRecurrence(selected, anchor, interval,
                weekdays.takeIf { selected == AgendaFrequency.Weekly }.orEmpty(),
                monthDays.takeIf { selected in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly) }.orEmpty(),
                months.takeIf { selected == AgendaFrequency.Yearly }.orEmpty(), ruleEnd, count,
                initial.rule?.createsNextOnCompletion ?: true)
        }
        return schedule.applyTo(draft).copy(rule = repeat)
    }

    val save: (RepeatEditScope) -> Unit = { editScope ->
        if (canSave) onSave(currentDraft(), children.edits(), editScope)
    }
    val requestSave = {
        if (canSave) {
            if (item?.ruleId != null) chooseScope = true
            else {
                keyboard?.hide()
                save(RepeatEditScope.OnlyThis)
            }
        }
    }
    val editorContent: @Composable (closeAfter: (() -> Unit) -> Unit) -> Unit = { close ->
        // The popup/dialog owns the title field's focus and IME, not the parent app scene.
        val editorFocusManager = LocalFocusManager.current
        val editorKeyboard = LocalSoftwareKeyboardController.current
        val quickAdd = item == null && !advance
        // The new-task popup owns its IME insets. Only the standalone detail view
        // needs keyboard padding here.
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            .then(if (item != null) Modifier.imePadding() else Modifier)) {
            val heading = when {
                advancedPage -> Res.string.ios_agenda_advanced
                item == null -> Res.string.ios_agenda_new_todo
                else -> Res.string.ios_agenda_todo_detail
            }
            AgendaBar(stringResource(heading),
                stringResource(if (advancedPage) Res.string.ios_agenda_collapse_advanced else Res.string.ios_agenda_cancel),
                back = {
                    editorFocusManager.clearFocus(force = true)
                    editorKeyboard?.hide()
                    if (advancedPage) advance = false else if (!saving) close(onDismiss)
                }, cross = item == null && !advancedPage, quickAdd = quickAdd) {
                if (!advancedPage) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item != null) {
                        var more by remember { mutableStateOf(false) }
                        Box {
                            AgendaIconButton(Res.drawable.agenda_ellipsis, stringResource(Res.string.ios_agenda_more),
                                { more = true }, background = agendaControlColor())
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem(text = {
                                    Text(stringResource(if (draft.pinned) Res.string.ios_agenda_unpin else Res.string.ios_agenda_pin))
                                }, onClick = {
                                    draft = draft.copy(pinned = !draft.pinned)
                                    more = false
                                })
                                if (onSendCalendar != null) DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.ios_agenda_sync_calendar)) },
                                    enabled = canSave && startDate != null,
                                    onClick = { more = false; onSendCalendar(currentDraft(), children.edits()) }
                                )
                            }
                        }
                    }
                    AgendaIconButton(Res.drawable.agenda_checkmark, stringResource(Res.string.ios_agenda_done),
                        requestSave, enabled = canSave, iconSize = if (quickAdd) 28.dp else 32.dp,
                        background = if (canSave) colors.primary else colors.primary.copy(alpha = .42f),
                        tint = colors.onPrimary)
                }
            }
            saveError?.let { Text(it, color = colors.error) }
            // Only quick-add is a bottom sheet. The detail page owns the full safe viewport.
            val viewport = if (quickAdd) Modifier else Modifier.weight(1f)
            Column(viewport.testTag("agenda-editor-scroll").verticalScroll(rememberScrollState())
                .padding(top = if (quickAdd) 12.dp else 8.dp, bottom = if (quickAdd) 12.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!advancedPage) Row(Modifier.fillMaxWidth().heightIn(min = if (item == null) 48.dp else 68.dp)
                    .background(if (item == null) colors.onSurface.copy(alpha = .06f) else colors.surface, RoundedCornerShape(12.dp))
                    .padding(horizontal = if (quickAdd) 16.dp else 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item != null) {
                        AgendaCheckbox(item.completed, enabled = !saving && !item.deleted, onChecked = onComplete)
                        Spacer(Modifier.width(12.dp))
                    }
                    val strike = rememberAgendaStrike()
                    BasicTextField(draft.title, { draft = draft.copy(title = it) },
                        Modifier.weight(1f).focusRequester(titleFocus).testTag("agenda-editor-title").semantics { contentDescription = titleLabel },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { requestSave() }),
                        singleLine = item == null, cursorBrush = SolidColor(colors.primary),
                        onTextLayout = { strike.layout = it },
                        textStyle = TextStyle(fontSize = 16.sp, color = colors.onSurface),
                        decorationBox = { input ->
                            Box(Modifier.agendaStrike(strike, item?.completed == true), contentAlignment = Alignment.CenterStart) {
                                if (draft.title.isEmpty()) Text(titleLabel, fontSize = 16.sp,
                                    color = colors.onSurface.copy(alpha = .42f))
                                input()
                            }
                        })
                }
                if (item == null && !advance) {
                    LaunchedEffect(Unit) {
                        if (!requestedQuickFocus) {
                            requestedQuickFocus = true
                            titleFocus.requestFocus()
                        }
                    }
                    val applyQuickDate = { chosen: LocalDate? ->
                        schedule = schedule.selectDate(chosen)
                        quickPicker = null
                    }
                    IosQuickAddActions(
                        picker = quickPicker,
                        setPicker = { quickPicker = if (quickPicker == it) null else it },
                        today = today, selectedDate = startDate, flag = draft.flag,
                        selectDate = applyQuickDate,
                        selectFlag = { draft = draft.copy(flag = it); quickPicker = null },
                        customDate = {
                            datePicker = AgendaPickerRequest(dateLabel, schedule.dueDate) { applyQuickDate(it.agendaDate()) }
                        },
                        advanced = {
                            quickPicker = null
                            // Hiding alone leaves the iOS text field focused; dismissing a picker
                            // can then restore the keyboard and resize the sheet during the next tap.
                            editorFocusManager.clearFocus(force = true)
                            editorKeyboard?.hide()
                            advance = true
                        }
                    )
                } else {
                    val none = stringResource(Res.string.ios_agenda_quick_none)
                    val dateTitle = stringResource(if (schedule.multiDay) Res.string.ios_agenda_start_date else Res.string.ios_agenda_due_label)
                    val dateRow: @Composable () -> Unit = {
                        EditorChoice(dateTitle, schedule.dueDate?.replace('-', '/') ?: none,
                            icon = Res.drawable.agenda_calendar, testId = "agenda-editor-date") {
                            datePicker = AgendaPickerRequest(if (schedule.multiDay) dateTitle else dateLabel, schedule.dueDate,
                                clear = { schedule = schedule.selectDate(null) }) { schedule = schedule.selectDate(it.agendaDate()) }
                        }
                    }
                    val timeFields: @Composable () -> Unit = {
                        EditorTimeSection(schedule, today, defaultStart, { schedule = it },
                            showDate = { datePicker = it }, showTime = { timePicker = it })
                    }
                    val reminderFields: @Composable () -> Unit = {
                        EditorReminderSection(schedule, today, { schedule = it }, showTime = { timePicker = it })
                    }
                    val customRule = interval != 1 || weekdays.isNotEmpty() || monthDays.isNotEmpty() ||
                        months.isNotEmpty() || endMode != RepeatEnd.Never
                    val repeatLabel = stringResource(Res.string.ios_agenda_repeat)
                    val repeatSummary = when {
                        frequency == null -> stringResource(Res.string.ios_agenda_no_repeat)
                        customRule -> stringResource(Res.string.ios_agenda_custom_repeat)
                        else -> requireNotNull(frequency).localizedLabel()
                    }
                    val repeatRow: @Composable () -> Unit = {
                        Box {
                            EditorChoice(if (item == null) stringResource(Res.string.ios_agenda_repeat_cycle) else repeatLabel,
                                if (frequency == null) none else repeatSummary,
                                icon = if (item == null) null else Res.drawable.agenda_repeat) { repeatMenu = true }
                            DropdownMenu(repeatMenu, { repeatMenu = false }) {
                                fun preset(option: AgendaFrequency?) {
                                    frequency = option
                                    interval = 1
                                    weekdays = emptySet()
                                    monthDays = emptySet()
                                    months = emptySet()
                                    endMode = RepeatEnd.Never
                                    repeatMenu = false
                                }
                                AgendaFrequency.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.localizedLabel()) }, onClick = { preset(option) })
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.ios_agenda_custom_repeat)) },
                                    onClick = {
                                        repeatBeforeCustom = AgendaRepeatOptions(frequency, interval, weekdays, monthDays, months, endMode, endsOn, maxCount)
                                        if (frequency == null) frequency = AgendaFrequency.Weekly
                                        repeatMenu = false
                                    }
                                )
                                DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_no_repeat)) },
                                    onClick = { preset(null) })
                            }
                        }
                    }
                    AgendaField(stringResource(Res.string.ios_agenda_notes), draft.notes, singleLine = false) {
                        draft = draft.copy(notes = it)
                    }
                    if (item == null) {
                        EditorSection {
                            dateRow()
                            AgendaDivider()
                            EditorGroup(draft.groupId, groups) { draft = draft.copy(groupId = it) }
                        }
                        timeFields()
                        reminderFields()
                        EditorSection(repeatLabel) { repeatRow() }
                        AgendaField(stringResource(Res.string.ios_agenda_location), draft.location) { draft = draft.copy(location = it) }
                        if (!showRecognition) FlagChoices(draft.flag) { draft = draft.copy(flag = it) }
                    } else {
                        EditorSection {
                            EditorChoice(stringResource(Res.string.ios_agenda_flag),
                                stringArrayResource(Res.array.ios_agenda_flag_colors).getOrNull(draft.flag.toInt()) ?: none,
                                icon = Res.drawable.agenda_flag) { expand(DetailField.Flag) }
                            if (expanded == DetailField.Flag) FlagChoices(draft.flag) {
                                draft = draft.copy(flag = it)
                                expanded = null
                            }
                            AgendaDivider()
                            EditorGroup(draft.groupId, groups) { draft = draft.copy(groupId = it) }
                            AgendaDivider()
                            dateRow()
                            AgendaDivider()
                            val time = listOfNotNull(schedule.startTime, schedule.endTime).joinToString("–") { it.take(5) }
                            EditorChoice(stringResource(Res.string.ios_agenda_editor_time),
                                time.ifEmpty { stringResource(Res.string.ios_agenda_all_day) }, Res.drawable.agenda_clock) {
                                expand(DetailField.Time)
                            }
                            if (expanded == DetailField.Time) timeFields()
                            AgendaDivider()
                            val location = stringResource(Res.string.ios_agenda_location)
                            EditorChoice(location, draft.location.ifBlank { none }, Res.drawable.agenda_location) {
                                expand(DetailField.Location)
                            }
                            if (expanded == DetailField.Location) AgendaField(location, draft.location) { draft = draft.copy(location = it) }
                            AgendaDivider()
                            EditorChoice(stringResource(Res.string.ios_agenda_reminder), reminderSummary(schedule.reminder),
                                Res.drawable.agenda_alarm) { expand(DetailField.Reminder) }
                            if (expanded == DetailField.Reminder) reminderFields()
                            AgendaDivider()
                            repeatRow()
                        }
                    }
                    if (children.text.isNotEmpty() || children.additions.isNotBlank()) {
                        Text(stringResource(Res.string.ios_agenda_tasks), Modifier.padding(start = 12.dp, top = 8.dp),
                            color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                    EditorChildren(item?.children.orEmpty(), children, saving) { children = it }
                    if (item == null) EditorSection {
                        EditorSwitch(stringResource(Res.string.ios_agenda_pinned), draft.pinned) {
                            draft = draft.copy(pinned = it)
                        }
                    }
                    calendarNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (item != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.ios_agenda_created, item.createdAt.take(10).replace('-', '/')),
                            Modifier.weight(1f), fontSize = 13.sp, color = colors.onSurfaceVariant)
                        if (!saving && !item.deleted) AgendaIconButton(Res.drawable.agenda_trash,
                            stringResource(Res.string.ios_agenda_delete_todos), onDelete,
                            background = colors.surfaceVariant, tint = colors.error)
                    }
                }
                if (!schedule.validRange || !validRepeat || !validReminder) {
                    Text(stringResource(Res.string.ios_agenda_invalid_schedule), color = colors.error)
                }
            }
        }
    }
    if (item == null) {
        AgendaSheet(groups = false, dismiss = onDismiss, canDismiss = !saving, fullHeight = advance,
            header = { if (showRecognition && !advance) RecognitionPill(onExtractText, onExtractImage) },
            content = editorContent)
    } else {
        Box(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()) {
            editorContent { after -> after() }
        }
    }
    repeatBeforeCustom?.let { previous ->
        val cancel = {
            frequency = previous.frequency
            interval = previous.interval
            weekdays = previous.weekdays
            monthDays = previous.monthDays
            months = previous.months
            endMode = previous.end
            endsOn = previous.endDate
            maxCount = previous.count
            repeatBeforeCustom = null
        }
        AlertDialog(onDismissRequest = cancel,
            title = { Text(stringResource(Res.string.ios_agenda_custom_repeat)) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AgendaChoices(stringResource(Res.string.ios_agenda_repeat)) {
                        AgendaFrequency.entries.forEach { option ->
                            FilterChip(option == frequency, { frequency = option }, { Text(option.localizedLabel()) })
                        }
                    }
                    AgendaStepper(stringResource(Res.string.ios_agenda_repeat_interval), interval, 10_000) { interval = it }
                    val weekdayLabels = stringArrayResource(Res.array.week_days_short_names)
                    if (frequency == AgendaFrequency.Weekly) AgendaChoices(stringResource(Res.string.ios_agenda_repeat_weekdays)) {
                        DayOfWeek.entries.forEach { day ->
                            FilterChip(day in weekdays, {
                                weekdays = if (day in weekdays) weekdays - day else weekdays + day
                            }, { Text(weekdayLabels[day.ordinal]) })
                        }
                    }
                    if (frequency in setOf(AgendaFrequency.Monthly, AgendaFrequency.Yearly)) {
                        AgendaNumberChoices(stringResource(Res.string.ios_agenda_repeat_month_days), 1..31, monthDays) { monthDays = it }
                    }
                    if (frequency == AgendaFrequency.Yearly) {
                        AgendaNumberChoices(stringResource(Res.string.ios_agenda_repeat_months), 1..12, months) { months = it }
                    }
                    AgendaChoices(stringResource(Res.string.ios_agenda_repeat_end)) {
                        RepeatEnd.entries.forEach { option ->
                            FilterChip(endMode == option, {
                                endMode = option
                                if (option == RepeatEnd.Date && endsOn.isBlank()) {
                                    endsOn = anchor.plus(1, kotlinx.datetime.DateTimeUnit.MONTH).toString()
                                }
                            }, { Text(stringResource(option.label)) })
                        }
                    }
                    if (endMode == RepeatEnd.Date) AgendaPickerRow(stringResource(Res.string.ios_agenda_repeat_end_date), endsOn, open = {
                        datePicker = AgendaPickerRequest(repeatEndLabel, endsOn) { endsOn = it }
                    })
                    if (endMode == RepeatEnd.Count) AgendaStepper(stringResource(Res.string.ios_agenda_repeat_count), maxCount, 100_000) { maxCount = it }
                }
            },
            confirmButton = {
                TextButton({ repeatBeforeCustom = null }, enabled = validRepeat) {
                    Text(stringResource(Res.string.ios_agenda_confirm))
                }
            },
            dismissButton = { TextButton(cancel) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    }
    if (chooseScope) AlertDialog(onDismissRequest = { chooseScope = false }, title = { Text(stringResource(Res.string.ios_agenda_edit_repeating)) },
        text = {
            Column {
                val original = initial.rule
                val unchanged = original != null && frequency == original.frequency && interval == original.interval &&
                    weekdays == original.weekdays && monthDays == original.monthDays && months == original.months &&
                    ruleEnd == original.end && count == original.count
                if (frequency == null || unchanged) {
                    TextButton({ chooseScope = false; save(RepeatEditScope.OnlyThis) }) { Text(stringResource(Res.string.ios_agenda_only_this)) }
                } else Text(stringResource(Res.string.ios_agenda_repeat_scope_help))
                TextButton({ chooseScope = false; save(RepeatEditScope.EntireSeries) }) { Text(stringResource(Res.string.ios_agenda_whole_series)) }
            }
        }, confirmButton = { TextButton({ chooseScope = false }) { Text(stringResource(Res.string.ios_agenda_cancel)) } })
    datePicker?.let { picker ->
        val selected = picker.current?.agendaDate() ?: today
        val firstYear = minOf(today.year - 1, selected.year)
        val lastYear = maxOf(today.year + 20, selected.year)
        val monthNames = stringArrayResource(Res.array.ios_agenda_month_names)
        var year by remember(picker) { mutableStateOf(selected.year) }
        var month by remember(picker) { mutableStateOf(selected.month.ordinal + 1) }
        var day by remember(picker) { mutableStateOf(selected.day) }
        val dayCount = LocalDate(year, month, 1).plus(1, kotlinx.datetime.DateTimeUnit.MONTH)
            .plus(-1, kotlinx.datetime.DateTimeUnit.DAY).day
        AgendaWheelDialog(picker.label, cancel = { datePicker = null }, confirm = {
            picker.select(LocalDate(year, month, day.coerceAtMost(dayCount)).toString())
            datePicker = null
        }, clear = picker.clear?.takeIf { picker.current != null }?.let { clear ->
            { clear(); datePicker = null }
        }) {
            AgendaWheel(lastYear - firstYear + 1, selected.year - firstYear, Modifier.weight(1f),
                label = { (firstYear + it).toString() }) { year = firstYear + it }
            WheelDivider()
            AgendaWheel(12, selected.month.ordinal, Modifier.weight(1.2f),
                label = { monthNames[it] }) { month = it + 1 }
            WheelDivider()
            key(dayCount) {
                AgendaWheel(dayCount, day.coerceAtMost(dayCount) - 1, Modifier.weight(1f),
                    label = { (it + 1).toString() }) { day = it + 1 }
            }
        }
    }
    timePicker?.let { picker ->
        val selected = picker.current?.editorTime() ?: LocalTime(13, 0)
        var hour by remember(picker) { mutableStateOf(selected.hour) }
        var minute by remember(picker) { mutableStateOf(selected.minute) }
        AgendaWheelDialog(stringResource(Res.string.ios_agenda_choose_time), clock = true,
            cancel = { timePicker = null }, confirm = {
                picker.select(LocalTime(hour, minute).toString())
                timePicker = null
            }) {
            AgendaWheel(24, selected.hour, Modifier.weight(1f)) { hour = it }
            WheelDivider()
            AgendaWheel(60, selected.minute, Modifier.weight(1f)) { minute = it }
        }
    }
}

private enum class DetailField { Flag, Time, Location, Reminder }
private enum class IosQuickPicker { DATE, FLAG }

@Composable
private fun IosQuickAddActions(
    picker: IosQuickPicker?,
    setPicker: (IosQuickPicker) -> Unit,
    today: LocalDate,
    selectedDate: LocalDate?,
    flag: Long,
    selectDate: (LocalDate?) -> Unit,
    selectFlag: (Long) -> Unit,
    customDate: () -> Unit,
    advanced: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val flagTint = agendaFlagColors.getOrNull(flag.toInt() - 1)
    val noValue = stringResource(Res.string.ios_agenda_quick_none)
    val presets = listOf(
        null to noValue,
        today to stringResource(Res.string.ios_agenda_today),
        today.plus(1, kotlinx.datetime.DateTimeUnit.DAY) to stringResource(Res.string.ios_agenda_tomorrow),
        today.plus(7, kotlinx.datetime.DateTimeUnit.DAY) to stringResource(Res.string.ios_agenda_quick_next_week)
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val dateWidth = if (picker == IosQuickPicker.FLAG) Modifier.width(48.dp) else Modifier.weight(1f)
        Box(dateWidth.height(48.dp).clip(CircleShape).background(agendaControlColor()),
            contentAlignment = Alignment.Center) {
            if (picker == IosQuickPicker.DATE) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    for ((date, label) in presets) {
                        QuickPreset(label, selectedDate == date) { selectDate(date) }
                    }
                    WheelDivider()
                    val custom = selectedDate != null && presets.none { it.first == selectedDate }
                    QuickPreset(if (custom) selectedDate.toString() else stringResource(Res.string.ios_agenda_quick_custom),
                        custom, customDate)
                }
            } else {
                Box(Modifier.fillMaxSize().testTag("agenda-quick-date").clickable(role = Role.Button) { setPicker(IosQuickPicker.DATE) },
                    contentAlignment = Alignment.Center) {
                    Icon(painterResource(Res.drawable.agenda_calendar),
                        stringResource(Res.string.ios_agenda_date), Modifier.size(28.dp),
                        tint = if (selectedDate != null) colors.primary else colors.onSurface.copy(alpha = .5f))
                }
            }
        }
        val flagWidth = if (picker == IosQuickPicker.DATE) Modifier.width(48.dp) else Modifier.weight(1f)
        Box(flagWidth.height(48.dp).clip(CircleShape).background(agendaControlColor()),
            contentAlignment = Alignment.Center) {
            if (picker == IosQuickPicker.FLAG) {
                FlagChoices(flag, selectFlag)
            } else {
                Box(Modifier.fillMaxSize().clickable(role = Role.Button) { setPicker(IosQuickPicker.FLAG) },
                    contentAlignment = Alignment.Center) {
                    Icon(painterResource(if (flagTint == null) Res.drawable.agenda_flag else Res.drawable.agenda_flag_fill),
                        stringResource(Res.string.ios_agenda_flag), Modifier.size(28.dp),
                        tint = flagTint ?: colors.onSurface.copy(alpha = .5f))
                }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp))
            .background(agendaControlColor()).clickable(role = Role.Button, onClick = advanced)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val secondary = colors.onSurface.copy(alpha = .55f)
        Icon(painterResource(Res.drawable.agenda_quick_sliders), null, Modifier.size(28.dp), tint = secondary)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.ios_agenda_advanced), fontSize = 16.sp, lineHeight = 18.sp, color = secondary)
        Spacer(Modifier.weight(1f))
        Icon(painterResource(Res.drawable.agenda_quick_forward), null, Modifier.size(20.dp), tint = colors.onSurface.copy(alpha = .3f))
    }
}

@Composable
private fun AgendaWheel(
    count: Int, initial: Int, modifier: Modifier,
    label: (Int) -> String = { it.toString().padStart(2, '0') },
    onSelect: (Int) -> Unit
) {
    val state = rememberLazyListState(initial)
    val scope = rememberCoroutineScope()
    val centered by remember(state) {
        derivedStateOf {
            val layout = state.layoutInfo
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
            layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2f - center) }?.index ?: initial
        }
    }
    LaunchedEffect(centered) { onSelect(centered) }
    LazyColumn(modifier.height(200.dp), state = state,
        contentPadding = PaddingValues(vertical = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        flingBehavior = rememberSnapFlingBehavior(lazyListState = state)) {
        items(count) { value ->
            Box(Modifier.fillMaxWidth().height(40.dp).clickable {
                scope.launch { state.animateScrollToItem(value) }
            }, contentAlignment = Alignment.Center) {
                Text(label(value), fontSize = (if (value == centered) 17 else 15).sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = when (abs(value - centered)) {
                        0 -> 1f
                        1 -> .45f
                        else -> .2f
                    }))
            }
        }
    }
}

@Composable
private fun AgendaField(
    label: String, value: String, singleLine: Boolean = true, checked: Boolean = false, onChange: (String) -> Unit
) {
    val strike = rememberAgendaStrike()
    val colors = MaterialTheme.colorScheme
    BasicTextField(value, onChange, Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp))
        .semantics { contentDescription = label }.padding(horizontal = 12.dp),
        textStyle = TextStyle(fontSize = 16.sp, color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
        singleLine = singleLine, maxLines = if (singleLine) 1 else 4, onTextLayout = { strike.layout = it },
        decorationBox = { input ->
            Box(Modifier.heightIn(min = 48.dp).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(label, color = colors.onSurfaceVariant, fontSize = 16.sp)
                Box(Modifier.agendaStrike(strike, checked)) { input() }
            }
        })
}

@Composable
private fun AgendaChoices(label: String, content: @Composable () -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

private data class AgendaPickerRequest(
    val label: String, val current: String?, val clear: (() -> Unit)? = null, val select: (String) -> Unit
)

private data class AgendaRepeatOptions(
    val frequency: AgendaFrequency?, val interval: Int, val weekdays: Set<DayOfWeek>,
    val monthDays: Set<Int>, val months: Set<Int>, val end: RepeatEnd, val endDate: String, val count: Int
)

@Composable
private fun AgendaFrequency.localizedLabel() = stringResource(when (this) {
    AgendaFrequency.Daily -> Res.string.ios_agenda_repeat_daily
    AgendaFrequency.Weekly -> Res.string.ios_agenda_repeat_weekly
    AgendaFrequency.Monthly -> Res.string.ios_agenda_repeat_monthly
    AgendaFrequency.Yearly -> Res.string.ios_agenda_repeat_yearly
})

private enum class RepeatEnd(val label: StringResource) {
    Never(Res.string.ios_agenda_repeat_never), Date(Res.string.ios_agenda_repeat_specific_date),
    Count(Res.string.ios_agenda_repeat_specific_count)
}

@Composable
private fun AgendaPickerRow(label: String, value: String?, open: () -> Unit, clear: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(open, modifier = Modifier.weight(1f)) {
            Text(value?.let { "$label  ${it.take(10)}" } ?: label)
        }
        if (value != null && clear != null) TextButton(clear) { Text(stringResource(Res.string.ios_agenda_clear)) }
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
    options.chunked(5).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            row.forEach { value ->
                FilterChip(value in selected, { change(if (value in selected) selected - value else selected + value) },
                    { Text(value.toString(), maxLines = 1) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun EditorSection(title: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) Text(title, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 6.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp)) {
            content()
        }
    }
}

@Composable
private fun EditorSwitch(label: String, value: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .5f))
        ChickenDaySettingsToggle(value, onCheckedChange = null, activeColor = Color(0xFF16C65B))
    }
}

@Composable
private fun EditorChoice(
    label: String, value: String, icon: DrawableResource? = null, clear: (() -> Unit)? = null,
    testId: String? = null, open: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp).then(if (testId == null) Modifier else Modifier.testTag(testId))
            .clickable(role = Role.Button, onClick = open),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(painterResource(icon), null, Modifier.size(28.dp), tint = colors.onSurfaceVariant)
            Text(label, Modifier.weight(1f), color = colors.onSurfaceVariant)
            Box(Modifier.weight(1.5f), contentAlignment = Alignment.CenterEnd) {
                Text(value, Modifier.background(colors.surfaceVariant, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (clear != null) AgendaIconButton(Res.drawable.agenda_cross, stringResource(Res.string.ios_agenda_clear),
            clear, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun EditorGroup(id: Long?, groups: List<IosAgendaGroup>, select: (Long?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val ungrouped = stringResource(Res.string.ios_agenda_ungrouped)
    Box {
        EditorChoice(stringResource(Res.string.ios_agenda_group), groups.firstOrNull { it.id == id }?.name ?: ungrouped,
            icon = Res.drawable.agenda_folder) { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text(ungrouped) }, onClick = { select(null); expanded = false })
            groups.forEach { group ->
                DropdownMenuItem(text = { Text(group.name) }, onClick = { select(group.id); expanded = false })
            }
        }
    }
}

@Composable
private fun EditorTimeSection(
    schedule: IosEditorSchedule, today: LocalDate, defaultStart: LocalTime, change: (IosEditorSchedule) -> Unit,
    showDate: (AgendaPickerRequest) -> Unit, showTime: (AgendaPickerRequest) -> Unit
) {
    val start = stringResource(Res.string.ios_agenda_start_time)
    val end = stringResource(Res.string.ios_agenda_end_time)
    val last = stringResource(Res.string.ios_agenda_end_date)
    EditorSection(stringResource(Res.string.ios_agenda_editor_time)) {
        EditorSwitch(stringResource(Res.string.ios_agenda_all_day), schedule.allDay) {
            change(schedule.allDay(it, today, defaultStart))
        }
        AgendaDivider()
        EditorSwitch(stringResource(Res.string.ios_agenda_time_range), schedule.range) {
            change(schedule.range(it, today, defaultStart))
        }
        AgendaDivider()
        EditorSwitch(stringResource(Res.string.ios_agenda_multi_day), schedule.multiDay) {
            change(schedule.multiDay(it, today))
        }
        if (schedule.multiDay) EditorChoice(last, schedule.endDate.orEmpty()) {
            showDate(AgendaPickerRequest(last, schedule.endDate) { value ->
                value.agendaDate()?.let { change(schedule.selectLastDate(it, today)) }
            })
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
            // Keep the dimmed all-day time tappable: cancelling the wheel does not change mode.
            val shownStart = schedule.shownStart(defaultStart)
            val size = if (schedule.range) Modifier.weight(1f) else Modifier
            EditorClockButton(size, start, shownStart, dimmed = schedule.allDay, testId = "agenda-editor-start-time",
                clear = if (schedule.startTime == null) null else ({ change(schedule.selectStart(null, today)) })) {
                showTime(AgendaPickerRequest(start, shownStart ?: schedule.endTime) {
                    change(schedule.selectStart(it, today))
                })
            }
            if (schedule.range) EditorClockButton(size, end, schedule.endTime, dimmed = false, testId = "agenda-editor-end-time",
                clear = { change(schedule.selectEnd(null, today)) }) {
                showTime(AgendaPickerRequest(end, schedule.endTime) { change(schedule.selectEnd(it, today)) })
            }
        }
    }
}

@Composable
private fun EditorClockButton(
    modifier: Modifier, label: String, time: String?, dimmed: Boolean, testId: String, clear: (() -> Unit)?, open: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f, fill = false).clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant).testTag(testId).semantics { contentDescription = label }.clickable(role = Role.Button, onClick = open)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(time?.take(5) ?: "–:–", style = MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp, fontFeatureSettings = "tnum"),
                color = colors.onSurface.copy(alpha = if (dimmed) .5f else 1f), maxLines = 1)
        }
        if (clear != null) {
            val clearLabel = stringResource(Res.string.ios_agenda_clear)
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = clear),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(Res.drawable.agenda_cross), "$clearLabel $label",
                    Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

private val editorReminderPresets = listOf(
    1 to Res.string.ios_agenda_before_1_min,
    5 to Res.string.ios_agenda_before_5_min,
    30 to Res.string.ios_agenda_before_30_min,
    60 to Res.string.ios_agenda_before_1_hour,
    120 to Res.string.ios_agenda_before_2_hours
)

@Composable
private fun EditorReminderSection(
    schedule: IosEditorSchedule, today: LocalDate, change: (IosEditorSchedule) -> Unit,
    showTime: (AgendaPickerRequest) -> Unit
) {
    val reminder = schedule.reminder
    var menu by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf<IosEditorReminder?>(null) }
    val clockLabel = stringResource(Res.string.ios_agenda_reminder_time)
    val canUseStart = schedule.startTime?.editorTime() != null
    val summary = reminderSummary(reminder)
    fun select(value: IosEditorReminder) {
        change(schedule.withReminder(value, today))
        custom = null
        menu = false
    }
    EditorSection(stringResource(Res.string.ios_agenda_reminder)) {
        Box {
            EditorChoice(clockLabel, summary) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                if (canUseStart) {
                    editorReminderPresets.forEach { (minutes, label) ->
                        DropdownMenuItem(text = { Text(stringResource(label)) },
                            onClick = { select(reminder.beforeStart(minutes)) })
                    }
                } else {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_due_morning)) },
                        onClick = { select(reminder.morning()) })
                }
                DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_quick_custom)) },
                    onClick = {
                        menu = false
                        custom = reminder.copy(mode = when {
                            !canUseStart || reminder.mode == "BeforeDueDate" -> "BeforeDueDate"
                            else -> "BeforeStart"
                        })
                    })
                DropdownMenuItem(text = { Text(stringResource(Res.string.ios_agenda_quick_none)) },
                    onClick = { select(reminder.copy(mode = null)) })
            }
        }
        AgendaDivider()
        EditorSwitch(stringResource(Res.string.ios_agenda_persistent), reminder.persistent, reminder.mode != null) {
            select(reminder.copy(persistent = it))
        }
        AgendaDivider()
        EditorSwitch(stringResource(Res.string.ios_agenda_strong), reminder.strong, reminder.mode != null) {
            select(reminder.copy(strong = it))
        }
        if (reminder.mode != null && (reminder.strong || reminder.persistent)) {
            Text(stringResource(Res.string.ios_agenda_reminder_system_limits),
                Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
    custom?.let { value ->
        val byStart = value.mode == "BeforeStart"
        val valid = value.validFor(schedule.withReminder(value, today))
        AlertDialog(onDismissRequest = { custom = null },
            title = { Text(stringResource(Res.string.ios_agenda_custom_reminder)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canUseStart) AgendaChoices(stringResource(Res.string.ios_agenda_reminder)) {
                        FilterChip(byStart, { custom = value.copy(mode = "BeforeStart") },
                            { Text(stringResource(Res.string.ios_agenda_before_start)) })
                        FilterChip(!byStart, { custom = value.copy(mode = "BeforeDueDate") },
                            { Text(stringResource(Res.string.ios_agenda_due_reminder)) })
                    }
                    OutlinedTextField(
                        value = if (byStart) value.minutes else value.days,
                        onValueChange = { number ->
                            custom = if (byStart) value.copy(minutes = number) else value.copy(days = number)
                        },
                        label = { Text(stringResource(if (byStart) Res.string.ios_agenda_minutes_early
                            else Res.string.ios_agenda_days_early)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, isError = !valid
                    )
                    if (!byStart) AgendaPickerRow(clockLabel, value.time, open = {
                        showTime(AgendaPickerRequest(clockLabel, value.time) { custom = custom?.copy(time = it) })
                    })
                }
            },
            confirmButton = { TextButton({ select(value) }, enabled = valid) { Text(stringResource(Res.string.ios_agenda_confirm)) } },
            dismissButton = { TextButton({ custom = null }) { Text(stringResource(Res.string.ios_agenda_cancel)) } }
        )
    }
}

@Composable
private fun EditorChildren(
    originals: List<IosSubTodo>, children: IosEditorChildren, saving: Boolean, change: (IosEditorChildren) -> Unit
) {
    val originalChecks = remember(originals) { originals.associate { it.id to it.completed } }
    var open by remember { mutableStateOf<Long?>(null) }
    val promoteLabel = stringResource(Res.string.ios_agenda_promote_child)
    val removeLabel = stringResource(Res.string.ios_agenda_remove)
    for ((id, title) in children.text) key(id) {
        if (id in children.promoted || id in children.removed) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (id in children.promoted) Res.string.ios_agenda_child_promoting
                    else Res.string.ios_agenda_child_removing, title), Modifier.weight(1f), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ change(children.undo(id)) }, enabled = !saving) {
                    Text(stringResource(Res.string.ios_agenda_child_undo))
                }
            }
        } else {
            val original = originalChecks[id] == true
            val promote = { open = null; change(children.promote(id)) }
            val remove = { open = null; change(children.remove(id)) }
            AgendaSwipeRow(
                id, open, enabled = !saving, pinned = false, deleted = false, allowPin = false,
                onOpen = { open = it }, pin = {}, delete = remove,
                promote = promote, canPromote = title.isNotBlank()
            ) {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp).semantics {
                    customActions = buildList {
                        if (!saving && title.isNotBlank()) add(CustomAccessibilityAction(promoteLabel) { promote(); true })
                        if (!saving) add(CustomAccessibilityAction(removeLabel) { remove(); true })
                    }
                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgendaCheckbox(children.checked[id] ?: original, enabled = !saving) { state ->
                        open = null
                        change(children.check(id, state, original))
                    }
                    Box(Modifier.weight(1f)) {
                        AgendaField(stringResource(Res.string.ios_agenda_child_clear), title, checked = children.checked[id] ?: original) {
                            open = null
                            change(children.copy(text = children.text + (id to it)))
                        }
                    }
                }
            }
        }
    }
    AgendaField(stringResource(Res.string.ios_agenda_child_add), children.additions, singleLine = false) {
        change(children.copy(additions = it))
    }
}

@Composable
private fun reminderSummary(reminder: IosEditorReminder): String {
    val preset = editorReminderPresets.firstOrNull { it.first == reminder.minutes.toIntOrNull() }?.second
    return when (reminder.mode) {
        "BeforeStart" -> if (preset != null) stringResource(preset)
            else stringResource(Res.string.ios_agenda_before_minutes, reminder.minutes)
        "BeforeDueDate" -> if (reminder.days == "0") stringResource(Res.string.ios_agenda_on_due_date, reminder.time)
            else stringResource(Res.string.ios_agenda_before_days, reminder.days, reminder.time)
        else -> stringResource(Res.string.ios_agenda_quick_none)
    }
}

@Composable
private fun QuickPreset(label: String, active: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.height(48.dp).semantics { selected = active }.clickable(role = Role.Button, onClick = choose)
        .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 15.sp, maxLines = 1, color = if (active) colors.onSurface else colors.onSurfaceVariant)
    }
}

@Composable
private fun FlagChoices(flag: Long, select: (Long) -> Unit) {
    val labels = stringArrayResource(Res.array.ios_agenda_flag_colors)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        QuickPreset(stringResource(Res.string.ios_agenda_quick_none), flag == 0L) { select(0L) }
        WheelDivider()
        for ((index, color) in agendaFlagColors.withIndex()) {
            val active = flag == index + 1L
            Box(Modifier.size(32.dp, 48.dp).semantics {
                contentDescription = labels[index + 1]
                selected = active
            }.clickable(role = Role.Button) { select(index + 1L) }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(28.dp).then(if (active) Modifier.border(2.dp, color, CircleShape) else Modifier)
                    .padding(4.dp).background(color, CircleShape))
            }
        }
    }
}

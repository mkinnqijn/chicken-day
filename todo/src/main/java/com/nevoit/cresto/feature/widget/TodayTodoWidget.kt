package com.nevoit.cresto.feature.widget

import android.content.Context
import com.nevoit.cresto.data.todo.isLibraryProtected
import android.content.Intent
import android.appwidget.AppWidgetManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.glance.*
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.AppWidgetId
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity as actionStartWidgetActivity
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.nevoit.cresto.MainActivity
import com.nevoit.cresto.R
import com.nevoit.cresto.BuildConfig
import com.nevoit.cresto.data.todo.EXTRA_TODO_ID
import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.feature.detail.DetailActivity
import com.nevoit.cresto.feature.settings.util.SettingsManager
import com.nevoit.cresto.theme.resolveAppColors
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext
import java.time.LocalDate
import java.time.LocalDateTime
import androidx.glance.color.ColorProvider as DayNightColorProvider

const val EXTRA_WIDGET_ADD_TODO = "widget_add_todo"
private const val ACTION_WIDGET_ADD_TODO = "com.nevoit.cresto.action.WIDGET_ADD_TODO"

fun widgetAddTodoIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java)
        .setAction(ACTION_WIDGET_ADD_TODO)
        .putExtra(EXTRA_WIDGET_ADD_TODO, true)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

internal val WidgetRefreshKey = longPreferencesKey("widget_refresh")
internal val WidgetHiddenCompletedKey = stringSetPreferencesKey("widget_hidden_completed")
internal fun recentWidgetHiddenTokens(tokens: Set<String>, now: LocalDateTime = LocalDateTime.now()): Set<String> =
    tokens.filterTo(mutableSetOf()) { token ->
        runCatching { LocalDateTime.parse(token.substringAfter(':')) >= now.minusDays(1) }.getOrDefault(false)
    }

internal val WidgetTodoIdKey = ActionParameters.Key<Int>(EXTRA_TODO_ID)
internal val WidgetTodoCompletedKey = ActionParameters.Key<Boolean>("widget_todo_completed")
internal val WidgetTodoCompletionTokenKey = ActionParameters.Key<String>("widget_todo_completion_token")
private const val WIDGET_LAYOUT_LOG_TAG = "CrestoWidgetLayout"
internal const val HIDE_COMPLETED_TOUCH_TARGET_DP = 48

private data class TodayTodoWidgetColors(
    val background: ColorProvider,
    val content: ColorProvider,
    val secondary: ColorProvider,
    val divider: ColorProvider,
    val overdue: ColorProvider,
    val overdueDivider: ColorProvider,
    val primary: ColorProvider,
    val onPrimary: ColorProvider,
    val checkboxOutline: ColorProvider
)

/** One medium widget filling the launcher's allocated space, including 4 x 2 / 4 x 3. */
object TodayTodoWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (context.isLibraryProtected()) {
            provideContent { Text(context.getString(R.string.library_protected)) }
            return
        }
        val repository = GlobalContext.get().get<TodoRepository>()
        androidx.glance.appwidget.state.updateAppWidgetState(context, id) { prefs ->
            val previous = prefs[WidgetHiddenCompletedKey].orEmpty()
            val recent = recentWidgetHiddenTokens(previous)
            if (previous != recent) prefs[WidgetHiddenCompletedKey] = recent
        }
        val initialTodos = repository.todosForDisplay.first()
        val appWidgetId = (id as? AppWidgetId)?.appWidgetId
        provideContent {
            // The revision makes the date window advance after midnight or a time-zone change.
            val revision = currentState(WidgetRefreshKey)
            val hiddenCompletedTokens = currentState(WidgetHiddenCompletedKey) ?: emptySet()
            val today = remember(revision) { LocalDate.now() }
            val todos by repository.todosForDisplay.collectAsState(initial = initialTodos)
            val todoItems = todos.map { it.todoItem }
            val now = remember(revision, todos) { LocalDateTime.now() }
            val showOverdue = SettingsManager.isWidgetShowOverdueState.value
            val overdueLimit = SettingsManager.widgetOverdueLimitState.intValue
            val normalSections = upcomingWidgetSections(
                todos = todoItems,
                today = today,
                now = now,
                hiddenCompletedTokens = hiddenCompletedTokens
            )
            val overdueSection = if (showOverdue) {
                overdueWidgetSection(
                    todos = todoItems,
                    today = today,
                    now = now,
                    limit = overdueLimit,
                    hiddenCompletedTokens = hiddenCompletedTokens
                )
            } else null
            val sections = listOfNotNull(overdueSection) + normalSections
            TodayTodoWidgetContent(
                context = context,
                today = today,
                sections = sections,
                appWidgetId = appWidgetId
            )
        }
    }
}

@Composable
private fun rememberTodayTodoWidgetColors(context: Context): TodayTodoWidgetColors {
    val dynamicColor = SettingsManager.isUseDynamicColorState.value
    val customPrimaryEnabled = SettingsManager.isCustomPrimaryColorEnabledState.value
    val themePrimaryColorArgb = SettingsManager.themePrimaryColorState.intValue

    return remember(context, dynamicColor, customPrimaryEnabled, themePrimaryColorArgb) {
        val lightColors = resolveAppColors(
            context = context,
            isDark = false,
            dynamicColor = dynamicColor,
            customPrimaryEnabled = customPrimaryEnabled,
            themePrimaryColorArgb = themePrimaryColorArgb
        )
        val darkColors = resolveAppColors(
            context = context,
            isDark = true,
            dynamicColor = dynamicColor,
            customPrimaryEnabled = customPrimaryEnabled,
            themePrimaryColorArgb = themePrimaryColorArgb
        )
        TodayTodoWidgetColors(
            background = ColorProvider(R.color.chicken_day_widget_background),
            content = DayNightColorProvider(
                day = lightColors.content,
                night = darkColors.content
            ),
            secondary = DayNightColorProvider(
                day = lightColors.content.copy(alpha = 0.45f),
                night = darkColors.content.copy(alpha = 0.5f)
            ),
            divider = DayNightColorProvider(
                day = lightColors.content.copy(alpha = 0.08f),
                night = darkColors.content.copy(alpha = 0.12f)
            ),
            overdue = DayNightColorProvider(
                day = lightColors.error.copy(alpha = 0.48f),
                night = darkColors.error.copy(alpha = 0.54f)
            ),
            overdueDivider = DayNightColorProvider(
                day = lightColors.error.copy(alpha = 0.26f),
                night = darkColors.error.copy(alpha = 0.32f)
            ),
            primary = DayNightColorProvider(
                day = lightColors.primary,
                night = darkColors.primary
            ),
            onPrimary = DayNightColorProvider(
                day = lightColors.onPrimary,
                night = darkColors.onPrimary
            ),
            checkboxOutline = DayNightColorProvider(
                day = lightColors.scrimBold,
                night = darkColors.scrimBold
            )
        )
    }
}

@Composable
private fun TodayTodoWidgetContent(
    context: Context,
    today: LocalDate,
    sections: List<WidgetTodoSection>,
    appWidgetId: Int?
) {
    val colors = rememberTodayTodoWidgetColors(context)
    // Glance replaces these composition locals as soon as the launcher resizes this instance.
    val size = LocalSize.current
    val options = LocalAppWidgetOptions.current
    val legacyOptions = options.toLauncherOptions().takeUnless {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            options.containsKey(AppWidgetManager.OPTION_APPWIDGET_SIZES)
    }
    val orientation = context.resources.configuration.orientation
    val widgetHeight = legacyOptions?.heightForOrientation(orientation)
        ?.takeIf { it > 0 }?.dp ?: size.height
    val widgetWidth = legacyOptions?.widthForOrientation(orientation)
        ?.takeIf { it > 0 }?.dp ?: size.width
    val expanded = widgetHeight >= 320.dp
    val spacious = widgetHeight >= 180.dp
    val topChromeHeight = when {
        expanded -> 76.dp
        spacious -> 65.dp
        else -> 59.dp
    }
    val availableHeightDp = (widgetHeight - topChromeHeight).value
    if (BuildConfig.DEBUG) {
        Log.d(
            WIDGET_LAYOUT_LOG_TAG,
            "render appWidgetId=$appWidgetId local=$size " +
                "chosen=${widgetWidth.value}x${widgetHeight.value}dp " +
                "availableHeight=$availableHeightDp"
        )
    }
    val visibleSections = fitWidgetSections(
        sections = sections,
        availableHeightDp = availableHeightDp,
        fullRowHeightDp = { todo ->
            estimateWidgetTodoRowHeight(
                todo = todo,
                widgetWidthDp = widgetWidth.value,
                expanded = expanded,
                spacious = spacious,
                compact = false
            )
        },
        compactRowHeightDp = { todo ->
            estimateWidgetTodoRowHeight(
                todo = todo,
                widgetWidthDp = widgetWidth.value,
                expanded = expanded,
                spacious = spacious,
                compact = true
            )
        },
        sectionHeaderHeightDp = when {
            expanded -> 20f
            spacious -> 17f
            else -> 15f
        },
        onSectionDecision = { trace ->
            if (BuildConfig.DEBUG) {
                Log.d(
                    WIDGET_LAYOUT_LOG_TAG,
                        "section appWidgetId=$appWidgetId " +
                        "date=${trace.date} overdue=${trace.isOverdue} " +
                        "available=${trace.availableHeightDp} consumed=${trace.consumedHeightDp} " +
                        "remainingBefore=${trace.remainingHeightDp} " +
                        "spacing=${trace.sectionSpacingHeightDp} " +
                        "header=${trace.sectionHeaderHeightDp} " +
                        "firstFull=${trace.firstFullRowHeightDp} " +
                        "firstCompact=${trace.firstCompactRowHeightDp} " +
                        "result=${trace.firstRowFit}"
                )
            }
        }
    )
    val addIntent = widgetAddTodoIntent(context)
    val openApp = actionStartActivity<MainActivity>()

    Column(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground()
            .background(colors.background).cornerRadius(24.dp)
            .padding(
                horizontal = if (expanded) 20.dp else 16.dp,
                vertical = when {
                    expanded -> 16.dp
                    spacious -> 12.dp
                    else -> 10.dp
                }
            )
    ) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = context.getString(R.string.todos),
                modifier = GlanceModifier.defaultWeight().clickable(openApp),
                style = TextStyle(
                    color = colors.content,
                    fontSize = if (expanded) 22.sp else 19.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Box(GlanceModifier.size(36.dp).clickable(actionRunCallback<CloudSyncTodoWidgetAction>()),
                contentAlignment = Alignment.Center) {
                Image(ImageProvider(R.drawable.ic_widget_cloud_sync), context.getString(R.string.widget_cloud_sync),
                    modifier = GlanceModifier.size(22.dp), colorFilter = ColorFilter.tint(colors.primary))
            }
            Box(GlanceModifier.size(if (expanded) 40.dp else 36.dp).clickable(actionStartWidgetActivity(addIntent)),
                contentAlignment = Alignment.Center) {
                Image(ImageProvider(R.drawable.ic_add), context.getString(R.string.add_new_todo),
                    modifier = GlanceModifier.size(if (expanded) 26.dp else 24.dp),
                    colorFilter = ColorFilter.tint(colors.primary))
            }
        }
        Spacer(GlanceModifier.height(if (expanded) 7.dp else if (spacious) 5.dp else 2.dp))
        if (visibleSections.isEmpty()) {
            Box(GlanceModifier.fillMaxWidth().defaultWeight().clickable(openApp), contentAlignment = Alignment.CenterStart) {
                Text(context.getString(R.string.upcoming_widget_empty),
                    style = TextStyle(color = colors.secondary, fontSize = 14.sp))
            }
        } else {
            Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
                visibleSections.forEachIndexed { sectionIndex, section ->
                    Column(GlanceModifier.fillMaxWidth()) {
                        if (sectionIndex > 0) {
                            WidgetDivider(
                                colors = colors,
                                overdueBoundary = section.isOverdue ||
                                    visibleSections[sectionIndex - 1].isOverdue
                            )
                            Spacer(GlanceModifier.height(2.dp))
                        }
                        WidgetDateHeader(
                            context = context,
                            today = today,
                            section = section,
                            colors = colors,
                            expanded = expanded
                        )
                        // RemoteViews limits the number of direct children in a container.
                        // Chunk rows into nested columns so a tall widget can keep growing.
                        section.todos.chunked(8).forEachIndexed { chunkIndex, chunk ->
                            Column(GlanceModifier.fillMaxWidth()) {
                                chunk.forEachIndexed { todoIndex, todo ->
                                    Column(GlanceModifier.fillMaxWidth()) {
                                        if (chunkIndex > 0 || todoIndex > 0) {
                                            WidgetDivider(colors = colors, startPadding = 26.dp)
                                        }
                                        TodayTodoRow(
                                            context = context,
                                            todo = todo,
                                            colors = colors,
                                            spacious = spacious,
                                            expanded = expanded,
                                            widgetWidthDp = widgetWidth.value,
                                            compact = todo.id in section.compactTodoIds
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Box(GlanceModifier.fillMaxWidth().defaultWeight().clickable(openApp)) {}
            }
        }
    }
}

@Composable
private fun WidgetDateHeader(
    context: Context,
    today: LocalDate,
    section: WidgetTodoSection,
    colors: TodayTodoWidgetColors,
    expanded: Boolean
) {
    val label = if (section.isOverdue) {
        context.getString(R.string.overdue)
    } else {
        widgetDateLabel(
            date = section.date,
            today = today,
            todayLabel = context.getString(R.string.today),
            tomorrowLabel = context.getString(R.string.tomorrow),
            dayAfterTomorrowLabel = context.getString(R.string.day_after_tomorrow)
        )
    }
    val count = context.resources.getQuantityString(
        R.plurals.widget_date_total,
        section.totalCount,
        section.totalCount
    )
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            modifier = GlanceModifier.defaultWeight(),
            style = TextStyle(
                color = if (section.isOverdue) colors.overdue else colors.secondary,
                fontSize = when {
                    section.isOverdue && expanded -> 16.sp
                    section.isOverdue -> 14.sp
                    expanded -> 14.sp
                    else -> 12.sp
                },
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1
        )
        Text(
            text = count,
            style = TextStyle(color = colors.secondary, fontSize = if (expanded) 14.sp else 12.sp),
            maxLines = 1
        )
    }
}

@Composable
private fun WidgetDivider(
    colors: TodayTodoWidgetColors,
    startPadding: Dp = 0.dp,
    overdueBoundary: Boolean = false
) {
    Box(
        modifier = GlanceModifier.fillMaxWidth()
            .padding(start = startPadding)
            .height(if (overdueBoundary) 2.dp else 1.dp)
            .background(if (overdueBoundary) colors.overdueDivider else colors.divider)
    ) {}
}

@Composable
private fun TodayTodoRow(
    context: Context,
    todo: TodoItem,
    colors: TodayTodoWidgetColors,
    spacious: Boolean,
    expanded: Boolean,
    widgetWidthDp: Float,
    compact: Boolean
) {
    val location = todo.location.trim()
    val dateRange = todo.widgetDateRange()
    val hasDateRange = dateRange.isNotEmpty()
    val hasTime = todo.startTime != null
    val hasLocation = location.isNotEmpty()
    val titleMaxLines = if (compact) 1 else 4
    val metadataMaxLines = if (compact) 1 else 3
    val completionTouchTarget = when {
        expanded -> 46.dp
        spacious -> 38.dp
        else -> 34.dp
    }
    val rowPadding = if (expanded) 8.dp else if (spacious) 6.dp else 4.dp
    val checkboxWidth = if (expanded) 30.dp else 26.dp
    val checkboxSpacing = if (expanded) 11.dp else 9.dp
    // Keep the control itself clickable, with its artwork inside it. A transparent
    // sibling overlay can lose the tap to the Open App fallback during host redraws.
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = GlanceModifier.width(checkboxWidth + checkboxSpacing)
                .height(completionTouchTarget)
                .clickable(
                    actionRunCallback<ToggleWidgetTodoCompletionAction>(
                        actionParametersOf(
                            WidgetTodoIdKey to todo.id,
                            WidgetTodoCompletedKey to !todo.isCompleted
                        )
                    )
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = GlanceModifier.size(checkboxWidth),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(
                        if (todo.isCompleted) R.drawable.widget_checkbox_background_checked
                        else R.drawable.widget_checkbox_background_unchecked
                    ),
                    contentDescription = context.getString(
                        if (todo.isCompleted) R.string.restore else R.string.done
                    ),
                    modifier = GlanceModifier.size(24.dp),
                    colorFilter = ColorFilter.tint(
                        if (todo.isCompleted) colors.primary else colors.checkboxOutline
                    )
                )
                if (todo.isCompleted) {
                    Image(
                        provider = ImageProvider(R.drawable.widget_checkbox_checkmark_checked),
                        contentDescription = null,
                        modifier = GlanceModifier.size(24.dp),
                        colorFilter = ColorFilter.tint(colors.onPrimary)
                    )
                }
            }
        }
        Row(
            modifier = GlanceModifier.defaultWeight()
                .clickable(actionStartActivity<DetailActivity>(actionParametersOf(WidgetTodoIdKey to todo.id)))
                .padding(vertical = rowPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = todo.title,
                modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(
                    color = if (todo.isCompleted) colors.secondary else colors.content,
                    fontSize = if (expanded) 16.sp else 14.sp,
                    textDecoration = if (todo.isCompleted) TextDecoration.LineThrough
                    else TextDecoration.None
                ),
                maxLines = titleMaxLines
            )
            if (hasDateRange || hasTime || hasLocation) {
                Spacer(GlanceModifier.width(8.dp))
                Column(
                    GlanceModifier.width(
                        widgetMetadataWidth(widgetWidthDp, expanded, spacious, todo.isCompleted).dp
                    )
                ) {
                    if (hasDateRange) {
                        WidgetMetadata(
                            icon = R.drawable.ic_calendar,
                            text = dateRange,
                            colors = colors,
                            expanded = expanded,
                            maxLines = 1
                        )
                    }
                    if (hasDateRange && (hasTime || hasLocation)) {
                        Spacer(GlanceModifier.height(2.dp))
                    }
                    if (hasTime) {
                        WidgetMetadata(
                            icon = R.drawable.ic_clock,
                            text = todo.widgetTime(),
                            colors = colors,
                            expanded = expanded,
                            maxLines = 1
                        )
                    }
                    if (hasTime && hasLocation) {
                        Spacer(GlanceModifier.height(2.dp))
                    }
                    if (hasLocation) {
                        WidgetMetadata(
                            icon = R.drawable.ic_location,
                            text = location,
                            colors = colors,
                            expanded = expanded,
                            maxLines = metadataMaxLines
                        )
                    }
                }
            }
        }
        if (todo.isCompleted) {
            Spacer(GlanceModifier.width(4.dp))
            Box(GlanceModifier.padding(vertical = rowPadding)) {
                Box(
                    modifier = GlanceModifier
                        .size(HIDE_COMPLETED_TOUCH_TARGET_DP.dp)
                        .clickable(
                            actionRunCallback<HideCompletedTodoFromWidgetAction>(
                                actionParametersOf(
                                    WidgetTodoCompletionTokenKey to todo.widgetCompletionToken()
                                )
                            )
                        ),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    // Keep the glyph centered in its original trailing footprint.
                    Box(
                        modifier = GlanceModifier.width(if (expanded) 32.dp else 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_delete_outlined),
                            contentDescription = context.getString(R.string.hide_completed_from_widget),
                            modifier = GlanceModifier.size(if (expanded) 17.dp else 15.dp),
                            colorFilter = ColorFilter.tint(colors.secondary)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetMetadata(
    icon: Int,
    text: String,
    colors: TodayTodoWidgetColors,
    expanded: Boolean,
    maxLines: Int
) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = null,
            modifier = GlanceModifier.size(if (expanded) 17.dp else 15.dp),
            colorFilter = ColorFilter.tint(colors.secondary)
        )
        Spacer(GlanceModifier.width(3.dp))
        Text(
            text = text,
            modifier = GlanceModifier.defaultWeight(),
            style = TextStyle(color = colors.secondary, fontSize = if (expanded) 14.sp else 12.sp),
            maxLines = maxLines
        )
    }
}

private fun widgetMetadataWidth(widgetWidthDp: Float, expanded: Boolean, spacious: Boolean, completed: Boolean): Float {
    val maximum = when {
        expanded -> 148f
        spacious -> 126f
        else -> 112f
    }
    val fixedWidth = (if (expanded) 40f + 41f else 32f + 35f) + 8f +
        if (completed) HIDE_COMPLETED_TOUCH_TARGET_DP + 4f else 0f
    return (widgetWidthDp - fixedWidth - 56f).coerceIn(0f, maximum)
}

internal fun estimateWidgetTodoRowHeight(
    todo: TodoItem,
    widgetWidthDp: Float,
    expanded: Boolean,
    spacious: Boolean,
    compact: Boolean
): Float {
    val horizontalPadding = if (expanded) 40f else 32f
    val checkboxAndSpacing = if (expanded) 41f else 35f
    val metadataWidth = widgetMetadataWidth(widgetWidthDp, expanded, spacious, todo.isCompleted) + 8f
    val hideButtonWidth = if (todo.isCompleted) {
        HIDE_COMPLETED_TOUCH_TARGET_DP + 4f
    } else {
        0f
    }
    val hasDateRange = todo.widgetDateRange().isNotEmpty()
    val hasMetadata = hasDateRange || todo.startTime != null || todo.location.isNotBlank()
    val titleWidth = (widgetWidthDp - horizontalPadding - checkboxAndSpacing -
        hideButtonWidth - if (hasMetadata) metadataWidth else 0f).coerceAtLeast(56f)
    val titleFontSize = if (expanded) 16f else 14f
    val titleMaxLines = if (compact) 1 else 4
    val titleLines = estimateTextLines(todo.title, titleWidth, titleFontSize, titleMaxLines)
    val titleHeight = titleLines * if (expanded) 20f else 18f

    val metadataTextWidth = metadataWidth - 8f - if (expanded) 20f else 18f
    val metadataFontSize = if (expanded) 14f else 12f
    val locationLines = if (todo.location.isBlank()) {
        0
    } else {
        estimateTextLines(
            text = todo.location.trim(),
            availableWidthDp = metadataTextWidth,
            fontSizeSp = metadataFontSize,
            maxLines = if (compact) 1 else 3
        )
    }
    val metadataLineHeight = if (expanded) 18f else 16f
    val metadataRows = (if (hasDateRange) 1 else 0) +
        (if (todo.startTime != null) 1 else 0) +
        locationLines
    val metadataHeight = metadataRows * metadataLineHeight +
        (metadataRows - 1).coerceAtLeast(0) * 2f
    val controlHeight = when {
        todo.isCompleted -> HIDE_COMPLETED_TOUCH_TARGET_DP.toFloat()
        expanded -> 30f
        else -> 26f
    }
    val verticalPadding = when {
        expanded -> 16f
        spacious -> 12f
        else -> 8f
    }
    return maxOf(titleHeight, metadataHeight, controlHeight) + verticalPadding
}

private fun estimateTextLines(
    text: String,
    availableWidthDp: Float,
    fontSizeSp: Float,
    maxLines: Int
): Int {
    if (text.isEmpty()) return 1
    val widthUnits = text.sumOf { character ->
        when {
            character.isWhitespace() -> 0.35
            character.code < 128 -> 0.58
            else -> 1.0
        }
    }
    val lineCapacity = (availableWidthDp / fontSizeSp).coerceAtLeast(1f)
    return kotlin.math.ceil(widthUnits / lineCapacity.toDouble()).toInt().coerceIn(1, maxLines)
}

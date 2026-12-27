package com.nevoit.cresto.data.todo

import org.koin.core.annotation.Single

import androidx.room.withTransaction
import com.nevoit.cresto.data.statistics.DailyStat
import com.nevoit.cresto.data.todo.backup.RepeatRuleBackupDto
import com.nevoit.cresto.data.todo.backup.SubTodoBackupDto
import com.nevoit.cresto.data.todo.backup.TodoBackupDto
import com.nevoit.cresto.data.todo.backup.TodoBackupFile
import com.nevoit.cresto.data.todo.backup.TodoGroupBackupDto
import com.nevoit.cresto.data.todo.calendar.CalendarSyncResult
import com.nevoit.cresto.data.todo.calendar.CalendarSyncStatus
import com.nevoit.cresto.data.todo.calendar.CalendarSyncSummary
import com.nevoit.cresto.data.todo.calendar.TodoCalendarSyncManager
import com.nevoit.cresto.data.todo.reminder.TodoReminderChange
import com.nevoit.cresto.data.todo.reminder.todoReminderChanges
import com.nevoit.cresto.feature.settings.util.SettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class DuplicatePolicy {
    SKIP_DUPLICATES,
    IMPORT_ALL
}

data class ImportResult(
    val total: Int,
    val imported: Int,
    val skipped: Int
)

data class RepeatCompletionResult(
    val updatedTodos: List<TodoItem> = emptyList(),
    val insertedTodos: List<TodoItem> = emptyList(),
    val deletedTodos: List<TodoItem> = emptyList()
)

/**
 * A repository that provides a single source of truth for all to-do data.
 * It abstracts the data source (in this case, a Room database) from the rest of the app.
 *
 * @param todoDao The Data Access Object for the to-do items.
 */
@Single
class TodoRepository(
    private val todoDao: TodoDao,
    private val todoDatabase: TodoDatabase,
    private val calendarSyncManager: TodoCalendarSyncManager
) {

    val allTodos: Flow<List<TodoItemWithSubTodos>> = todoDao.getAllTodosWithSubTodos()

    val todosForDisplay: Flow<List<TodoItemWithSubTodos>> = todoDao.getTodosForDisplay()

    val recentlyDeletedTodos: Flow<List<TodoItemWithSubTodos>> =
        todoDao.getRecentlyDeletedTodosWithSubTodos()

    val todoGroups: Flow<List<TodoGroup>> = todoDao.getTodoGroups()

    val todoGroupCounts: Flow<List<TodoGroupCount>> = todoDao.getTodoGroupCounts()

    suspend fun getAllTodoGroupNames(): List<String> {
        return todoDao.getAllTodoGroupsSnapshot().map(TodoGroup::name)
    }

    suspend fun resolveTodoGroupIdByName(groupName: String?): Int? {
        val normalizedName = groupName?.trim().orEmpty()
        if (normalizedName.isEmpty()) return null
        return todoDao.getTodoGroupByNameSnapshot(normalizedName)?.id
    }

    val recentlyDeletedCount: Flow<Int> = todoDao.getRecentlyDeletedCount()

    suspend fun createTodoGroup(name: String, color: Int = 0): Long = todoDatabase.withTransaction {
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty()) { "Group name must not be blank" }
        val usedNames = todoDao.getAllTodoGroupsSnapshot()
            .mapTo(mutableSetOf()) { it.name }
        val sortOrder = todoDao.getNextTodoGroupSortOrder()

        while (true) {
            val uniqueName = resolveTodoGroupName(normalizedName, usedNames)
            val insertedId = todoDao.insertTodoGroup(
                TodoGroup(
                    name = uniqueName,
                    color = color,
                    sortOrder = sortOrder
                )
            )
            if (insertedId != -1L) return@withTransaction insertedId
            usedNames += uniqueName
        }
        throw IllegalStateException("Unable to create todo group")
    }

    suspend fun updateTodoGroup(group: TodoGroup) = todoDatabase.withTransaction {
        val normalizedName = group.name.trim()
        require(normalizedName.isNotEmpty()) { "Group name must not be blank" }
        val usedNames = todoDao.getAllTodoGroupsSnapshot()
            .filter { it.id != group.id }
            .mapTo(mutableSetOf()) { it.name }
        todoDao.updateTodoGroupDetails(
            groupId = group.id,
            name = resolveTodoGroupName(normalizedName, usedNames),
            color = group.color
        )
    }

    suspend fun reorderTodoGroups(orderedGroupIds: List<Int>) = todoDatabase.withTransaction {
        val currentGroupIds = todoDao.getAllTodoGroupsSnapshot().map(TodoGroup::id)
        resolveTodoGroupOrder(currentGroupIds, orderedGroupIds).forEachIndexed { index, groupId ->
            todoDao.updateTodoGroupSortOrder(groupId, index)
        }
    }

    suspend fun deleteTodoGroup(group: TodoGroup) {
        todoDatabase.withTransaction {
            todoDao.clearTodoGroupId(group.id)
            todoDao.deleteTodoGroup(group)
        }
    }

    fun getTodosByDate(date: LocalDate): Flow<List<TodoItemWithSubTodos>> {
        return flow {
            ensureRepeatOccurrencesForDate(date)
            emitAll(todoDao.getTodosByDate(date))
        }
    }

    fun getDatesWithTodo(): Flow<List<LocalDate>> {
        return combine(todosForDisplay, todoDao.getAllRepeatRules(), todoDao.getOccupiedCalendarSlots()) { todos, rules, slots ->
            val occupied = slots.toHashSet()
            val today = LocalDate.now()
            val visibleStart = today.minusYears(1)
            val visibleEnd = today.plusYears(2)
            buildSet {
                todos.forEach { item ->
                    addTodoDateRange(item.todoItem.dueDate, item.todoItem.endDate)
                }
                val templates = todos
                    .map(TodoItemWithSubTodos::todoItem)
                    .filter { it.seriesId != null && it.repeatRuleId != null }
                    .groupBy { it.seriesId to it.repeatRuleId }
                    .mapValues { (_, items) ->
                        items.minWithOrNull(
                            compareBy<TodoItem> { it.generatedFromTodoId != null }
                                .thenBy { it.occurrenceDate ?: it.dueDate }
                                .thenBy { it.id }
                        )
                    }
                rules.filterNot { it.isCompletionDrivenDaily() }.forEach { rule ->
                    val template = templates[rule.seriesId to rule.id] ?: return@forEach
                    val spanDays = template.multiDaySpanDays()
                    rule.unoccupiedStarts(visibleStart, visibleEnd, occupied).forEach { occurrence ->
                        addTodoDateRange(occurrence, occurrence.plusDays(spanDays))
                    }
                }
            }.sorted()
        }
    }

    private suspend fun ensureRepeatOccurrencesForDate(date: LocalDate) {
        todoDatabase.withTransaction {
            todoDao.getAllRepeatRulesSnapshot().filterNot { it.isCompletionDrivenDaily() }.forEach { rule ->
                val seriesItems = todoDao.getTodosBySeriesIdSnapshot(rule.seriesId)
                val templateWithSubTodos = seriesItems
                    .filter { it.todoItem.deletedAt == null && it.todoItem.repeatRuleId == rule.id }
                    .minWithOrNull(
                        compareBy<TodoItemWithSubTodos> {
                            it.todoItem.generatedFromTodoId != null
                        }.thenBy {
                            it.todoItem.occurrenceDate ?: it.todoItem.dueDate
                        }.thenBy { it.todoItem.id }
                    ) ?: return@forEach
                val template = templateWithSubTodos.todoItem
                val spanDays = template.multiDaySpanDays()
                rule.occurrencesBetween(date.minusDays(spanDays), date).forEach occurrences@ { occurrenceDate ->
                    if (todoDao.getTodoBySeriesOccurrenceSnapshot(rule.seriesId, occurrenceDate) != null) {
                        return@occurrences
                    }
                    val generated = template.copy(
                        id = 0,
                        dueDate = occurrenceDate,
                        endDate = template.endDate?.let { occurrenceDate.plusDays(spanDays) },
                        creationDateTime = LocalDateTime.now(),
                        isCompleted = false,
                        completedDateTime = null,
                        deletedAt = null,
                        calendarEventId = null,
                        calendarSyncedAt = null,
                        occurrenceDate = occurrenceDate,
                        generatedFromTodoId = template.id,
                        occurrenceEditedAt = null
                    )
                    val generatedId = todoDao.insertTodo(generated).toInt()
                    templateWithSubTodos.subTodos.forEach { subTodo ->
                        todoDao.insertSubTodoForImport(
                            subTodo.copy(id = 0, parentId = generatedId, isCompleted = false)
                        )
                    }
                }
            }
        }
    }

    private fun RepeatRule.isCompletionDrivenDaily() = frequency == RepeatFrequency.Daily && createNextOnCompletion

    private fun TodoItem.multiDaySpanDays(): Long {
        val start = dueDate ?: return 0
        val end = endDate?.takeUnless { it.isBefore(start) } ?: start
        return ChronoUnit.DAYS.between(start, end)
    }

    private fun MutableSet<LocalDate>.addTodoDateRange(start: LocalDate?, end: LocalDate?) {
        val first = start ?: return
        val last = end?.takeUnless { it.isBefore(first) } ?: first
        var date = first
        while (!date.isAfter(last)) {
            add(date)
            date = date.plusDays(1)
        }
    }

    fun getTodoById(id: Int): Flow<TodoItemWithSubTodos?> {
        return todoDao.getTodoWithSubTodosById(id)
    }

    fun getRepeatRuleById(id: String): Flow<RepeatRule?> {
        return todoDao.getRepeatRuleById(id)
    }

    suspend fun getTodoByIdSnapshot(id: Int): TodoItem? {
        return todoDao.getTodoWithSubTodosByIdSnapshot(id)?.todoItem
    }

    fun getTodosByIds(ids: List<Int>): Flow<List<TodoItemWithSubTodos>> {
        val idChunks = ids.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
        return when (idChunks.size) {
            0 -> throw IllegalArgumentException("ids must not be empty")
            1 -> todoDao.getTodosWithSubTodosByIdsFlow(idChunks.first())
            else -> combine(idChunks.map(todoDao::getTodosWithSubTodosByIdsFlow)) { chunkedTodos ->
                chunkedTodos.flatMap { it }
            }
        }
    }

    suspend fun insert(
        item: TodoItem,
        repeatFrequency: RepeatFrequency? = null,
        repeatRuleConfig: RepeatRuleConfig? = null
    ): Long {
        val id = todoDatabase.withTransaction {
            val repeatConfig = repeatRuleConfig ?: repeatFrequency?.let { frequency ->
                RepeatRuleConfig(frequency = frequency)
            }
            if (repeatConfig == null) {
                return@withTransaction todoDao.insertTodo(item)
            }

            val occurrenceDate = item.dueDate ?: LocalDate.now()
            val seriesId = UUID.randomUUID().toString()
            val ruleId = UUID.randomUUID().toString()
            val rule = repeatConfig.toRepeatRule(ruleId, seriesId, occurrenceDate)
            todoDao.insertRepeatRule(rule)
            todoDao.insertTodo(
                item.copy(
                    repeatRuleId = ruleId,
                    seriesId = seriesId,
                    occurrenceDate = occurrenceDate
                )
            )
        }
        syncTodoByIdIfAutoEnabled(id.toInt())
        return id
    }

    suspend fun update(item: TodoItem) {
        val existingCalendarState =
            todoDao.getTodoWithSubTodosByIdIncludingDeletedSnapshot(item.id)?.todoItem ?: return
        if (existingCalendarState.deletedAt != null) return

        val occurrenceWasEdited = existingCalendarState.generatedFromTodoId != null &&
                existingCalendarState.userEditableSignature() != item.userEditableSignature()
        val itemToPersist = item.copy(
            isPinned = existingCalendarState.isPinned,
            deletedAt = existingCalendarState.deletedAt,
            calendarEventId = item.calendarEventId ?: existingCalendarState.calendarEventId,
            calendarSyncedAt = item.calendarSyncedAt ?: existingCalendarState.calendarSyncedAt,
            occurrenceEditedAt = when {
                item.occurrenceEditedAt != null -> item.occurrenceEditedAt
                occurrenceWasEdited -> LocalDateTime.now()
                else -> existingCalendarState.occurrenceEditedAt
            }
        )
        todoDao.updateTodo(itemToPersist)
        syncTodoByIdIfAutoEnabled(itemToPersist.id)
    }

    suspend fun updateSeriesFromOccurrence(item: TodoItem): List<TodoReminderChange> {
        val seriesId = item.seriesId ?: run {
            val before = getTodoByIdSnapshot(item.id)
            update(item)
            return todoReminderChanges(listOfNotNull(before), listOfNotNull(getTodoByIdSnapshot(item.id)))
        }
        val (updatedIds, changes) = todoDatabase.withTransaction {
            val spanDays = item.multiDaySpanDays()
            val seriesItems = todoDao.getTodosBySeriesIdSnapshot(seriesId)
            val editedOccurrence = seriesItems.firstOrNull { it.todoItem.id == item.id }?.todoItem
            val dateShiftDays = if (editedOccurrence?.dueDate != null && item.dueDate != null) {
                ChronoUnit.DAYS.between(editedOccurrence.dueDate, item.dueDate)
            } else {
                0L
            }
            if (dateShiftDays != 0L) {
                seriesItems.forEach { existing ->
                    todoDao.updateTodo(existing.todoItem.copy(occurrenceDate = null))
                }
                item.repeatRuleId?.let { ruleId ->
                    todoDao.getRepeatRuleByIdSnapshot(ruleId)?.let { rule ->
                        todoDao.updateRepeatRule(
                            rule.copy(
                                anchorDate = rule.anchorDate.plusDays(dateShiftDays),
                                endDate = rule.endDate?.plusDays(dateShiftDays)
                            )
                        )
                    }
                }
            }
            val updatedItems = seriesItems.map { existing ->
                val current = existing.todoItem
                val start = current.dueDate?.plusDays(dateShiftDays)
                val updated = current.copy(
                    title = item.title,
                    notes = item.notes,
                    location = item.location,
                    flag = item.flag,
                    groupId = item.groupId,
                    dueDate = start,
                    endDate = item.endDate?.let { start?.plusDays(spanDays) },
                    startTime = item.startTime,
                    endTime = item.endTime,
                    reminderMode = item.reminderMode,
                    reminderOffsetMinutes = item.reminderOffsetMinutes,
                    reminderDayOffset = item.reminderDayOffset,
                    reminderTime = item.reminderTime,
                    reminderPersistent = item.reminderPersistent,
                    reminderStrong = item.reminderStrong,
                    occurrenceDate = current.occurrenceDate?.plusDays(dateShiftDays),
                    occurrenceEditedAt = LocalDateTime.now()
                )
                todoDao.updateTodo(updated)
                updated
            }
            updatedItems.map(TodoItem::id) to todoReminderChanges(seriesItems.map { it.todoItem }, updatedItems)
        }
        syncCalendarAfterCommit(updatedIds)
        return changes
    }

    suspend fun deleteSeries(item: TodoItem): List<TodoItem> {
        val seriesId = item.seriesId ?: run {
            delete(item)
            return listOf(item)
        }
        return todoDatabase.withTransaction {
            val series = todoDao.getTodosBySeriesIdSnapshot(seriesId).map { it.todoItem }
            val active = series.filter { it.deletedAt == null }
            if (active.isNotEmpty()) {
                todoDao.softDeleteByIds(active.map(TodoItem::id), LocalDateTime.now())
            }
            // Keep the rule for explicit restoration; deleted rows can never seed the calendar.
            active
        }
    }

    suspend fun updateRepeatRuleForTodo(item: TodoItem, config: RepeatRuleConfig?) {
        val persistedItem =
            todoDao.getTodoWithSubTodosByIdIncludingDeletedSnapshot(item.id)?.todoItem ?: return
        if (persistedItem.deletedAt != null) return

        val updatedItem = todoDatabase.withTransaction {
            val existingRuleId = item.repeatRuleId
            if (config == null) {
                if (existingRuleId != null) todoDao.deleteRepeatRuleById(existingRuleId)
                item.seriesId?.let { seriesId ->
                    todoDao.getTodosBySeriesIdSnapshot(seriesId).forEach { occurrence ->
                        todoDao.updateTodo(
                            occurrence.todoItem.copy(
                                repeatRuleId = null,
                                seriesId = null,
                                occurrenceDate = null,
                                generatedFromTodoId = null,
                                occurrenceEditedAt = null
                            )
                        )
                    }
                }
                val nextItem = item.copy(
                    repeatRuleId = null,
                    seriesId = null,
                    occurrenceDate = null,
                    generatedFromTodoId = null,
                    occurrenceEditedAt = null
                )
                todoDao.updateTodo(nextItem)
                return@withTransaction nextItem
            }

            val existingRule = existingRuleId?.let { todoDao.getRepeatRuleByIdSnapshot(it) }
            val occurrenceDate = item.occurrenceDate ?: item.dueDate ?: LocalDate.now()
            val seriesId = item.seriesId ?: UUID.randomUUID().toString()
            val ruleId = existingRuleId ?: UUID.randomUUID().toString()
            val rule = config.toRepeatRule(
                ruleId,
                seriesId,
                existingRule?.anchorDate ?: occurrenceDate
            )
            if (existingRuleId == null) {
                todoDao.insertRepeatRule(rule)
            } else {
                todoDao.updateRepeatRule(rule)
            }
            val nextItem = item.copy(
                repeatRuleId = ruleId,
                seriesId = seriesId,
                occurrenceDate = occurrenceDate
            )
            todoDao.updateTodo(nextItem)
            nextItem
        }
        syncTodoByIdIfAutoEnabled(updatedItem.id)
    }

    private fun RepeatRuleConfig.toRepeatRule(
        ruleId: String,
        seriesId: String,
        anchorDate: LocalDate
    ): RepeatRule {
        val selectedWeekdays = when (frequency) {
            RepeatFrequency.Weekly -> weekdays
            else -> emptySet()
        }
        val selectedMonthDays = when (frequency) {
            RepeatFrequency.Monthly -> persistedMonthDays()
            else -> emptySet()
        }
        val selectedMonths = when (frequency) {
            RepeatFrequency.Yearly -> months
            else -> emptySet()
        }

        return RepeatRule(
            id = ruleId,
            seriesId = seriesId,
            frequency = frequency,
            interval = interval.coerceAtLeast(1),
            weekdays = selectedWeekdays
                .takeIf { it.isNotEmpty() }
                ?.joinToString(",") { it.name },
            monthDay = selectedMonthDays.singleOrNull(),
            monthDays = selectedMonthDays.toPersistedIntList(1..31),
            months = selectedMonths.toPersistedIntList(1..12),
            endDate = endDate,
            maxOccurrences = maxOccurrences,
            anchorDate = anchorDate
        )
    }

    private fun RepeatRuleConfig.persistedMonthDays(): Set<Int> {
        return monthDays
            .filter { it in 1..31 }
            .toSet()
            .ifEmpty {
                monthDay?.takeIf { it in 1..31 }?.let { setOf(it) }.orEmpty()
            }
    }

    private fun Set<Int>.toPersistedIntList(range: IntRange): String? {
        return filter { it in range }
            .distinct()
            .sorted()
            .takeIf { it.isNotEmpty() }
            ?.joinToString(",")
    }

    suspend fun delete(item: TodoItem) {
        softDeleteByIds(listOf(item.id))
    }

    suspend fun insertSubTodo(item: SubTodoItem) {
        todoDao.insertSubTodo(item)
        todoDao.markOccurrenceEdited(item.parentId, LocalDateTime.now())
        syncTodoByIdIfAutoEnabled(item.parentId)
    }

    internal suspend fun committedSharedReviews(savedIds: Set<String>): Set<String> =
        todoDatabase.withTransaction {
            todoDatabase.openHelper.writableDatabase.reconcileSharedReviews(savedIds)
        }

    suspend fun insertAiGeneratedTodosWithSubTasks(
        aiItems: List<com.nevoit.cresto.data.utils.EventItem>,
        sharedReviewId: String?
    ): List<TodoItem> {
        val insertedTodos = todoDatabase.withTransaction {
            if (sharedReviewId != null && !todoDatabase.openHelper.writableDatabase.claimSharedReview(sharedReviewId)) {
                return@withTransaction emptyList<TodoItem>()
            }
            aiItems.map { eventItem ->
                val todo = TodoItem(
                    title = eventItem.title,
                    isCompleted = eventItem.isCompleted,
                    completedDateTime = if (eventItem.isCompleted) LocalDateTime.now() else null,
                    dueDate = try {
                        LocalDate.parse(eventItem.date, DateTimeFormatter.ISO_LOCAL_DATE)
                    } catch (_: Exception) {
                        LocalDate.now()
                    },
                    startTime = eventItem.startTime?.let {
                        try {
                            LocalTime.parse(it, DateTimeFormatter.ofPattern("HH:mm"))
                        } catch (_: Exception) {
                            null
                        }
                    },
                    endTime = eventItem.endTime?.let {
                        try {
                            LocalTime.parse(it, DateTimeFormatter.ofPattern("HH:mm"))
                        } catch (_: Exception) {
                            null
                        }
                    },
                    reminderMode = eventItem.reminderMode?.let {
                        try {
                            TodoReminderMode.valueOf(it)
                        } catch (_: Exception) {
                            null
                        }
                    },
                    reminderOffsetMinutes = eventItem.reminderOffsetMinutes,
                    reminderDayOffset = eventItem.reminderDayOffset,
                    reminderTime = eventItem.reminderTime?.let {
                        try {
                            LocalTime.parse(it, DateTimeFormatter.ofPattern("HH:mm"))
                        } catch (_: Exception) {
                            null
                        }
                    },
                    groupId = resolveTodoGroupIdByName(eventItem.group),
                    location = eventItem.location?.trim().orEmpty()
                )
                val insertedTodo = todo.copy(
                    id = todoDao.insertTodoForImport(todo).toInt()
                )

                val subTodos = eventItem.subTasks
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .distinct()
                    .map { subTitle ->
                        SubTodoItem(
                            parentId = insertedTodo.id,
                            description = subTitle,
                            isCompleted = eventItem.isCompleted
                        )
                    }

                subTodos.forEach { subTodo ->
                    todoDao.insertSubTodoForImport(subTodo)
                }

                insertedTodo
            }
        }

        if (insertedTodos.isNotEmpty()) syncCalendarAfterCommit(insertedTodos.map { it.id })
        return insertedTodos
    }

    suspend fun updateSubTodo(item: SubTodoItem) {
        todoDao.updateSubTodo(item)
        todoDao.markOccurrenceEdited(item.parentId, LocalDateTime.now())
        syncTodoByIdIfAutoEnabled(item.parentId)
    }

    suspend fun deleteSubTodo(item: SubTodoItem) {
        todoDao.deleteSubTodo(item)
        todoDao.markOccurrenceEdited(item.parentId, LocalDateTime.now())
        syncTodoByIdIfAutoEnabled(item.parentId)
    }

    suspend fun deleteById(id: Int) {
        softDeleteByIds(listOf(id))
    }

    suspend fun deleteByIds(ids: List<Int>) {
        softDeleteByIds(ids)
    }

    private suspend fun softDeleteByIds(ids: List<Int>) {
        if (ids.isEmpty()) return

        val todos = getTodosWithSubTodosByIds(ids)
            .map { it.todoItem }
        if (todos.isEmpty()) return

        todos.forEach { deleteCalendarEventIfPresent(it) }
        val deletedAt = LocalDateTime.now()
        todos.map { it.id }
            .chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
            .forEach { todoDao.softDeleteByIds(it, deletedAt) }
    }

    suspend fun restoreById(id: Int): TodoItem? = restoreByIds(listOf(id)).firstOrNull()

    suspend fun restoreByIds(ids: List<Int>): List<TodoItem> {
        if (ids.isEmpty()) return emptyList()

        val deletedTodos = ids.distinct()
            .chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
            .flatMap { chunk -> todoDao.getTodosWithSubTodosByIdsIncludingDeleted(chunk) }
            .map { it.todoItem }
            .filter { it.deletedAt != null }
        if (deletedTodos.isEmpty()) return emptyList()

        deletedTodos.map { it.id }
            .chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
            .forEach { chunk -> todoDao.restoreByIds(chunk) }
        deletedTodos.forEach { todo ->
            if (todo.calendarEventId != null) {
                syncTodoToCalendar(todo.id)
            } else {
                syncTodoByIdIfAutoEnabled(todo.id)
            }
        }
        return deletedTodos.map { it.copy(deletedAt = null) }
    }

    suspend fun deletePermanentlyById(id: Int) {
        deletePermanentlyByIds(listOf(id))
    }

    suspend fun deletePermanentlyByIds(ids: List<Int>) {
        if (ids.isEmpty()) return

        val deletedTodos = ids.distinct()
            .chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
            .flatMap { chunk -> todoDao.getTodosWithSubTodosByIdsIncludingDeleted(chunk) }
            .map { it.todoItem }
            .filter { it.deletedAt != null }
        if (deletedTodos.isEmpty()) return

        deletedTodos.forEach { deleteCalendarEventIfPresent(it) }
        todoDatabase.withTransaction {
            deletedTodos.map { it.id }.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
                .forEach { chunk -> todoDao.hardDeleteByIds(chunk) }
            deletedTodos.mapNotNull { it.repeatRuleId }.distinct().forEach { todoDao.deleteUnreferencedRule(it) }
        }
    }

    suspend fun deleteExpiredRecentlyDeleted(now: LocalDateTime = LocalDateTime.now()): Int {
        val cutoff = now.minusDays(RECENTLY_DELETED_RETENTION_DAYS)
        val expiredTodos = todoDao.getRecentlyDeletedAtOrBefore(cutoff)
        if (expiredTodos.isEmpty()) return 0

        expiredTodos.forEach { deleteCalendarEventIfPresent(it) }
        return todoDatabase.withTransaction {
            val count = expiredTodos.map { it.id }.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
                .sumOf { ids -> todoDao.hardDeleteRecentlyDeletedByIds(ids, cutoff) }
            expiredTodos.mapNotNull { it.repeatRuleId }.distinct().forEach { todoDao.deleteUnreferencedRule(it) }
            count
        }
    }

    suspend fun updateCompletedStatusByIds(
        ids: List<Int>,
        isCompleted: Boolean,
        completedDateTime: LocalDateTime?
    ): RepeatCompletionResult {
        if (ids.isEmpty()) return RepeatCompletionResult()

        val resolvedCompletedDateTime = if (isCompleted) {
            completedDateTime ?: LocalDateTime.now()
        } else {
            null
        }
        val result = todoDatabase.withTransaction {
            val todosById = getTodosWithSubTodosByIds(ids)
                .associateBy { it.todoItem.id }
            val orderedTodos = ids.mapNotNull(todosById::get)
            val result = RepeatCompletionResultBuilder()
            val simpleTodos = orderedTodos
                .filterNot { it.todoItem.requiresRepeatCompletionHandling() }
            val simpleIds = simpleTodos.map { it.todoItem.id }

            if (simpleIds.isNotEmpty()) {
                simpleIds.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE).forEach { chunk ->
                    todoDao.updateCompletedStatusByIds(
                        ids = chunk,
                        isCompleted = isCompleted,
                        completedDateTime = resolvedCompletedDateTime
                    )
                }
            }

            orderedTodos.forEach { itemWithSubTodos ->
                val todo = itemWithSubTodos.todoItem
                if (!todo.requiresRepeatCompletionHandling()) {
                    result.updatedTodos += todo.copy(
                        isCompleted = isCompleted,
                        completedDateTime = if (isCompleted) {
                            todo.completedDateTime ?: resolvedCompletedDateTime
                        } else {
                            null
                        }
                    )
                } else {
                    if (isCompleted) {
                        completeTodoInTransaction(
                            itemWithSubTodos = itemWithSubTodos,
                            completedDateTime = resolvedCompletedDateTime ?: LocalDateTime.now(),
                            result = result
                        )
                    } else {
                        reopenTodoInTransaction(todo, result)
                    }
                }
            }

            result.build()
        }
        result.deletedTodos.forEach { deleteCalendarEventIfPresent(it) }
        syncTodoIdsIfAutoEnabled(result.insertedTodos.map { it.id })
        return result
    }

    suspend fun getCompletedCountByIds(ids: List<Int>): Int {
        return ids.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
            .sumOf { chunk -> todoDao.getCompletedCountByIds(chunk) }
    }

    suspend fun updatePinned(id: Int, isPinned: Boolean) {
        todoDao.updatePinned(id, isPinned, LocalDateTime.now())
    }

    suspend fun updateFlagByIds(ids: List<Int>, flag: Int) {
        val editedAt = LocalDateTime.now()
        ids.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE).forEach { chunk ->
            todoDao.updateFlagByIds(chunk, flag, editedAt)
        }
    }

    suspend fun markCompletedById(
        id: Int,
        completedDateTime: LocalDateTime
    ): RepeatCompletionResult {
        return updateCompletedStatusByIds(listOf(id), true, completedDateTime)
    }

    suspend fun duplicateByIds(ids: List<Int>): List<TodoItem> {
        if (ids.isEmpty()) return emptyList()

        val insertedTodos = todoDatabase.withTransaction {
            val sourceTodosById = getTodosWithSubTodosByIds(ids)
                .associateBy { it.todoItem.id }
            val orderedSourceTodos = ids.mapNotNull(sourceTodosById::get).asReversed()
            if (orderedSourceTodos.isEmpty()) return@withTransaction emptyList()

            val now = LocalDateTime.now()
            val todoCopies = orderedSourceTodos.mapIndexed { index, source ->
                source.todoItem.copy(
                    id = 0,
                    creationDateTime = now.plusNanos(index * 1000000L),
                    isCompleted = false,
                    isPinned = false,
                    completedDateTime = null,
                    calendarEventId = null,
                    calendarSyncedAt = null,
                    repeatRuleId = null,
                    seriesId = null,
                    occurrenceDate = null,
                    generatedFromTodoId = null,
                    occurrenceEditedAt = null
                )
            }

            val newTodoIds = todoDao.insertTodosForDuplicate(todoCopies)
                .map(Long::toInt)

            val subTodoCopies =
                orderedSourceTodos.zip(newTodoIds).flatMap { (source, newTodoId) ->
                    source.subTodos.map { subTodo ->
                        subTodo.copy(
                            id = 0,
                            parentId = newTodoId
                        )
                    }
                }

            if (subTodoCopies.isNotEmpty()) {
                todoDao.insertSubTodosForDuplicate(subTodoCopies)
            }

            todoCopies.zip(newTodoIds).map { (todo, newTodoId) ->
                todo.copy(id = newTodoId)
            }
        }

        syncTodoIdsIfAutoEnabled(insertedTodos.map { it.id })
        return insertedTodos
    }

    suspend fun mergeByIdsAsSubTodos(ids: List<Int>, newTodoTitle: String): Int {
        if (ids.isEmpty()) return 0

        var sourceTodosForCalendar = emptyList<TodoItem>()
        var mergedTodoId = 0
        val mergedSubTodoCount = todoDatabase.withTransaction {
            val sourceTodosById = getTodosWithSubTodosByIds(ids)
                .associateBy { it.todoItem.id }
            val orderedSourceTodos = ids.mapNotNull(sourceTodosById::get)
            if (orderedSourceTodos.isEmpty()) return@withTransaction 0
            sourceTodosForCalendar = orderedSourceTodos.map { it.todoItem }

            val latestDueDate = orderedSourceTodos
                .mapNotNull { it.todoItem.dueDate }
                .maxOrNull()

            val newTodoId = todoDao.insertTodoForMerge(
                TodoItem(
                    id = 0,
                    title = newTodoTitle,
                    creationDateTime = LocalDateTime.now(),
                    dueDate = latestDueDate
                )
            ).toInt()
            mergedTodoId = newTodoId

            val mergedSubTodos = orderedSourceTodos.flatMap { source ->
                buildList {
                    add(
                        SubTodoItem(
                            id = 0,
                            parentId = newTodoId,
                            description = source.todoItem.title,
                            isCompleted = source.todoItem.isCompleted
                        )
                    )
                    addAll(
                        source.subTodos.map { subTodo ->
                            subTodo.copy(
                                id = 0,
                                parentId = newTodoId
                            )
                        }
                    )
                }
            }

            if (mergedSubTodos.isNotEmpty()) {
                todoDao.insertSubTodosForMerge(mergedSubTodos)
            }

            orderedSourceTodos.map { it.todoItem.id }
                .chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
                .forEach { todoDao.hardDeleteByIds(it) }

            mergedSubTodos.size
        }

        sourceTodosForCalendar.forEach { deleteCalendarEventIfPresent(it) }
        syncTodoByIdIfAutoEnabled(mergedTodoId)
        return mergedSubTodoCount
    }

    fun getTotalCount(): Flow<Int> {
        return todoDao.getTotalCount()
    }

    fun getCompletedCount(): Flow<Int> {
        return todoDao.getCompletedCount()
    }

    fun getDailyStatistics(): Flow<List<DailyStat>> {
        return todoDao.getDailyStats()
    }

    fun getTodoCountByDueDate(date: LocalDate): Flow<Int> {
        return todoDao.getTodoCountByDueDate(date)
    }

    fun getCompletedTodoCountByDueDate(date: LocalDate): Flow<Int> {
        return todoDao.getCompletedTodoCountByDueDate(date)
    }

    fun getTodoCountByDueDateRange(startDate: LocalDate, endDate: LocalDate): Flow<Int> {
        return todoDao.getTodoCountByDueDateRange(startDate, endDate)
    }

    fun getCompletedTodoCountByDueDateRange(
        startDate: LocalDate,
        endDate: LocalDate
    ): Flow<Int> {
        return todoDao.getCompletedTodoCountByDueDateRange(startDate, endDate)
    }

    fun getPendingTodoCount(): Flow<Int> {
        return todoDao.getPendingTodoCount()
    }

    fun getOverdueTodoCount(today: LocalDate): Flow<Int> {
        return todoDao.getOverdueTodoCount(today)
    }

    fun getStalePendingTodoCount(thresholdDate: LocalDate): Flow<Int> {
        return todoDao.getStalePendingTodoCount(thresholdDate)
    }

    fun getOldestPendingReferenceDate(): Flow<LocalDate?> {
        return todoDao.getOldestPendingReferenceDate()
    }

    fun getCompletedStatisticsBetween(
        startDateTime: LocalDateTime,
        endDateTime: LocalDateTime
    ): Flow<List<DailyStat>> {
        return todoDao.getCompletedStatsBetween(startDateTime, endDateTime)
    }

    suspend fun deleteAll() {
        onBeforeClearAllData?.invoke()
        todoDao.getAllTodosSnapshot().forEach { deleteCalendarEventIfPresent(it) }
        todoDatabase.withTransaction {
            todoDao.deleteAllTodos()
            todoDao.deleteAllRepeatRules()
            todoDao.deleteAllGroups()
        }
    }

    private class RepeatCompletionResultBuilder {
        val updatedTodos = mutableListOf<TodoItem>()
        val insertedTodos = mutableListOf<TodoItem>()
        val deletedTodos = mutableListOf<TodoItem>()

        fun build(): RepeatCompletionResult {
            return RepeatCompletionResult(
                updatedTodos = updatedTodos,
                insertedTodos = insertedTodos,
                deletedTodos = deletedTodos
            )
        }
    }

    private suspend fun completeTodoInTransaction(
        itemWithSubTodos: TodoItemWithSubTodos,
        completedDateTime: LocalDateTime,
        result: RepeatCompletionResultBuilder
    ) {
        val todo = itemWithSubTodos.todoItem
        val completedTodo = todo.copy(
            isCompleted = true,
            completedDateTime = todo.completedDateTime ?: completedDateTime
        )
        todoDao.updateTodo(completedTodo)
        result.updatedTodos += completedTodo

        val ruleId = completedTodo.repeatRuleId ?: return
        val seriesId = completedTodo.seriesId ?: return
        val occurrenceDate = completedTodo.occurrenceDate ?: completedTodo.dueDate ?: return
        val rule = todoDao.getRepeatRuleByIdSnapshot(ruleId) ?: return
        val occurrenceCount = todoDao.countTodosBySeriesIdSnapshot(seriesId)
        var nextDate = rule.nextOccurrence(occurrenceDate, occurrenceCount) ?: return
        // Restoring one occurrence must not revive a trashed sibling or stop recurrence at that slot.
        while (true) {
            val existing = todoDao.getTodoBySeriesOccurrenceSnapshot(seriesId, nextDate) ?: break
            if (existing.deletedAt == null) return
            nextDate = rule.nextOccurrence(nextDate, occurrenceCount)?.takeIf { it.isAfter(nextDate) } ?: return
        }

        val nextTodo = completedTodo.copy(
            id = 0,
            dueDate = if (completedTodo.dueDate != null) nextDate else null,
            endDate = if (completedTodo.dueDate != null && completedTodo.endDate != null) {
                nextDate.plusDays(completedTodo.multiDaySpanDays())
            } else {
                null
            },
            creationDateTime = LocalDateTime.now(),
            isCompleted = false,
            completedDateTime = null,
            calendarEventId = null,
            calendarSyncedAt = null,
            occurrenceDate = nextDate,
            generatedFromTodoId = completedTodo.id,
            occurrenceEditedAt = null
        )
        val nextTodoId = todoDao.insertTodo(nextTodo).toInt()
        itemWithSubTodos.subTodos.forEach { subTodo ->
            todoDao.insertSubTodoForImport(
                subTodo.copy(
                    id = 0,
                    parentId = nextTodoId,
                    isCompleted = false
                )
            )
        }
        result.insertedTodos += nextTodo.copy(id = nextTodoId)
    }

    private suspend fun reopenTodoInTransaction(
        todo: TodoItem,
        result: RepeatCompletionResultBuilder
    ) {
        val reopenedTodo = todo.copy(
            isCompleted = false,
            completedDateTime = null
        )
        todoDao.updateTodo(reopenedTodo)
        result.updatedTodos += reopenedTodo

        val generatedTodo = todoDao.getGeneratedTodoFromSnapshot(todo.id) ?: return
        if (!generatedTodo.canDeleteOnReopen()) return
        // Older clients could save these edits without setting occurrenceEditedAt.
        if (generatedTodo.isPinned != todo.isPinned || generatedTodo.flag != todo.flag) return
        if (todoDao.getTodoWithSubTodosByIdSnapshot(generatedTodo.id)?.subTodos?.any { it.isCompleted } == true) return
        todoDao.hardDeleteById(generatedTodo.id)
        result.deletedTodos += generatedTodo
    }

    private fun TodoItem.canDeleteOnReopen(): Boolean {
        return !isCompleted && occurrenceEditedAt == null
    }

    private fun TodoItem.requiresRepeatCompletionHandling(): Boolean {
        return repeatRuleId != null || seriesId != null
    }

    suspend fun getReminderTodosSnapshot(): List<TodoItem> {
        return todoDao.getReminderTodosSnapshot()
    }

    private data class SubTodoFingerprint(
        val description: String,
        val isCompleted: Boolean
    )

    private data class TodoFingerprint(
        val title: String,
        val dueDate: String?,
        val endDate: String?,
        val creationDateTime: String,
        val isCompleted: Boolean,
        val isPinned: Boolean,
        val location: String,
        val notes: String,
        val deletedAt: String?,
        val flag: Int,
        val completedDateTime: String?,
        val startTime: String?,
        val endTime: String?,
        val reminderMode: String?,
        val reminderOffsetMinutes: Int?,
        val reminderDayOffset: Int?,
        val reminderTime: String?,
        val reminderPersistent: Boolean,
        val reminderStrong: Boolean,
        val repeatRuleId: String?,
        val seriesId: String?,
        val occurrenceDate: String?,
        val generatedFromTodoId: Int?,
        val occurrenceEditedAt: String?,
        val subTodos: List<SubTodoFingerprint>,
        val groupName: String? = null
    )

    private val backupJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    suspend fun exportToJson(): String {
        val todos = todoDao.getAllTodosSnapshot()
        val subTodos = todoDao.getAllSubTodosSnapshot()
        val repeatRules = todoDao.getAllRepeatRulesSnapshot()
        val groups = todoDao.getAllTodoGroupsSnapshot()

        val backup = TodoBackupFile(
            exportedAt = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            todos = todos.map {
                TodoBackupDto(
                    id = it.id,
                    title = it.title,
                    dueDate = it.dueDate?.toString(),
                    endDate = it.endDate?.toString(),
                    creationDateTime = it.creationDateTime.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    isCompleted = it.isCompleted,
                    isPinned = it.isPinned,
                    flag = it.flag,
                    completedDateTime = it.completedDateTime?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    startTime = it.startTime?.format(DateTimeFormatter.ISO_LOCAL_TIME),
                    endTime = it.endTime?.format(DateTimeFormatter.ISO_LOCAL_TIME),
                    reminderMode = it.reminderMode?.name,
                    reminderOffsetMinutes = it.reminderOffsetMinutes,
                    reminderDayOffset = it.reminderDayOffset,
                    reminderTime = it.reminderTime?.format(DateTimeFormatter.ISO_LOCAL_TIME),
                    reminderPersistent = it.reminderPersistent,
                    reminderStrong = it.reminderStrong,
                    repeatRuleId = it.repeatRuleId,
                    seriesId = it.seriesId,
                    occurrenceDate = it.occurrenceDate?.toString(),
                    generatedFromTodoId = it.generatedFromTodoId,
                    occurrenceEditedAt = it.occurrenceEditedAt?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    location = it.location,
                    notes = it.notes,
                    groupId = it.groupId,
                    deletedAt = it.deletedAt?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                )
            },
            subTodos = subTodos.map {
                SubTodoBackupDto(
                    id = it.id,
                    parentId = it.parentId,
                    description = it.description,
                    isCompleted = it.isCompleted
                )
            },
            repeatRules = repeatRules.map {
                RepeatRuleBackupDto(
                    id = it.id,
                    seriesId = it.seriesId,
                    frequency = it.frequency.name,
                    interval = it.interval,
                    weekdays = it.weekdays,
                    monthDay = it.monthDay,
                    monthDays = it.monthDays,
                    months = it.months,
                    endDate = it.endDate?.toString(),
                    maxOccurrences = it.maxOccurrences,
                    anchorDate = it.anchorDate.toString(),
                    createNextOnCompletion = it.createNextOnCompletion
                )
            },
            groups = groups.map {
                TodoGroupBackupDto(
                    id = it.id,
                    name = it.name,
                    color = it.color,
                    sortOrder = it.sortOrder
                )
            }
        )

        return backupJson.encodeToString(backup)
    }

    suspend fun importFromJson(
        json: String,
        policy: DuplicatePolicy
    ): ImportResult {
        val backup = backupJson.decodeFromString<TodoBackupFile>(json)
        val importedTodoIds = todoDatabase.withTransaction { insertBackup(backup, policy) }

        syncTodoIdsIfAutoEnabled(importedTodoIds)
        return ImportResult(
            total = backup.todos.size,
            imported = importedTodoIds.size,
            skipped = backup.todos.size - importedTodoIds.size
        )
    }

    private suspend fun insertBackup(backup: TodoBackupFile, policy: DuplicatePolicy): List<Int> {
        val subTodosByParent = backup.subTodos.groupBy { it.parentId }
        // Validate rule dates even when all of that rule's tasks are skipped.
        for (rule in backup.repeatRules) {
            LocalDate.parse(rule.anchorDate)
            rule.endDate?.let(LocalDate::parse)
        }
        val matches = if (policy == DuplicatePolicy.SKIP_DUPLICATES) matchBackup(backup) else BackupMatches()
        val repeatRuleIdMap = matches.rules.toMutableMap()
        val seriesIdMap = matches.series.toMutableMap()
        val groupIdMap = importTodoGroups(backup.groups)
        val todoIdMap = matches.todos.toMutableMap()
        val pendingParents = mutableMapOf<Int, Int>()
        val importedTodoIds = matches.restoreSlots.toMutableList()
        importedTodoIds.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE).forEach { todoDao.restoreByIds(it) }

        val rulesById = backup.repeatRules.associateBy { it.id }
        val knownSeries = backup.repeatRules.mapTo(mutableSetOf()) { it.seriesId }
        val storedRules = todoDao.getAllRepeatRulesSnapshot()
        val usedSeries = storedRules.mapTo(mutableSetOf()) { it.seriesId }
        todoDao.getAllTodosSnapshot().mapNotNullTo(usedSeries) { it.seriesId }
        val usedRules = storedRules.mapTo(mutableSetOf()) { it.id }
        fun importId(source: String, used: MutableSet<String>): String {
            if (source.isNotBlank() && used.add(source)) return source
            return UUID.randomUUID().toString().also(used::add)
        }
        for (todoDto in backup.todos) {
            val relatedSubDtos = subTodosByParent[todoDto.id].orEmpty()
            if (todoDto.id in matches.todos) continue
            val deletedAt = todoDto.deletedAt?.let(LocalDateTime::parse)
            val rule = rulesById[todoDto.repeatRuleId]
            val sourceSeries = todoDto.seriesId?.takeIf(knownSeries::contains) ?: rule?.seriesId
            val mappedSeriesId = sourceSeries?.let { seriesIdMap.getOrPut(it) { importId(it, usedSeries) } }
            val mappedRepeatRuleId = rule?.let {
                repeatRuleIdMap[it.id] ?: importId(it.id, usedRules).also { id ->
                    todoDao.insertRepeatRuleForImport(it.toRepeatRule(id, requireNotNull(mappedSeriesId)))
                    repeatRuleIdMap[it.id] = id
                }
            }
            val mappedGroupId = todoDto.groupId?.let(groupIdMap::get)
            val newTodoId = todoDao.insertTodoForImport(
                TodoItem(
                    id = 0, // auto-generate
                    title = todoDto.title,
                    dueDate = todoDto.dueDate?.let(LocalDate::parse),
                    endDate = todoDto.endDate?.let(LocalDate::parse),
                    creationDateTime = LocalDateTime.parse(todoDto.creationDateTime),
                    isCompleted = todoDto.isCompleted,
                    isPinned = todoDto.isPinned,
                    flag = todoDto.flag,
                    completedDateTime = todoDto.completedDateTime?.let(LocalDateTime::parse),
                    startTime = todoDto.startTime?.let(LocalTime::parse),
                    endTime = todoDto.endTime?.let(LocalTime::parse),
                    reminderMode = todoDto.reminderMode?.let(TodoReminderMode::valueOf),
                    reminderOffsetMinutes = todoDto.reminderOffsetMinutes,
                    reminderDayOffset = todoDto.reminderDayOffset,
                    reminderTime = todoDto.reminderTime?.let(LocalTime::parse),
                    reminderPersistent = todoDto.reminderPersistent,
                    reminderStrong = todoDto.reminderStrong,
                    repeatRuleId = mappedRepeatRuleId,
                    seriesId = mappedSeriesId,
                    occurrenceDate = todoDto.occurrenceDate?.let(LocalDate::parse),
                    generatedFromTodoId = null,
                    occurrenceEditedAt = todoDto.occurrenceEditedAt?.let(LocalDateTime::parse),
                    location = todoDto.location,
                    notes = todoDto.notes,
                    groupId = mappedGroupId,
                    deletedAt = deletedAt
                )
            ).toInt()
            importedTodoIds += newTodoId
            todoIdMap[todoDto.id] = newTodoId

            relatedSubDtos.forEach { subDto ->
                todoDao.insertSubTodoForImport(
                    SubTodoItem(
                        id = 0,
                        parentId = newTodoId,
                        description = subDto.description,
                        isCompleted = subDto.isCompleted
                    )
                )
            }

            todoDto.generatedFromTodoId?.let { pendingParents[newTodoId] = it }
        }
        for ((child, sourceParent) in pendingParents) {
            todoIdMap[sourceParent]?.let { todoDao.setImportedParent(child, it) }
        }
        return importedTodoIds
    }

    private fun TodoItemWithSubTodos.toFingerprint(): TodoFingerprint {
        return TodoFingerprint(
            title = todoItem.title,
            dueDate = todoItem.dueDate?.toString(),
            endDate = todoItem.endDate?.toString(),
            creationDateTime = todoItem.creationDateTime.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            isCompleted = todoItem.isCompleted,
            isPinned = todoItem.isPinned,
            location = todoItem.location,
            notes = todoItem.notes,
            deletedAt = todoItem.deletedAt?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            flag = todoItem.flag,
            completedDateTime = todoItem.completedDateTime?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            startTime = todoItem.startTime?.format(DateTimeFormatter.ISO_LOCAL_TIME),
            endTime = todoItem.endTime?.format(DateTimeFormatter.ISO_LOCAL_TIME),
            reminderMode = todoItem.reminderMode?.name,
            reminderOffsetMinutes = todoItem.reminderOffsetMinutes,
            reminderDayOffset = todoItem.reminderDayOffset,
            reminderTime = todoItem.reminderTime?.format(DateTimeFormatter.ISO_LOCAL_TIME),
            reminderPersistent = todoItem.reminderPersistent,
            reminderStrong = todoItem.reminderStrong,
            repeatRuleId = todoItem.repeatRuleId,
            seriesId = todoItem.seriesId,
            occurrenceDate = todoItem.occurrenceDate?.toString(),
            generatedFromTodoId = todoItem.generatedFromTodoId,
            occurrenceEditedAt = todoItem.occurrenceEditedAt?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            subTodos = subTodos
                .map { SubTodoFingerprint(it.description, it.isCompleted) }
                .sortedWith(
                    compareBy(
                        SubTodoFingerprint::description,
                        SubTodoFingerprint::isCompleted
                    )
                )
        )
    }


    private fun buildFingerprint(
        todo: TodoBackupDto,
        subTodos: List<SubTodoBackupDto>
    ): TodoFingerprint {
        return TodoFingerprint(
            title = todo.title,
            dueDate = todo.dueDate,
            endDate = todo.endDate,
            creationDateTime = LocalDateTime.parse(todo.creationDateTime).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            isCompleted = todo.isCompleted,
            isPinned = todo.isPinned,
            location = todo.location,
            notes = todo.notes,
            deletedAt = todo.deletedAt?.let(LocalDateTime::parse)?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            flag = todo.flag,
            completedDateTime = todo.completedDateTime?.let(LocalDateTime::parse)?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            startTime = todo.startTime?.let(LocalTime::parse)?.format(DateTimeFormatter.ISO_LOCAL_TIME),
            endTime = todo.endTime?.let(LocalTime::parse)?.format(DateTimeFormatter.ISO_LOCAL_TIME),
            reminderMode = todo.reminderMode,
            reminderOffsetMinutes = todo.reminderOffsetMinutes,
            reminderDayOffset = todo.reminderDayOffset,
            reminderTime = todo.reminderTime?.let(LocalTime::parse)?.format(DateTimeFormatter.ISO_LOCAL_TIME),
            reminderPersistent = todo.reminderPersistent,
            reminderStrong = todo.reminderStrong,
            repeatRuleId = todo.repeatRuleId,
            seriesId = todo.seriesId,
            occurrenceDate = todo.occurrenceDate,
            generatedFromTodoId = todo.generatedFromTodoId,
            occurrenceEditedAt = todo.occurrenceEditedAt?.let(LocalDateTime::parse)?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            subTodos = subTodos
                .map { SubTodoFingerprint(it.description, it.isCompleted) }
                .sortedWith(
                    compareBy(
                        SubTodoFingerprint::description,
                        SubTodoFingerprint::isCompleted
                    )
                )
        )
    }

    data class ImportPreviewResult(
        val total: Int,
        val duplicate: Int,
        val unique: Int
    )

    suspend fun previewImportDuplicates(json: String): ImportPreviewResult {
        val backup = backupJson.decodeFromString<TodoBackupFile>(json)
        val duplicates = todoDatabase.withTransaction { matchBackup(backup).duplicateCount }
        return ImportPreviewResult(backup.todos.size, duplicates, backup.todos.size - duplicates)
    }

    private data class BackupMatches(
        val todos: MutableMap<Int, Int> = mutableMapOf(),
        val rules: MutableMap<String, String> = mutableMapOf(),
        val series: MutableMap<String, String> = mutableMapOf(),
        val restoreSlots: MutableSet<Int> = mutableSetOf()
    ) {
        val duplicateCount get() = todos.size - restoreSlots.size
    }

    private fun RepeatRule.normalized(): RepeatRule {
        fun String?.sortedValues() = this?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
            ?.distinct()?.sorted()?.joinToString(",")?.ifEmpty { null }
        return copy(id = "", seriesId = "", weekdays = weekdays.sortedValues(), months = months.sortedValues(),
            monthDays = monthDays.sortedValues() ?: monthDay?.toString(), monthDay = null)
    }

    private suspend fun matchBackup(backup: TodoBackupFile): BackupMatches {
        val matches = BackupMatches()
        val children = backup.subTodos.groupBy { it.parentId }
        val incomingRules = backup.repeatRules.associateBy { it.id }
        val knownSeries = backup.repeatRules.mapTo(mutableSetOf()) { it.seriesId }
        val sourceGroups = backup.groups.associate { it.id to it.name.trim().ifEmpty { null } }
        val localGroups = todoDao.getAllTodoGroupsSnapshot().associate { it.id to it.name }
        val source = backup.todos.associate { row ->
            val rule = incomingRules[row.repeatRuleId]
            row.id to buildFingerprint(row, children[row.id].orEmpty()).copy(
                repeatRuleId = rule?.id,
                seriesId = row.seriesId?.takeIf(knownSeries::contains) ?: rule?.seriesId,
                groupName = sourceGroups[row.groupId]
            )
        }
        val local = todoDao.getBackupTodosWithSubTodos().associate { row ->
            row.todoItem.id to row.toFingerprint().copy(groupName = localGroups[row.todoItem.groupId])
        }
        val sourceRules = incomingRules.mapValues { (_, rule) -> rule.toRepeatRule("", "").normalized() }
        val localRules = todoDao.getAllRepeatRulesSnapshot().associate { it.id to it.normalized() }

        data class Occurrence(val content: TodoFingerprint, val rule: RepeatRule?, val parent: TodoFingerprint?)
        fun TodoFingerprint.content() = copy(seriesId = null, repeatRuleId = null, generatedFromTodoId = null)
        fun occurrences(rows: Map<Int, TodoFingerprint>, rules: Map<String, RepeatRule>) = rows.mapValues { (_, row) ->
            Occurrence(row.content(), rules[row.repeatRuleId], rows[row.generatedFromTodoId]?.content())
        }
        val incoming = occurrences(source, sourceRules)
        val existing = occurrences(local, localRules)
        val localSeries = local.keys.groupBy { local.getValue(it).seriesId }
        val sourceSeries = source.keys.groupBy { source.getValue(it).seriesId }
        val localRuleOwners = todoDao.getAllRepeatRulesSnapshot().associate { it.id to it.seriesId }
        for (rule in backup.repeatRules) {
            if (localRuleOwners[rule.id] == rule.seriesId && rule.seriesId in localSeries &&
                sourceRules[rule.id] == localRules[rule.id]) {
                matches.series[rule.seriesId] = rule.seriesId
                matches.rules[rule.id] = rule.id
            }
        }
        for ((series, ids) in sourceSeries) {
            val selected = if (series == null) null else matches.series[series] ?: continue
            val localIds = localSeries[selected].orEmpty()
            val buckets = localIds.groupBy(existing::getValue).mapValues { (_, values) -> ArrayDeque(values) }
            val slots = localIds.mapNotNull { id -> local.getValue(id).occurrenceDate?.let { it to id } }.toMap()
            for (id in ids) {
                val row = source.getValue(id)
                // A bound series owns each date slot even after a local edit.
                val candidate = if (series != null && row.occurrenceDate != null) slots[row.occurrenceDate]
                    else buckets[incoming.getValue(id)]?.removeFirstOrNull()
                if (candidate == null) continue
                matches.todos[id] = candidate
                // (seriesId, occurrenceDate) is unique even in trash. Restore the existing
                // slot without overwriting local edits or silently skipping a live occurrence.
                if (row.deletedAt == null && local.getValue(candidate).deletedAt != null) {
                    matches.restoreSlots += candidate
                }
                val mapped = local.getValue(candidate).repeatRuleId
                if (row.repeatRuleId != null && mapped != null && sourceRules[row.repeatRuleId] == localRules[mapped]) {
                    matches.rules[row.repeatRuleId] = mapped
                }
            }
        }
        return matches
    }

    fun searchTodos(query: String): Flow<List<TodoItemWithSubTodos>> {
        return todoDao.searchTodosWithSubTodos(query.trim())
    }

    suspend fun syncTodoToCalendar(todoId: Int): CalendarSyncResult {
        val todo = todoDao.getTodoWithSubTodosByIdSnapshot(todoId)
            ?: return CalendarSyncResult(todoId, CalendarSyncStatus.Failed)
        return syncTodoToCalendar(todo)
    }

    suspend fun syncTodosToCalendar(todoIds: List<Int>): CalendarSyncSummary {
        if (todoIds.isEmpty()) return CalendarSyncSummary.from(emptyList())

        val todosById = getTodosWithSubTodosByIds(todoIds)
            .associateBy { it.todoItem.id }
        val results = todoIds
            .mapNotNull(todosById::get)
            .map { syncTodoToCalendar(it) }

        return CalendarSyncSummary.from(results)
    }

    private suspend fun syncTodoToCalendar(todo: TodoItemWithSubTodos): CalendarSyncResult {
        val result = calendarSyncManager.sync(todo)
        if (result.status == CalendarSyncStatus.Synced && result.calendarEventId != null) {
            todoDao.updateCalendarSyncState(
                id = todo.todoItem.id,
                calendarEventId = result.calendarEventId,
                calendarSyncedAt = LocalDateTime.now()
            )
        }
        return result
    }

    private suspend fun syncTodoByIdIfAutoEnabled(todoId: Int) {
        if (!SettingsManager.isAutoAddToSystemCalendar) return
        val todo = todoDao.getTodoWithSubTodosByIdSnapshot(todoId) ?: return
        if (todo.todoItem.dueDate == null) {
            deleteCalendarEventAndClearSyncState(todo.todoItem)
            return
        }
        syncTodoToCalendar(todo)
    }

    private suspend fun syncCalendarAfterCommit(todoIds: List<Int>) {
        try {
            syncTodoIdsIfAutoEnabled(todoIds)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A calendar provider failure cannot undo the committed Room transaction.
            android.util.Log.w("TodoRepository", "Could not sync saved to-dos to the system calendar", failure)
        }
    }

    private suspend fun syncTodoIdsIfAutoEnabled(todoIds: List<Int>) {
        if (!SettingsManager.isAutoAddToSystemCalendar || todoIds.isEmpty()) return
        todoIds.forEach { syncTodoByIdIfAutoEnabled(it) }
    }

    private suspend fun deleteCalendarEventAndClearSyncState(todo: TodoItem) {
        if (todo.calendarEventId == null) return
        if (calendarSyncManager.deleteEvent(todo)) {
            todoDao.clearCalendarSyncState(todo.id)
        }
    }

    private suspend fun deleteCalendarEventIfPresent(todo: TodoItem) {
        if (todo.calendarEventId != null) {
            calendarSyncManager.deleteEvent(todo)
        }
    }

    private suspend fun importTodoGroups(groups: List<TodoGroupBackupDto>): Map<Int, Int> {
        if (groups.isEmpty()) return emptyMap()

        val importedIds = mutableMapOf<Int, Int>()
        groups.sortedWith(compareBy(TodoGroupBackupDto::sortOrder, TodoGroupBackupDto::name))
            .forEach { groupDto ->
                val normalizedName = groupDto.name.trim()
                if (normalizedName.isEmpty()) return@forEach

                val existing = todoDao.getTodoGroupByNameSnapshot(normalizedName)
                val resolvedId = existing?.id ?: todoDao.insertTodoGroupForImport(
                    TodoGroup(
                        name = normalizedName,
                        color = groupDto.color,
                        sortOrder = groupDto.sortOrder
                    )
                ).toInt()
                importedIds[groupDto.id] = resolvedId
            }

        return importedIds
    }

    private suspend fun getTodosWithSubTodosByIds(ids: List<Int>): List<TodoItemWithSubTodos> {
        return ids.chunked(SQLITE_BIND_PARAMETER_CHUNK_SIZE)
            .flatMap { todoDao.getTodosWithSubTodosByIds(it) }
    }

    private fun RepeatRuleBackupDto.toRepeatRule(newId: String, newSeriesId: String): RepeatRule {
        return RepeatRule(
            id = newId,
            seriesId = newSeriesId,
            frequency = RepeatFrequency.valueOf(frequency),
            interval = interval,
            weekdays = weekdays,
            monthDay = monthDay,
            monthDays = monthDays,
            months = months,
            endDate = endDate?.let(LocalDate::parse),
            maxOccurrences = maxOccurrences,
            anchorDate = LocalDate.parse(anchorDate),
            createNextOnCompletion = createNextOnCompletion
        )
    }

    private data class TodoEditableSignature(
        val title: String,
        val dueDate: LocalDate?,
        val endDate: LocalDate?,
        val groupId: Int?,
        val flag: Int,
        val notes: String,
        val location: String,
        val startTime: LocalTime?,
        val endTime: LocalTime?,
        val reminderMode: TodoReminderMode?,
        val reminderOffsetMinutes: Int?,
        val reminderDayOffset: Int?,
        val reminderTime: LocalTime?,
        val reminderPersistent: Boolean,
        val reminderStrong: Boolean
    )

    private fun TodoItem.userEditableSignature(): TodoEditableSignature {
        return TodoEditableSignature(
            title = title,
            dueDate = dueDate,
            endDate = endDate,
            groupId = groupId,
            flag = flag,
            notes = notes,
            location = location,
            startTime = startTime,
            endTime = endTime,
            reminderMode = reminderMode,
            reminderOffsetMinutes = reminderOffsetMinutes,
            reminderDayOffset = reminderDayOffset,
            reminderTime = reminderTime,
            reminderPersistent = reminderPersistent,
            reminderStrong = reminderStrong
        )
    }

    companion object {
        /** Invoked before wiping local todo rows so cloud sync can unlink and clear checkpoints safely. */
        var onBeforeClearAllData: (suspend () -> Unit)? = null

        private const val RECENTLY_DELETED_RETENTION_DAYS = 30L
        private const val SQLITE_BIND_PARAMETER_CHUNK_SIZE = 900
    }
}

internal fun resolveTodoGroupName(baseName: String, usedNames: Set<String>): String {
    if (baseName !in usedNames) return baseName

    var suffix = 1
    while (true) {
        val candidate = "$baseName ($suffix)"
        if (candidate !in usedNames) return candidate
        suffix++
    }
}

internal fun resolveTodoGroupOrder(
    currentGroupIds: List<Int>,
    orderedGroupIds: List<Int>
): List<Int> {
    val currentIds = currentGroupIds.toSet()
    val resolvedIds = LinkedHashSet<Int>(currentGroupIds.size)

    orderedGroupIds.forEach { groupId ->
        if (groupId in currentIds) resolvedIds += groupId
    }
    currentGroupIds.forEach(resolvedIds::add)

    return resolvedIds.toList()
}

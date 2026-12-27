package com.nevoit.cresto.data.todo

import org.koin.core.annotation.KoinViewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nevoit.cresto.data.statistics.DailyStat
import com.nevoit.cresto.data.statistics.TodoStat
import com.nevoit.cresto.data.todo.backup.UnsupportedTodoBackupVersion
import com.nevoit.cresto.data.todo.calendar.CalendarSyncSummary
import com.nevoit.cresto.data.todo.reminder.TodoAlarmScheduler
import com.nevoit.cresto.data.utils.EventItem
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

data class BottomSheetUiState(
    val isVisible: Boolean = false,
    val initialDate: LocalDate? = null,
    val initialGroupId: Int? = null
)

class BackupError(cause: Throwable, val exporting: Boolean = false) {
    val message = cause.message
    val unsupportedVersion = (cause as? UnsupportedTodoBackupVersion)?.version
}

data class BackupUiState(
    val isExporting: Boolean = false,
    val isImporting: Boolean = false,
    val exportedJson: String? = null,
    val importResult: ImportResult? = null,
    val error: BackupError? = null
)

data class ImportPreviewUiState(
    val isChecking: Boolean = false,
    val result: TodoRepository.ImportPreviewResult? = null,
    val error: BackupError? = null
)

data class InsightsUiState(
    val isReady: Boolean = false,
    val todayTotal: Int = 0,
    val todayCompleted: Int = 0,
    val weekDueTotal: Int = 0,
    val weekDueCompleted: Int = 0,
    val pendingTotal: Int = 0,
    val overdueTotal: Int = 0,
    val stalePendingTotal: Int = 0,
    val oldestPendingAgeDays: Long? = null,
    val weeklyCompletedTrend: List<DailyStat> = emptyList()
) {
    val todayRemaining: Int
        get() = (todayTotal - todayCompleted).coerceAtLeast(0)

    val todayProgress: Float
        get() = if (todayTotal > 0) todayCompleted.toFloat() / todayTotal else 0f

    val weekDueProgress: Float
        get() = if (weekDueTotal > 0) weekDueCompleted.toFloat() / weekDueTotal else 0f

    val weekCompletedTotal: Int
        get() = weeklyCompletedTrend.sumOf { it.count }

    val hasAnyData: Boolean
        get() = todayTotal > 0 ||
                weekDueTotal > 0 ||
                pendingTotal > 0 ||
                overdueTotal > 0 ||
                stalePendingTotal > 0 ||
                weekCompletedTotal > 0
}

private data class InsightCoreCounts(
    val todayTotal: Int,
    val todayCompleted: Int,
    val pendingTotal: Int,
    val overdueTotal: Int,
    val stalePendingTotal: Int
)

private data class InsightWeekStats(
    val dueTotal: Int,
    val dueCompleted: Int,
    val completedTrend: List<DailyStat>
)

@KoinViewModel
class TodoViewModel(
    private val repository: TodoRepository,
    private val alarmScheduler: TodoAlarmScheduler
) : ViewModel() {
    val allTodos: StateFlow<List<TodoItemWithSubTodos>> = repository.todosForDisplay.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val recentlyDeletedTodos: StateFlow<List<TodoItemWithSubTodos>> =
        repository.recentlyDeletedTodos.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val homeGroups: StateFlow<List<TodoGroup>> = repository.todoGroups.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val homeGroupTodoCounts: StateFlow<Map<Int?, Int>> = allTodos
        .map { todos -> todos.groupingBy { it.todoItem.groupId }.eachCount() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyMap()
        )

    val recentlyDeletedCount: StateFlow<Int> = repository.recentlyDeletedCount.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )

    private val _homeGroupFilter = MutableStateFlow<HomeGroupFilter>(HomeGroupFilter.All)
    val homeGroupFilter: StateFlow<HomeGroupFilter> = _homeGroupFilter.asStateFlow()

    private val _homeGroupSelectionEvents =
        MutableSharedFlow<HomeGroupFilter>(extraBufferCapacity = 1)
    val homeGroupSelectionEvents = _homeGroupSelectionEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            homeGroups.collect { groups ->
                val selectedFilter = _homeGroupFilter.value
                if (selectedFilter is HomeGroupFilter.Group &&
                    groups.none { it.id == selectedFilter.id }
                ) {
                    _homeGroupFilter.value = HomeGroupFilter.All
                }
            }
        }
    }

    fun getTodoWithSubTodos(id: Int): Flow<TodoItemWithSubTodos?> = repository.getTodoById(id)

    fun getRepeatRule(id: String?): Flow<RepeatRule?> {
        return id?.let(repository::getRepeatRuleById) ?: flowOf(null)
    }

    private val _calendarSyncEvents =
        MutableSharedFlow<CalendarSyncSummary>(extraBufferCapacity = 1)
    val calendarSyncEvents = _calendarSyncEvents.asSharedFlow()

    /*select*/

    private val _selectedItemIds = MutableStateFlow<Set<Int>>(emptySet())
    val selectedItemIds: StateFlow<Set<Int>> = _selectedItemIds.asStateFlow()

    private val _isSelectionModeActive = MutableStateFlow(false)
    val isSelectionModeActive: StateFlow<Boolean> = _isSelectionModeActive.asStateFlow()

    fun enterSelectionMode(initialItemId: Int) {
        _isSelectionModeActive.value = true
        _selectedItemIds.update { it + initialItemId }
    }

    fun toggleSelection(itemId: Int) {
        _selectedItemIds.update { currentIds ->
            val newIds = if (itemId in currentIds) currentIds - itemId else currentIds + itemId
            if (newIds.isEmpty()) {
                _isSelectionModeActive.value = false
            }
            newIds
        }
    }

    fun toggleSelectAllItems() {
        toggleSelectionForIds(homeTodos.value.map { it.todoItem.id })
    }

    fun toggleSelectAllItems(visibleIds: Collection<Int>) {
        toggleSelectionForIds(visibleIds)
    }

    private fun toggleSelectionForIds(ids: Collection<Int>) {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        _selectedItemIds.update { currentIds ->
            val isAllSelected = idSet.all(currentIds::contains)
            if (isAllSelected) {
                currentIds - idSet
            } else {
                currentIds + ids
            }
        }

        _isSelectionModeActive.value = _selectedItemIds.value.isNotEmpty()
    }

    fun clearSelections() {
        _selectedItemIds.value = emptySet()
        _isSelectionModeActive.value = false
    }

    fun deleteSelectedItems() = viewModelScope.launch {
        val selectedIds = _selectedItemIds.value.toList()
        if (selectedIds.isEmpty()) return@launch

        repository.deleteByIds(selectedIds)
        alarmScheduler.cancelAll(selectedIds)

        clearSelections()
    }

    fun syncSelectedItemsToCalendar() = viewModelScope.launch {
        val selectedIds = _selectedItemIds.value.toList()
        if (selectedIds.isEmpty()) return@launch

        val summary = repository.syncTodosToCalendar(selectedIds)
        _calendarSyncEvents.emit(summary)
        clearSelections()
    }

    fun syncTodoToCalendar(todoId: Int) = viewModelScope.launch {
        val summary = CalendarSyncSummary.from(listOf(repository.syncTodoToCalendar(todoId)))
        _calendarSyncEvents.emit(summary)
    }

    fun completeSelectedItems() {
        val selectedIds = _selectedItemIds.value.toList()
        if (selectedIds.isEmpty()) return

        clearSelections()

        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val completedCount = repository.getCompletedCountByIds(selectedIds)
                val allSelectedCompleted = completedCount == selectedIds.size
                val targetCompletedState = !allSelectedCompleted

                val result = repository.updateCompletedStatusByIds(
                    ids = selectedIds,
                    isCompleted = targetCompletedState,
                    completedDateTime = if (targetCompletedState) LocalDateTime.now() else null
                )

                if (targetCompletedState) {
                    alarmScheduler.cancelAll(result.updatedTodos.reminderTodoIds())
                    result.insertedTodos.forEach(alarmScheduler::schedule)
                } else {
                    result.updatedTodos
                        .filter { it.hasReminderConfig() }
                        .forEach(alarmScheduler::schedule)
                    alarmScheduler.cancelAll(result.deletedTodos.reminderTodoIds())
                }
            }
        }
    }

    fun flagSelectedItems(flag: Int) = viewModelScope.launch {
        val selectedIds = _selectedItemIds.value
        if (selectedIds.isEmpty()) return@launch

        repository.updateFlagByIds(selectedIds.toList(), flag)

        clearSelections()
    }

    fun duplicateSelectedItems() = viewModelScope.launch {
        val selectedIds = _selectedItemIds.value.toList()
        if (selectedIds.isEmpty()) return@launch

        repository.duplicateByIds(selectedIds).forEach { todo ->
            if (!todo.isCompleted) {
                alarmScheduler.schedule(todo)
            }
        }
        clearSelections()
    }

    fun duplicateById(todoId: Int) = viewModelScope.launch {
        repository.duplicateByIds(listOf(todoId)).forEach { todo ->
            if (!todo.isCompleted) {
                alarmScheduler.schedule(todo)
            }
        }
    }

    fun mergeSelectedItems(newTodoTitle: String) = viewModelScope.launch {
        val selectedIds = _selectedItemIds.value
        if (selectedIds.size < 2) return@launch

        val orderedSelectedIds = homeTodos.value
            .map { it.todoItem.id }
            .filter(selectedIds::contains)
            .ifEmpty { selectedIds.toList() }

        if (orderedSelectedIds.isEmpty()) return@launch

        repository.mergeByIdsAsSubTodos(orderedSelectedIds, newTodoTitle)
        alarmScheduler.cancelAll(orderedSelectedIds)
        clearSelections()
    }

    val selectedItemCount: StateFlow<Int> = selectedItemIds.map { it.size }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedTodos: StateFlow<List<TodoItemWithSubTodos>> = selectedItemIds
        .flatMapLatest { selectedIds ->
            if (selectedIds.isEmpty()) {
                flowOf(emptyList())
            } else {
                repository.getTodosByIds(selectedIds.toList())
                    .map { todos ->
                        val selectedOrder = selectedIds.withIndex()
                            .associate { (index, id) -> id to index }
                        todos.sortedBy { selectedOrder[it.todoItem.id] ?: Int.MAX_VALUE }
                    }
            }
        }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    /*select*/
    fun insert(
        item: TodoItem,
        repeatFrequency: RepeatFrequency? = null,
        repeatRuleConfig: RepeatRuleConfig? = null
    ) = viewModelScope.launch {
        val id = repository.insert(item, repeatFrequency, repeatRuleConfig).toInt()
        alarmScheduler.schedule(repository.getTodoByIdSnapshot(id) ?: item.copy(id = id))
    }

    fun update(item: TodoItem) = viewModelScope.launch {
        val existingItem = repository.getTodoByIdSnapshot(item.id)
        val completionChanged = existingItem != null && existingItem.isCompleted != item.isCompleted

        if (completionChanged) {
            alarmScheduler.cancel(item)
            val result = repository.updateCompletedStatusByIds(
                ids = listOf(item.id),
                isCompleted = item.isCompleted,
                completedDateTime = if (item.isCompleted) LocalDateTime.now() else null
            )

            if (item.isCompleted) {
                alarmScheduler.cancel(item.id)
                result.insertedTodos.forEach(alarmScheduler::schedule)
            } else {
                result.updatedTodos.forEach(alarmScheduler::schedule)
                alarmScheduler.cancelAll(result.deletedTodos.map { it.id })
            }
            return@launch
        }

        val itemToPersist = when {
            item.isCompleted && item.completedDateTime == null -> {
                item.copy(
                    completedDateTime = LocalDateTime.now()
                )
            }

            !item.isCompleted -> {
                item.copy(
                    completedDateTime = null
                )
            }

            else -> item
        }
        repository.update(itemToPersist)

        // Preserve active snoozed reminders when unrelated fields (title, notes, flag, etc.) change.
        val changes = if (existingItem != null) {
            com.nevoit.cresto.data.todo.reminder.todoReminderChanges(listOf(existingItem), listOf(itemToPersist))
        } else {
            emptyList()
        }
        if (changes.isNotEmpty()) {
            alarmScheduler.reconcile(changes) { repository.getTodoByIdSnapshot(it) }
        } else if (existingItem == null && !itemToPersist.isCompleted) {
            alarmScheduler.schedule(itemToPersist)
        }
    }

    fun updateRepeatRule(item: TodoItem, config: RepeatRuleConfig?) = viewModelScope.launch {
        repository.updateRepeatRuleForTodo(item, config)
    }

    fun updateSeries(item: TodoItem) = viewModelScope.launch {
        // The user may leave details as soon as the change is visible in Room.
        // Once an edit has started, finish its reminder updates even on teardown.
        withContext(NonCancellable) {
            val changes = repository.updateSeriesFromOccurrence(item)
            alarmScheduler.reconcile(changes, repository::getTodoByIdSnapshot)
        }
    }

    fun updatePinned(id: Int, isPinned: Boolean) = viewModelScope.launch {
        repository.updatePinned(id, isPinned)
    }

    fun delete(item: TodoItem) = viewModelScope.launch {
        alarmScheduler.cancel(item)
        repository.delete(item)
    }

    suspend fun deleteFromDetail(item: TodoItem, entireSeries: Boolean) = withContext(NonCancellable) {
        if (entireSeries) {
            repository.deleteSeries(item).forEach { alarmScheduler.cancel(it.id) }
        } else {
            repository.deleteById(item.id)
            alarmScheduler.cancel(item.id)
        }
    }

    fun restoreById(id: Int) = viewModelScope.launch {
        repository.restoreById(id)?.let(alarmScheduler::schedule)
    }

    fun deletePermanentlyById(id: Int) = viewModelScope.launch {
        alarmScheduler.cancel(id)
        repository.deletePermanentlyById(id)
    }

    // --- SubTodo Operations ---

    fun insertSubTodo(item: SubTodoItem) = viewModelScope.launch {
        repository.insertSubTodo(item)
    }

    fun updateSubTodo(item: SubTodoItem) = viewModelScope.launch {
        repository.updateSubTodo(item)
    }

    fun deleteSubTodo(item: SubTodoItem) = viewModelScope.launch {
        repository.deleteSubTodo(item)
    }

    suspend fun insertAiGeneratedTodos(aiItems: List<EventItem>, sharedReviewId: String?) {
        repository.insertAiGeneratedTodosWithSubTasks(aiItems, sharedReviewId).forEach { todo ->
            try {
                alarmScheduler.schedule(todo)
            } catch (failure: Exception) {
                // The batch is already committed. A notification error must not cause re-import.
                android.util.Log.w("TodoViewModel", "Could not schedule a recognized reminder", failure)
            }
        }
    }

    private val _bottomSheetState = MutableStateFlow(BottomSheetUiState())
    val bottomSheetState = _bottomSheetState.asStateFlow()

    fun showBottomSheet(date: LocalDate? = null, groupId: Int? = null) {
        _bottomSheetState.update {
            it.copy(
                isVisible = true,
                initialDate = date,
                initialGroupId = groupId
            )
        }
    }

    fun hideBottomSheet() {
        _bottomSheetState.update {
            it.copy(
                isVisible = false,
                initialDate = null,
                initialGroupId = null
            )
        }
    }

    val statistics: StateFlow<TodoStat> = combine(
        repository.getTotalCount(),
        repository.getCompletedCount()
    ) { total, completed ->
        TodoStat(totalCount = total, completedCount = completed)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TodoStat()
    )

    val dailyStats: StateFlow<List<DailyStat>> = repository.getDailyStatistics()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val insightsToday = LocalDate.now()
    private val insightsStartDate = insightsToday.minusDays(6)
    private val insightsEndDate = insightsToday
    private val insightsEndDateTimeExclusive = insightsToday.plusDays(1).atStartOfDay()
    private val stalePendingThresholdDate = insightsToday.minusDays(7)

    private val insightCoreCounts: Flow<InsightCoreCounts> = combine(
        repository.getTodoCountByDueDate(insightsToday),
        repository.getCompletedTodoCountByDueDate(insightsToday),
        repository.getPendingTodoCount(),
        repository.getOverdueTodoCount(insightsToday),
        repository.getStalePendingTodoCount(stalePendingThresholdDate)
    ) { todayTotal, todayCompleted, pendingTotal, overdueTotal, stalePendingTotal ->
        InsightCoreCounts(
            todayTotal = todayTotal,
            todayCompleted = todayCompleted,
            pendingTotal = pendingTotal,
            overdueTotal = overdueTotal,
            stalePendingTotal = stalePendingTotal
        )
    }

    private val insightWeekStats: Flow<InsightWeekStats> = combine(
        repository.getTodoCountByDueDateRange(insightsStartDate, insightsEndDate),
        repository.getCompletedTodoCountByDueDateRange(insightsStartDate, insightsEndDate),
        repository.getCompletedStatisticsBetween(
            insightsStartDate.atStartOfDay(),
            insightsEndDateTimeExclusive
        )
    ) { dueTotal, dueCompleted, rawTrend ->
        val statsByDate = rawTrend.associateBy { it.date }
        val completedTrend = (0..6).map { dayOffset ->
            val date = insightsStartDate.plusDays(dayOffset.toLong())
            statsByDate[date] ?: DailyStat(date = date, count = 0)
        }

        InsightWeekStats(
            dueTotal = dueTotal,
            dueCompleted = dueCompleted,
            completedTrend = completedTrend
        )
    }

    val insights: StateFlow<InsightsUiState> = combine(
        insightCoreCounts,
        insightWeekStats,
        repository.getOldestPendingReferenceDate()
    ) { coreCounts, weekStats, oldestPendingReferenceDate ->
        InsightsUiState(
            isReady = true,
            todayTotal = coreCounts.todayTotal,
            todayCompleted = coreCounts.todayCompleted,
            weekDueTotal = weekStats.dueTotal,
            weekDueCompleted = weekStats.dueCompleted,
            pendingTotal = coreCounts.pendingTotal,
            overdueTotal = coreCounts.overdueTotal,
            stalePendingTotal = coreCounts.stalePendingTotal,
            oldestPendingAgeDays = oldestPendingReferenceDate?.let { referenceDate ->
                ChronoUnit.DAYS.between(
                    referenceDate,
                    insightsToday
                ).coerceAtLeast(0)
            },
            weeklyCompletedTrend = weekStats.completedTrend
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = InsightsUiState(
            weeklyCompletedTrend = (0..6).map { dayOffset ->
                DailyStat(date = insightsStartDate.plusDays(dayOffset.toLong()), count = 0)
            }
        )
    )

    suspend fun clearAllData() {
        withContext(NonCancellable) {
            alarmScheduler.cancelAll(repository.getReminderTodosSnapshot().map { it.id })
            repository.deleteAll()
            com.nevoit.cresto.feature.settings.util.SettingsManager.resetAll()
        }
    }

    private val _backupUiState = MutableStateFlow(BackupUiState())
    val backupUiState: StateFlow<BackupUiState> = _backupUiState.asStateFlow()

    fun exportBackupToJson() = viewModelScope.launch {
        _backupUiState.update {
            it.copy(
                isExporting = true,
                error = null,
                importResult = null
            )
        }

        try {
            val json = withContext(Dispatchers.Default) {
                repository.exportToJson()
            }
            _backupUiState.update {
                it.copy(
                    isExporting = false,
                    exportedJson = json
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            _backupUiState.update {
                it.copy(
                    isExporting = false,
                    error = BackupError(e, exporting = true)
                )
            }
        }
    }

    fun importBackupFromJson(
        json: String,
        policy: DuplicatePolicy
    ) = viewModelScope.launch {
        _backupUiState.update {
            it.copy(
                isImporting = true,
                error = null,
                importResult = null
            )
        }

        try {
            val result = withContext(Dispatchers.Default) {
                repository.importFromJson(json, policy).also {
                    repository.getReminderTodosSnapshot().forEach(alarmScheduler::schedule)
                }
            }
            _backupUiState.update {
                it.copy(
                    isImporting = false,
                    importResult = result
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            _backupUiState.update {
                it.copy(
                    isImporting = false,
                    error = BackupError(e)
                )
            }
        }
    }

    fun clearBackupError() {
        _backupUiState.update { it.copy(error = null) }
    }

    fun clearExportedJson() {
        _backupUiState.update { it.copy(exportedJson = null) }
    }

    fun clearImportResult() {
        _backupUiState.update { it.copy(importResult = null) }
    }

    private val _importPreviewState = MutableStateFlow(ImportPreviewUiState())
    val importPreviewState: StateFlow<ImportPreviewUiState> = _importPreviewState.asStateFlow()

    fun previewImport(json: String) = viewModelScope.launch {
        _importPreviewState.update {
            it.copy(
                isChecking = true,
                error = null,
                result = null
            )
        }

        try {
            val preview = withContext(Dispatchers.Default) {
                repository.previewImportDuplicates(json)
            }
            _importPreviewState.update { it.copy(isChecking = false, result = preview) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            _importPreviewState.update {
                it.copy(isChecking = false, error = BackupError(e))
            }
        }
    }

    fun clearImportPreview() {
        _importPreviewState.value = ImportPreviewUiState()
    }

    private val _isSearchBoxOpen = MutableStateFlow(false)
    val isSearchBoxOpen: StateFlow<Boolean> = _isSearchBoxOpen.asStateFlow()

    fun openSearchBox() {
        _isSearchBoxOpen.value = true
    }

    fun closeSearchBox() {
        _isSearchBoxOpen.value = false
    }

    fun onSearchCloseIconClick() {
        if (_searchQuery.value.isNotEmpty()) {
            updateSearchQuery("")
        } else {
            closeSearchBox()
        }
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val homeTodos: StateFlow<List<TodoItemWithSubTodos>> = combine(
        allTodos,
        _searchQuery,
        _homeGroupFilter
    ) { todos, query, groupFilter ->
        val searchQuery = query.trim()
        todos.filter { it.matchesHomeFilter(searchQuery, groupFilter) }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val searchedTodos: StateFlow<List<TodoItemWithSubTodos>> = _searchQuery
        .flatMapLatest { query -> repository.searchTodos(query) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updateHomeGroupFilter(filter: HomeGroupFilter) {
        if (_homeGroupFilter.value == filter) return
        _homeGroupFilter.value = filter
        clearSelections()
    }

    fun restoreSelectedItems() {
        val selectedIds = _selectedItemIds.value.toList()
        if (selectedIds.isEmpty()) return

        clearSelections()
        viewModelScope.launch {
            repository.restoreByIds(selectedIds).forEach(alarmScheduler::schedule)
        }
    }

    fun deleteSelectedItemsPermanently() {
        val selectedIds = _selectedItemIds.value.toList()
        if (selectedIds.isEmpty()) return

        clearSelections()
        viewModelScope.launch {
            alarmScheduler.cancelAll(selectedIds)
            repository.deletePermanentlyByIds(selectedIds)
        }
    }

    fun updateHomeGroupFilterFromSheet(filter: HomeGroupFilter) {
        updateHomeGroupFilter(filter)
        _homeGroupSelectionEvents.tryEmit(filter)
    }

    fun createTodoGroup(name: String, color: Int = 0) = viewModelScope.launch {
        repository.createTodoGroup(name, color)
    }

    fun updateTodoGroup(group: TodoGroup) = viewModelScope.launch {
        repository.updateTodoGroup(group)
    }

    fun reorderTodoGroups(orderedGroupIds: List<Int>) = viewModelScope.launch {
        repository.reorderTodoGroups(orderedGroupIds)
    }

    fun deleteTodoGroup(group: TodoGroup) = viewModelScope.launch {
        repository.deleteTodoGroup(group)
    }

    private fun TodoItemWithSubTodos.matchesHomeFilter(
        searchQuery: String,
        groupFilter: HomeGroupFilter
    ): Boolean {
        val todo = todoItem
        val matchesQuery = searchQuery.isEmpty() ||
                todo.title.contains(searchQuery, ignoreCase = true)
        val matchesGroup = when (groupFilter) {
            HomeGroupFilter.All -> true
            HomeGroupFilter.Ungrouped -> todo.groupId == null
            is HomeGroupFilter.Group -> todo.groupId == groupFilter.id
        }
        return matchesQuery && matchesGroup
    }

    private fun List<TodoItem>.reminderTodoIds(): List<Int> {
        return filter { it.hasReminderConfig() }.map { it.id }
    }

    private fun TodoItem.hasReminderConfig(): Boolean {
        return reminderMode != null
    }

    fun getTodosByDate(date: LocalDate): Flow<List<TodoItemWithSubTodos>> {
        return repository.getTodosByDate(date)
    }

    val datesWithTodo: StateFlow<Set<LocalDate>> = repository.getDatesWithTodo()
        .map { it.toSet() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptySet()
        )
}

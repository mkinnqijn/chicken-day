package com.nevoit.cresto.feature.detail

import com.nevoit.cresto.data.todo.TodoItemWithSubTodos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEmpty

internal sealed interface TodoDetailState {
    data object Loading : TodoDetailState
    data object Missing : TodoDetailState
    data object Failed : TodoDetailState
    data class Ready(val item: TodoItemWithSubTodos) : TodoDetailState
}

// Room emits null for both soft-deleted and absent rows. Keep observing so a restore is visible.
internal fun observeTodoDetail(
    todoId: Int,
    observe: (Int) -> Flow<TodoItemWithSubTodos?>
): Flow<TodoDetailState> = flow<TodoDetailState> {
    if (todoId <= 0) {
        emit(TodoDetailState.Missing)
        return@flow
    }
    observe(todoId).collect { item ->
        emit(if (item == null) TodoDetailState.Missing else TodoDetailState.Ready(item))
    }
}.onEmpty {
    emit(TodoDetailState.Missing)
}.catch { cause ->
    if (cause is CancellationException || cause !is Exception) throw cause
    emit(TodoDetailState.Failed)
}

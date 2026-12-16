package com.nevoit.cresto.feature.detail

import com.nevoit.cresto.data.todo.TodoItem
import com.nevoit.cresto.data.todo.TodoItemWithSubTodos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TodoDetailStateTest {
    private val row = TodoItemWithSubTodos(TodoItem(id = 7, title = "Synthetic"), emptyList())

    @Test
    fun missingExtraAndMissingRowFinishLoading() = runBlocking {
        val missing = listOf(TodoDetailState.Missing)
        assertEquals(missing, observeTodoDetail(-1) { error("Invalid ID must not query Room") }.toList())
        assertEquals(missing, observeTodoDetail(7) { flowOf(null) }.toList())
        assertEquals(missing, observeTodoDetail(7) { emptyFlow() }.toList())
    }

    @Test
    fun deleteAndRestoreWhileOpenFollowTheSameQuery() = runBlocking {
        val states = observeTodoDetail(7) { id ->
            assertEquals(row.todoItem.id, id)
            flowOf(row, null, row)
        }.toList()
        val loaded = TodoDetailState.Ready(row)
        assertEquals(listOf(loaded, TodoDetailState.Missing, loaded), states)
    }

    @Test
    fun readFailureIsNotDeletionAndCanBeRetried() = runBlocking {
        var attempts = 0
        val states = observeTodoDetail(7) {
            if (attempts++ == 0) flow { error("read failed") } else flowOf(row)
        }
        assertEquals(listOf(TodoDetailState.Failed), states.toList())
        assertEquals(listOf(TodoDetailState.Ready(row)), states.toList())
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotAReadFailure() {
        runBlocking { observeTodoDetail(7) { flow { throw CancellationException() } }.toList() }
    }
}

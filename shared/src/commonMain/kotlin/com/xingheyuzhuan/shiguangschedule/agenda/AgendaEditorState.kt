package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class AgendaEditorState<T : Any> {
    private var current by mutableStateOf<T?>(null)
    var request: T?
        get() = current
        set(value) {
            current = value
            failed = false
        }
    var saving by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun save(scope: CoroutineScope, expected: T, onFailure: suspend () -> Unit,
             write: suspend (committed: () -> Unit) -> Unit) {
        if (saving || request !== expected) return
        saving = true
        failed = false
        scope.launch {
            try {
                write { if (request === expected) request = null }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = request === expected
                onFailure()
            } finally {
                saving = false
            }
        }
    }
}

package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The checkbox is optimistic. Holding the edit outside the list lets a user switch tabs
// during the animation. A second tap can cancel the hold, but never an ongoing database write.
internal class AgendaCompletionQueue(
    private val scope: CoroutineScope,
    private val hold: suspend () -> Unit = { delay(300) },
    private val commit: suspend (Long, Boolean) -> Unit
) {
    private val waiting = mutableMapOf<Long, Job>()
    private val writing = mutableMapOf<Long, Job>()
    private val checkmarks = mutableStateMapOf<Long, Boolean>()
    val previewCheckmarks: Map<Long, Boolean> get() = checkmarks

    fun update(id: Long, checked: Boolean, delayed: Boolean, onFailure: () -> Unit) {
        waiting.remove(id)?.cancel()
        checkmarks[id] = checked
        val previousWrite = writing[id]
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (delayed) hold()
            previousWrite?.join()
            val self = checkNotNull(coroutineContext[Job])
            waiting.remove(id)
            writing[id] = self
            try {
                commit(id, checked)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFailure()
            } finally {
                writing.remove(id)
                if (id !in waiting) checkmarks.remove(id)
            }
        }
        waiting[id] = job
        job.start()
    }
}

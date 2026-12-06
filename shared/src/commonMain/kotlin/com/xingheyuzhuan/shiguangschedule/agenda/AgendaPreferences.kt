package com.xingheyuzhuan.shiguangschedule.agenda

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class AgendaPreferenceState(
    val sort: AgendaSort = AgendaSort.Created,
    val descending: Boolean = true,
    val markToday: Boolean = true,
    val markOverdue: Boolean = true,
    val completionSound: Boolean = true
)

internal class AgendaPreferences(
    private val readText: (String) -> String?,
    private val readBoolean: (String) -> Boolean,
    private val writeText: (String, String) -> Unit,
    private val writeBoolean: (String, Boolean) -> Unit
) {
    private fun read() = AgendaPreferenceState(
        sort = AgendaSort.entries.firstOrNull { it.name == readText(SortKey) } ?: AgendaSort.Created,
        descending = readBoolean(DescendingKey),
        markToday = readBoolean(TodayKey),
        markOverdue = readBoolean(OverdueKey),
        completionSound = readBoolean(SoundKey)
    )
    private val mutable = MutableStateFlow(read())
    fun reload() { mutable.value = read() }

    val state = mutable.asStateFlow()

    fun setSort(value: AgendaSort) {
        writeText(SortKey, value.name)
        mutable.update { it.copy(sort = value) }
    }

    fun setDescending(value: Boolean) {
        writeBoolean(DescendingKey, value)
        mutable.update { it.copy(descending = value) }
    }

    fun setMarkToday(value: Boolean) {
        writeBoolean(TodayKey, value)
        mutable.update { it.copy(markToday = value) }
    }

    fun setMarkOverdue(value: Boolean) {
        writeBoolean(OverdueKey, value)
        mutable.update { it.copy(markOverdue = value) }
    }

    fun setCompletionSound(value: Boolean) {
        writeBoolean(SoundKey, value)
        mutable.update { it.copy(completionSound = value) }
    }

    private companion object {
        const val SortKey = "chicken-agenda.sort"
        const val DescendingKey = "chicken-agenda.descending"
        const val TodayKey = "chicken-agenda.mark-today"
        const val OverdueKey = "chicken-agenda.mark-overdue"
        const val SoundKey = "chicken-agenda.completion-sound"
    }
}

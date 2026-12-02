package com.xingheyuzhuan.shiguangschedule.agenda

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class DesktopAgendaPreferenceState(
    val sort: AgendaSort = AgendaSort.Created,
    val descending: Boolean = true,
    val markToday: Boolean = true,
    val markOverdue: Boolean = true,
    val completionSound: Boolean = true
)

internal class DesktopAgendaPreferences {
    private val defaults = com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs
    private fun read() = DesktopAgendaPreferenceState(
        sort = AgendaSort.entries.firstOrNull { it.name == defaults.get(SortKey, "") } ?: AgendaSort.Created,
        descending = boolean(DescendingKey),
        markToday = boolean(TodayKey),
        markOverdue = boolean(OverdueKey),
        completionSound = boolean(SoundKey)
    )
    private val mutable = MutableStateFlow(read())
    fun reload() { mutable.value = read() }

    val state = mutable.asStateFlow()

    fun setSort(value: AgendaSort) {
        defaults.put(SortKey, value.name)
        mutable.update { it.copy(sort = value) }
    }

    fun setDescending(value: Boolean) {
        defaults.putBoolean(DescendingKey, value)
        mutable.update { it.copy(descending = value) }
    }

    fun setMarkToday(value: Boolean) {
        defaults.putBoolean(TodayKey, value)
        mutable.update { it.copy(markToday = value) }
    }

    fun setMarkOverdue(value: Boolean) {
        defaults.putBoolean(OverdueKey, value)
        mutable.update { it.copy(markOverdue = value) }
    }

    fun setCompletionSound(value: Boolean) {
        defaults.putBoolean(SoundKey, value)
        mutable.update { it.copy(completionSound = value) }
    }

    private fun boolean(key: String) = defaults.getBoolean(key, true)

    private companion object {
        const val SortKey = "chicken-agenda.sort"
        const val DescendingKey = "chicken-agenda.descending"
        const val TodayKey = "chicken-agenda.mark-today"
        const val OverdueKey = "chicken-agenda.mark-overdue"
        const val SoundKey = "chicken-agenda.completion-sound"
    }
}

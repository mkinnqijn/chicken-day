package com.xingheyuzhuan.shiguangschedule.agenda

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import platform.Foundation.NSUserDefaults

internal data class IosAgendaPreferenceState(
    val sort: AgendaSort = AgendaSort.Created,
    val descending: Boolean = true,
    val markToday: Boolean = true,
    val markOverdue: Boolean = true,
    val completionSound: Boolean = true
)

internal class IosAgendaPreferences {
    private val defaults = NSUserDefaults.standardUserDefaults
    private val mutable = MutableStateFlow(IosAgendaPreferenceState(
        sort = AgendaSort.entries.firstOrNull { it.name == defaults.stringForKey(SortKey) } ?: AgendaSort.Created,
        descending = boolean(DescendingKey),
        markToday = boolean(TodayKey),
        markOverdue = boolean(OverdueKey),
        completionSound = boolean(SoundKey)
    ))

    val state = mutable.asStateFlow()

    fun setSort(value: AgendaSort) {
        defaults.setObject(value.name, forKey = SortKey)
        mutable.update { it.copy(sort = value) }
    }

    fun setDescending(value: Boolean) {
        defaults.setBool(value, forKey = DescendingKey)
        mutable.update { it.copy(descending = value) }
    }

    fun setMarkToday(value: Boolean) {
        defaults.setBool(value, forKey = TodayKey)
        mutable.update { it.copy(markToday = value) }
    }

    fun setMarkOverdue(value: Boolean) {
        defaults.setBool(value, forKey = OverdueKey)
        mutable.update { it.copy(markOverdue = value) }
    }

    fun setCompletionSound(value: Boolean) {
        defaults.setBool(value, forKey = SoundKey)
        mutable.update { it.copy(completionSound = value) }
    }

    private fun boolean(key: String) = defaults.objectForKey(key) == null || defaults.boolForKey(key)

    private companion object {
        const val SortKey = "chicken-agenda.sort"
        const val DescendingKey = "chicken-agenda.descending"
        const val TodayKey = "chicken-agenda.mark-today"
        const val OverdueKey = "chicken-agenda.mark-overdue"
        const val SoundKey = "chicken-agenda.completion-sound"
    }
}

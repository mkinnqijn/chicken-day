package com.xingheyuzhuan.shiguangschedule.agenda

internal const val agendaMorningReminderTime = "08:00"

internal fun uniqueAgendaGroupName(base: String, usedNames: Set<String>): String {
    if (base !in usedNames) return base
    var suffix = 1
    while ("$base ($suffix)" in usedNames) suffix++
    return "$base ($suffix)"
}

package com.xingheyuzhuan.shiguangschedule.agenda

import com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs

internal fun createDesktopAgendaPreferences() = AgendaPreferences(
    readText = WindowsPrefs::value,
    readBoolean = { WindowsPrefs.getBoolean(it, true) },
    writeText = WindowsPrefs::put,
    writeBoolean = WindowsPrefs::putBoolean
)

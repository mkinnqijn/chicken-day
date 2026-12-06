package com.xingheyuzhuan.shiguangschedule.agenda

import platform.Foundation.NSUserDefaults

internal fun createIosAgendaPreferences(): AgendaPreferences {
    val defaults = NSUserDefaults.standardUserDefaults
    return AgendaPreferences(
        readText = { defaults.stringForKey(it) },
        readBoolean = { key -> defaults.objectForKey(key) == null || defaults.boolForKey(key) },
        writeText = { key, value -> defaults.setObject(value, forKey = key) },
        writeBoolean = { key, value -> defaults.setBool(value, forKey = key) }
    )
}

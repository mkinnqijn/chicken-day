package com.xingheyuzhuan.shiguangschedule.ui.settings.additional

import platform.Foundation.NSUserDefaults

actual object PlatformLocaleManager {

    private const val APPLE_LANGUAGES_KEY = "AppleLanguages"

    actual fun setLanguageTag(tag: String) {
        val group = platform.Foundation.NSBundle.mainBundle.objectForInfoDictionaryKey("ScheduleAppGroup") as? String
        if (!group.isNullOrBlank()) {
            NSUserDefaults(suiteName = group)?.setObject(tag, forKey = "widget-language")
            platform.Foundation.NSNotificationCenter.defaultCenter.postNotificationName(
                aName = com.xingheyuzhuan.shiguangschedule.service.IOS_WIDGET_SNAPSHOT_UPDATED,
                `object` = null
            )
        }
        if (tag.isEmpty()) {
            NSUserDefaults.standardUserDefaults.removeObjectForKey(APPLE_LANGUAGES_KEY)
        } else {
            NSUserDefaults.standardUserDefaults.setObject(
                value = listOf(tag),
                forKey = APPLE_LANGUAGES_KEY
            )
        }
        NSUserDefaults.standardUserDefaults.synchronize()
    }

    actual fun getCurrentLanguageTag(): String {
        val languages = NSUserDefaults.standardUserDefaults.arrayForKey(APPLE_LANGUAGES_KEY)
        return (languages?.firstOrNull() as? String) ?: ""
    }
}
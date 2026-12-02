package com.xingheyuzhuan.shiguangschedule.ui.settings.additional

import com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs
import java.util.Locale
actual object PlatformLocaleManager {
    actual fun getCurrentLanguageTag() = WindowsPrefs.get("language", "")
    actual fun setLanguageTag(tag: String) {
        WindowsPrefs.put("language", tag)
        Locale.setDefault(if (tag.isBlank()) Locale.getDefault(Locale.Category.DISPLAY) else Locale.forLanguageTag(tag))
    }
}

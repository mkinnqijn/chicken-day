package com.xingheyuzhuan.shiguangschedule

import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2

internal fun UiDevice.awaitSmokeControl(selector: BySelector): UiObject2? {
    val deadline = SystemClock.uptimeMillis() + 20_000
    while (SystemClock.uptimeMillis() < deadline) {
        try {
            // The CI emulator's Pixel Launcher can show its own ANR over our activity during boot.
            val launcherAnr = By.res("android", "alertTitle").text("Pixel Launcher isn't responding")
            if (hasObject(launcherAnr)) {
                findObject(By.res("android", "aerr_close"))?.click()
            } else {
                findObject(selector)?.let { return it }
            }
        } catch (_: StaleObjectException) {
            // The next poll takes a fresh accessibility snapshot.
        }
        SystemClock.sleep(100)
    }
    return null
}

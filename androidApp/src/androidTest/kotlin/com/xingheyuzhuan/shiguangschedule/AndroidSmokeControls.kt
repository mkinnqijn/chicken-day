package com.xingheyuzhuan.shiguangschedule

import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2

// Only third-party boot dialogs on the disposable emulator. Never dismiss our own ANRs.
private val emulatorBootAlerts = setOf(
    "Pixel Launcher isn't responding",
    "com.google.android.googlesdksetup isn't responding",
)

internal fun UiDevice.awaitSmokeControl(selector: BySelector): UiObject2? {
    val deadline = SystemClock.uptimeMillis() + 20_000
    while (SystemClock.uptimeMillis() < deadline) {
        try {
            val alert = findObject(By.res("android", "alertTitle"))?.text
            if (alert != null && alert in emulatorBootAlerts) {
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

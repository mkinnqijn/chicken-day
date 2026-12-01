package com.xingheyuzhuan.shiguangschedule.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import platform.UIKit.UIApplication
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene

@Composable
actual fun SetupPlatformThemeEffects(
    colorScheme: ColorScheme,
    darkTheme: Boolean
) {
    SideEffect {
        val uiStyle = UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified

        UIApplication.sharedApplication.connectedScenes.forEach { scene ->
            (scene as? UIWindowScene)?.windows?.forEach { window ->
                (window as? UIWindow)?.let { win ->
                    if (win.overrideUserInterfaceStyle != uiStyle) {
                        win.overrideUserInterfaceStyle = uiStyle
                        win.rootViewController?.setNeedsStatusBarAppearanceUpdate()
                    }
                }
            }
        }
    }
}

actual val supportsDynamicColor: Boolean = false

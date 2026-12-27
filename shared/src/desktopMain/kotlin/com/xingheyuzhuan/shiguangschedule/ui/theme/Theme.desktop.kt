package com.xingheyuzhuan.shiguangschedule.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.xingheyuzhuan.shiguangschedule.windows.NativeWindow
@Composable actual fun SetupPlatformThemeEffects(colorScheme: ColorScheme, darkTheme: Boolean) {
    LaunchedEffect(darkTheme) { NativeWindow.styleVisibleFrames(darkTheme) }
}
actual val supportsDynamicColor = true

package com.xingheyuzhuan.shiguangschedule.windows

import com.sun.jna.*
import com.sun.jna.platform.win32.*
import com.sun.jna.win32.StdCallLibrary
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Window
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow

internal object NativeWindow {
    private interface Dwm : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: Pointer, attr: Int, value: Pointer, size: Int): Int
    }
    private val dwm by lazy { Native.load("dwmapi", Dwm::class.java) }
    fun styleVisibleFrames(dark: Boolean) {
        Frame.getFrames().filter { it.isDisplayable }.forEach { frame ->
            runCatching {
                Memory(4).use { value ->
                    val handle = Native.getComponentPointer(frame)
                    value.setInt(0, if (dark) 1 else 0)
                    dwm.DwmSetWindowAttribute(handle, 20, value, 4)
                    value.setInt(0, 2)
                    dwm.DwmSetWindowAttribute(handle, 38, value, 4)
                }
            }
        }
    }
    fun systemDark() = runCatching {
        Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER,
            "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize","AppsUseLightTheme") == 0
    }.getOrDefault(false)
    fun accent(default: Long): Long = runCatching {
        val bgr = Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER,"Software\\Microsoft\\Windows\\DWM","AccentColor")
        (0xff000000L or ((bgr.toLong() and 255) shl 16) or (bgr.toLong() and 0xff00) or ((bgr.toLong() ushr 16) and 255))
    }.getOrDefault(default)
    private const val runKey = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    fun launcher(): File? = System.getProperty("jpackage.app-path")?.let(::File)?.takeIf { it.isFile }
    fun autoStart() = Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER,runKey,"ChickenDay")
    fun setAutoStart(enabled: Boolean) {
        if (enabled) {
            val exe = requireNotNull(launcher()) { "请从安装版或便携版启动" }
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER,runKey)
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER,runKey,"ChickenDay","\"$exe\" --tray")
        } else if (autoStart()) Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER,runKey,"ChickenDay")
    }
    fun clamp(saved: Rectangle, screens: List<Rectangle>): Rectangle {
        val area = screens.maxByOrNull { val i = it.intersection(saved); i.width.coerceAtLeast(0).toLong()*i.height.coerceAtLeast(0) } ?: return saved
        val width = saved.width.coerceIn(240.coerceAtMost(area.width),area.width)
        val height = saved.height.coerceIn(180.coerceAtMost(area.height),area.height)
        return Rectangle(saved.x.coerceIn(area.x,area.x+area.width-width), saved.y.coerceIn(area.y,area.y+area.height-height),width,height)
    }
    fun restore(window: Window, key: String) {
        val numbers = WindowsPrefs.get("bounds.$key","").split(",").mapNotNull(String::toIntOrNull)
        if (numbers.size == 4) window.bounds = clamp(Rectangle(numbers[0],numbers[1],numbers[2],numbers[3]),
            GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds })
        if (window is Frame && WindowsPrefs.getBoolean("max.$key",false)) window.extendedState = Frame.MAXIMIZED_BOTH
    }
    fun save(window: Window, key: String) {
        if (window is Frame) {
            if (window.extendedState and Frame.ICONIFIED != 0) return
            val maximized = window.extendedState and Frame.MAXIMIZED_BOTH != 0
            WindowsPrefs.putBoolean("max.$key",maximized)
            if (maximized) return
        }
        val b = window.bounds
        WindowsPrefs.put("bounds.$key","${b.x},${b.y},${b.width},${b.height}")
    }
}

internal data class WidgetPreferences(val showOverdue: Boolean, val overdueLimit: Int)
internal object WidgetOptions {
    fun widgetPreferences() = WidgetPreferences(WindowsPrefs.getBoolean("widget.overdue", false),
        WindowsPrefs.get("widget.limit","3").toIntOrNull()?.coerceIn(1,8) ?: 3)
    fun setWidgetPreferences(options: WidgetPreferences) {
        WindowsPrefs.putBoolean("widget.overdue",options.showOverdue)
        WindowsPrefs.put("widget.limit",options.overdueLimit.toString())
    }
}

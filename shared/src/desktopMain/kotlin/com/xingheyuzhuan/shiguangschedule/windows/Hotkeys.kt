package com.xingheyuzhuan.shiguangschedule.windows

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.EventQueue
import java.util.concurrent.CountDownLatch
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinDef

internal object Hotkeys {
    val defaults = linkedMapOf("open" to "Ctrl+Alt+J","toggle" to "Ctrl+Alt+H","add" to "Ctrl+Alt+N","today" to "Ctrl+Alt+D")
    val errors = MutableStateFlow("")
    private var thread: Thread? = null
    @Volatile private var workerId = 0
    private var ready = CountDownLatch(0)
    fun parse(text: String): Pair<Int, Int>? {
        val parts = text.uppercase().split('+').map(String::trim)
        val key = parts.lastOrNull()?.singleOrNull()?.takeIf { it in 'A'..'Z' || it in '0'..'9' } ?: return null
        val modifiers = parts.dropLast(1)
        if (modifiers.distinct().size != modifiers.size || modifiers.none { it == "CTRL" || it == "ALT" }) return null
        var flags = 0x4000
        for (part in modifiers) flags = flags or when(part) { "CTRL" -> 2; "ALT" -> 1; "SHIFT" -> 4; else -> return null }
        return flags to key.code
    }
    fun start(dispatch: (String) -> Unit) {
        stop()
        ready = CountDownLatch(1)
        thread = kotlin.concurrent.thread(isDaemon = true,name = "Windows hotkeys") {
            val api = User32.INSTANCE
            val registered = mutableMapOf<Int,String>()
            val conflicts = mutableListOf<String>()
            try {
                defaults.entries.forEachIndexed { index, (action, fallback) ->
                    val label = WindowsPrefs.get("key.$action",fallback)
                    val key = parse(label)
                    if (key != null && api.RegisterHotKey(null,index+1,key.first,key.second)) registered[index+1] = action
                    else conflicts += label
                }
                errors.value = if (conflicts.isEmpty()) "" else "快捷键冲突或格式错误：" + conflicts.joinToString("、")
                val msg = WinUser.MSG()
                // Peek once to create the Win32 message queue before stop() can post WM_QUIT.
                api.PeekMessage(msg, null, 0, 0, 0)
                workerId = Kernel32.INSTANCE.GetCurrentThreadId()
                ready.countDown()
                while (api.GetMessage(msg, null, 0, 0) > 0) {
                    if (msg.message == 0x0312) {
                        registered[msg.wParam.toInt()]?.let { EventQueue.invokeLater { dispatch(it) } }
                    }
                }
            } finally {
                workerId = 0
                ready.countDown()
                registered.keys.forEach { api.UnregisterHotKey(null,it) }
            }
        }
    }
    fun stop() {
        val worker = thread ?: return
        ready.await(1, java.util.concurrent.TimeUnit.SECONDS)
        val id = workerId
        if (id != 0) User32.INSTANCE.PostThreadMessage(id, 0x0012, WinDef.WPARAM(0), WinDef.LPARAM(0))
        worker.join(1000L)
        thread = null
    }
}

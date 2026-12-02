package com.xingheyuzhuan.shiguangschedule.ui.components

import com.xingheyuzhuan.shiguangschedule.tool.exportCopy
import java.awt.EventQueue
import javax.swing.JOptionPane
actual val isShareDialogSupported = true
actual fun platformShareFile(filePath: String, mimeType: String) = exportCopy(filePath)
actual fun showPlatformToast(message: String) = EventQueue.invokeLater {
    val pane = JOptionPane(message, JOptionPane.INFORMATION_MESSAGE)
    val dialog = pane.createDialog("鸡的一日")
    dialog.isModal = false
    dialog.isVisible = true
    javax.swing.Timer(2800) { dialog.dispose() }.apply { isRepeats = false; start() }
}

package com.xingheyuzhuan.shiguangschedule.tool

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.xingheyuzhuan.shiguangschedule.windows.atomicWrite
import org.jetbrains.skia.Image
import java.awt.FileDialog
import java.awt.Frame
import java.awt.EventQueue
import java.io.File
import java.nio.file.Files
import javax.swing.JOptionPane

internal fun selectFile(save: Boolean, name: String = "", extensions: List<String> = emptyList()): File? {
    val owner = Frame.getFrames().firstOrNull { it.isActive }
    val dialog = FileDialog(owner, if (save) "选择导出位置" else "选择导入文件", if (save) FileDialog.SAVE else FileDialog.LOAD)
    try {
        dialog.file = name.ifBlank { extensions.joinToString(";") { "*.$it" } }
        dialog.isVisible = true
        return dialog.file?.let { File(dialog.directory, it) }
    } finally { dialog.dispose() }
}

@Composable
actual fun rememberFileManager(callbacks: FileManagerCallbacks): FileManager {
    val current by rememberUpdatedState(callbacks)
    return remember { object : FileManager {
        override fun pickImage() {
            val file = selectFile(false, extensions = listOf("png", "jpg", "jpeg", "webp")) ?: return
            runCatching {
                val image = Image.makeFromEncoded(file.readBytes())
                try {
                    image.toComposeImageBitmap()
                } finally {
                    image.close()
                }
            }
                .onFailure { JOptionPane.showMessageDialog(null, "无法读取图片") }.also { current.onImagePicked?.invoke(it.getOrNull()) }
        }
        override fun importFile(allowedExtensions: List<String>) {
            val file = selectFile(false, extensions = allowedExtensions) ?: return
            runCatching { file.readBytes() }.onSuccess { current.onFileImported?.invoke(it, file.name) }
                .onFailure { JOptionPane.showMessageDialog(null, "无法读取文件"); current.onFileImported?.invoke(null, null) }
        }
        override fun exportFile(defaultFileName: String, bytes: ByteArray) {
            val file = selectFile(true, defaultFileName) ?: return
            current.onFileExported?.invoke(runCatching { atomicWrite(file.toPath()) { Files.write(it, bytes) } }.isSuccess)
        }
    } }
}

internal fun exportCopy(path: String) = EventQueue.invokeLater {
    val source = File(path)
    selectFile(true, source.name)?.let { target ->
        runCatching { atomicWrite(target.toPath()) { Files.copy(source.toPath(), it, java.nio.file.StandardCopyOption.REPLACE_EXISTING) } }
            .onFailure { JOptionPane.showMessageDialog(null, "导出失败") }
    }
}

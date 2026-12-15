package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.nio.file.Path

@Composable
internal fun DesktopRecoveryNotice(warning: String, root: Path, close: () -> Unit) {
    var showPreview by remember { mutableStateOf(false) }
    var openFailed by remember { mutableStateOf(false) }
    MaterialTheme {
        Surface {
            Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("只读模式 · 已暂停编辑和云同步", style = MaterialTheme.typography.titleLarge)
                SelectionContainer { Text(warning) }
                SelectionContainer { Text(root.toString(), style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = {
                        openFailed = runCatching { Desktop.getDesktop().open(root.toFile()) }.isFailure
                    }) { Text("打开数据目录") }
                    Button(onClick = close) { Text("退出") }
                }
                if (openFailed) Text("无法打开目录，请复制上方路径在文件资源管理器中查看。")
                HorizontalDivider()
                TextButton(onClick = { showPreview = !showPreview }) {
                    Text(if (showPreview) "收起本机预览" else "只读查看本机课程和待办")
                }
                if (showPreview) {
                    val rows by produceState<List<String>?>(null, root) {
                        value = withContext(Dispatchers.IO) { desktopRecoveryPreview(root) }
                    }
                    Text("每类至多 30 条，可能未恢复完整。")
                    SelectionContainer { Text(rows?.joinToString("\n") ?: "正在读取…") }
                }
            }
        }
    }
}

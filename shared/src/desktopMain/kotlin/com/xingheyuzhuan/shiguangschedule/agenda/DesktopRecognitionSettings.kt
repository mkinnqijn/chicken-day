package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nevoit.cresto.feature.settings.util.SettingsManager

@Composable
internal fun DesktopRecognitionSettings(close: () -> Unit) {
    var address by remember { mutableStateOf(SettingsManager.recognitionUrl) }
    var textModel by remember { mutableStateOf(SettingsManager.aiTextModel) }
    var imageModel by remember { mutableStateOf(SettingsManager.aiMultimodalModel) }
    var secret by remember { mutableStateOf("") }
    var keySaved by remember { mutableStateOf(SettingsManager.aiApiKey.isNotBlank()) }
    var problem by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("待办识别 API") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("选择 API 识别时，文字或图片将发送到这里配置的服务。留空地址时沿用默认服务。")
                OutlinedTextField(address, { address = it }, label = { Text("HTTPS 服务地址") }, singleLine = true)
                OutlinedTextField(textModel, { textModel = it }, label = { Text("文本模型") }, singleLine = true)
                OutlinedTextField(imageModel, { imageModel = it }, label = { Text("图像模型") }, singleLine = true)
                OutlinedTextField(secret, { secret = it }, label = { Text(if (keySaved) "更换 API Key" else "API Key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                if (keySaved) TextButton({
                    runCatching { SettingsManager.clearKey() }
                        .onSuccess { keySaved = false; secret = "" }
                        .onFailure { problem = true }
                }) { Text("清除已保存的 API Key") }
                if (problem) Text("无法保存。请检查 HTTPS 地址或 Windows 凭据存储。", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({
                runCatching { SettingsManager.save(address, secret.trim().ifBlank { null }, textModel, imageModel) }
                    .onSuccess { close() }
                    .onFailure { problem = true }
            }) { Text("保存识别配置") }
        },
        dismissButton = { TextButton(close) { Text("取消") } }
    )
}

package com.xingheyuzhuan.shiguangschedule.cloud

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

sealed interface CloudStatus {
    data object Idle : CloudStatus
    data object Working : CloudStatus
    data class Failed(val reason: String) : CloudStatus
    data class Synced(val conflicts: Int) : CloudStatus
}

private enum class AccountForm { Login, Register, Confirm, Recovery, NewPassword }

@Composable
fun CloudSettings(
    account: CloudAccount?,
    status: CloudStatus,
    syncNow: suspend () -> Boolean,
    logout: suspend () -> Unit,
    backupAvailable: () -> Boolean = { false },
    exportBackup: () -> Unit = {},
    exportConflicts: suspend (ByteArray) -> Unit = {},
    lastSuccess: Instant? = null
) {
    var open by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text("云端同步") }, modifier = Modifier.clickable { open = true })
    if (!open) return
    if (account == null) {
        AlertDialog(onDismissRequest = { open = false }, title = { Text("云端同步") },
            text = { Text("当前版本尚未配置云端服务。课程和待办仍可在本机使用。") },
            confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } })
        return
    }

    val current by account.session.collectAsState()
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf(AccountForm.Login) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun change(to: AccountForm) {
        form = to
        password = ""
        code = ""
        message = null
    }

    fun perform(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: LocalAccountMismatch) {
                message = "这份本地数据已绑定另一账号。请使用原账号登录。"
            } catch (e: CloudHttpError) {
                message = when {
                    e.errorCode == "email_not_confirmed" -> "请先验证邮箱。"
                    e.status == 429 -> "操作过于频繁，请稍后重试。"
                    form == AccountForm.Login && e.status in 400..422 -> "邮箱或密码有误，请检查后重试。"
                    form in listOf(AccountForm.Confirm, AccountForm.NewPassword) && e.status in 400..422 ->
                        "验证码无效或已过期，请检查后重试。"
                    else -> "云端请求失败，请稍后重试。"
                }
            } catch (_: Exception) {
                message = "暂时无法完成，请检查网络后重试。"
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(onDismissRequest = { if (!busy) open = false }, title = { Text("云端同步") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val signedIn = current
            if (signedIn != null || lastSuccess != null) {
                val localTime = lastSuccess?.toLocalDateTime(TimeZone.currentSystemDefault())
                val formatted = localTime?.let { "${it.date} ${it.time.toString().take(8)}" }
                Text("上次成功同步：${formatted ?: "尚未成功同步"}")
            }
            if (signedIn != null) {
                Text(signedIn.user.email.orEmpty())
                Text(when (status) {
                    CloudStatus.Idle -> "等待同步"
                    CloudStatus.Working -> "正在同步…"
                    is CloudStatus.Failed -> status.reason
                    is CloudStatus.Synced -> if (status.conflicts == 0) "同步完成" else
                        "同步完成，变更历史已保留 ${status.conflicts} 处冲突的原始版本。"
                })
                Button(onClick = { perform { syncNow() } }, enabled = !busy && status != CloudStatus.Working) {
                    Text("立即同步")
                }
                TextButton(onClick = { perform { logout(); change(AccountForm.Login) } }, enabled = !busy) {
                    Text("退出此设备")
                }
                if (status is CloudStatus.Synced && status.conflicts > 0) {
                    TextButton(enabled = !busy, onClick = {
                        perform { exportConflicts(account.conflictHistory()) }
                    }) { Text("导出冲突原始版本") }
                }
            } else {
                if (status is CloudStatus.Failed) Text(status.reason)
                if (form == AccountForm.Login) Text("首次同步会备份本机数据，并合并本机与账号中的数据。")
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("邮箱") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                if (form in listOf(AccountForm.Login, AccountForm.Register, AccountForm.NewPassword)) {
                    OutlinedTextField(value = password, onValueChange = { password = it },
                        label = { Text(if (form == AccountForm.NewPassword) "新密码" else "密码") },
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                }
                if (form in listOf(AccountForm.Confirm, AccountForm.NewPassword)) {
                    OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(10) },
                        label = { Text("邮箱验证码") }, singleLine = true, enabled = !busy,
                        modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                val inputReady = email.trim().contains('@') && when (form) {
                    AccountForm.Login -> password.isNotEmpty()
                    AccountForm.Register -> password.length >= 8
                    AccountForm.Confirm -> code.length >= 6
                    AccountForm.Recovery -> true
                    AccountForm.NewPassword -> code.length >= 6 && password.length >= 8
                }
                Button(enabled = inputReady && !busy, onClick = {
                    perform {
                        val address = email.trim()
                        when (form) {
                            AccountForm.Login -> account.login(address, password)
                            AccountForm.Register -> if (!account.register(address, password)) {
                                change(AccountForm.Confirm)
                                message = "请输入邮箱收到的注册验证码。"
                            }
                            AccountForm.Confirm -> account.confirmEmail(address, code)
                            AccountForm.Recovery -> {
                                account.requestReset(address)
                                change(AccountForm.NewPassword)
                                message = "如果该邮箱已注册，会收到密码找回验证码。"
                            }
                            AccountForm.NewPassword -> {
                                account.resetPassword(address, code, password)
                                change(AccountForm.Login)
                                message = "密码已更新，请重新登录。"
                            }
                        }
                        password = ""
                    }
                }) { Text(when (form) {
                    AccountForm.Login -> "登录"
                    AccountForm.Register -> "注册并发送验证码"
                    AccountForm.Confirm -> "验证邮箱"
                    AccountForm.Recovery -> "发送找回验证码"
                    AccountForm.NewPassword -> "重设密码"
                }) }
                if (form == AccountForm.Login) {
                    TextButton(enabled = !busy, onClick = { change(AccountForm.Register) }) { Text("注册账号") }
                    TextButton(enabled = !busy, onClick = { change(AccountForm.Confirm) }) { Text("输入注册验证码") }
                    TextButton(enabled = !busy, onClick = { change(AccountForm.Recovery) }) { Text("忘记密码") }
                } else {
                    if (form in listOf(AccountForm.Register, AccountForm.NewPassword)) Text("密码至少需要 8 个字符。")
                    TextButton(enabled = !busy, onClick = { change(AccountForm.Login) }) { Text("返回登录") }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (backupAvailable()) TextButton(enabled = !busy, onClick = exportBackup) { Text("导出首次同步前备份") }
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("关闭") } })
}

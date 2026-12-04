package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaBackupReview
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopRecognitionSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.tool.selectFile
import java.awt.Desktop
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

@Composable internal fun ImportPrompt(selected:File,cloud:DesktopCloudSync,close:()->Unit) {
    val scope=rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember(selected) { mutableStateOf<String?>(null) }
    var checkingJson by remember(selected) { mutableStateOf(selected.extension.equals("json", ignoreCase = true)) }
    var agendaJson by remember(selected) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(selected) {
        if (checkingJson) {
            agendaJson = withContext(Dispatchers.IO) {
                runCatching {
                    if (selected.length() !in 1..(32L * 1024 * 1024)) null
                    else selected.readBytes().takeIf { bytes ->
                        syncJson.parseToJsonElement(bytes.decodeToString()).jsonObject["todos"] is JsonArray
                    }
                }.getOrNull()
            }
            checkingJson = false
        }
    }
    if (checkingJson) return
    val bytes = agendaJson
    if (bytes != null && result == null) {
        DesktopAgendaBackupReview(cloud, bytes) { message ->
            if (message == null) close() else result = message
        }
        return
    }
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("导入备份")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(selected.name)
            Text(result ?: "导入前会在数据目录的 backups 文件夹保存当前资料。整库备份会恢复对应的记录和页面设置，课程转换文件会更新当前课表。")
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    },confirmButton={TextButton(enabled=!busy,onClick={
        if(result!=null) close() else scope.launch {
            busy=true
            result=try { withContext(Dispatchers.IO){ DesktopBackup.import(cloud,selected) } } catch(e:Exception) { "导入失败：${e.message}" }
            busy=false
        }
    }){Text(if(result==null)"确认导入" else "完成")}},dismissButton={ if(result==null)TextButton(enabled=!busy,onClick=close){Text("取消")} })
}

@Composable private fun OptionToggle(label:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f));Switch(checked,onChange)
    }
}

@Composable internal fun DesktopOptions(cloud:DesktopCloudSync,close:()->Unit,rebind:()->Unit,widget:()->Unit) {
    val scope=rememberCoroutineScope()
    val revision by WindowsPrefs.changes.collectAsState()
    val keyError by Hotkeys.errors.collectAsState()
    val reminderError by Reminders.error.collectAsState()
    var section by remember {mutableStateOf("桌面")}
    var notice by remember {mutableStateOf("")}
    var importing by remember {mutableStateOf<File?>(null)}
    var startup by remember {mutableStateOf(runCatching {NativeWindow.autoStart()}.getOrDefault(false))}
    var busy by remember {mutableStateOf(false)}
    var url by remember { mutableStateOf(WindowsPrefs.get("cloud.url",System.getenv("CHICKEN_SUPABASE_URL").orEmpty())) }
    var key by remember { mutableStateOf(WindowsPrefs.get("cloud.key",System.getenv("CHICKEN_SUPABASE_PUBLISHABLE_KEY").orEmpty())) }
    var recognition by remember { mutableStateOf(false) }
    fun perform(action:()->Unit) { runCatching(action).onFailure { notice=it.message ?: "设置失败" } }
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("桌面选项")},text={
        Column(Modifier.widthIn(min=320.dp,max=580.dp).heightIn(max=535.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("桌面","快捷键","数据","服务").forEach { name->
                    FilterChip(section==name,{section=name;notice=""},{Text(name)},modifier=Modifier.padding(end=5.dp))
                }
            }
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                when(section) {
                    "桌面" -> {
                        key(revision) {
                            OptionToggle("关闭窗口时隐藏到托盘",WindowsPrefs.getBoolean("close.tray",true)){WindowsPrefs.putBoolean("close.tray",it)}
                            OptionToggle("小组件置顶",WindowsPrefs.getBoolean("widget.top",false)){WindowsPrefs.putBoolean("widget.top",it)}
                            OptionToggle("暂停通知",WindowsPrefs.getBoolean("paused",false)){WindowsPrefs.putBoolean("paused",it)}
                        }
                        OptionToggle("登录 Windows 后启动",startup){ enabled->perform {NativeWindow.setAutoStart(enabled);startup=NativeWindow.autoStart()} }
                        TextButton(widget){Text("打开今日小组件")}
                        if(reminderError.isNotBlank()) Text("提醒状态：$reminderError",style=MaterialTheme.typography.bodySmall)
                    }
                    "快捷键" -> {
                        val edits=remember { mutableStateMapOf<String,String>().also { m->Hotkeys.defaults.forEach {(a,v)->m[a]=WindowsPrefs.get("key.$a",v)} } }
                        val labels=listOf("打开主窗口","显示或隐藏窗口","快速新增事项","查看今日安排")
                        Hotkeys.defaults.keys.forEachIndexed { i,a->
                            OutlinedTextField(edits[a].orEmpty(),{edits[a]=it},singleLine=true,label={Text(labels[i])},modifier=Modifier.fillMaxWidth())
                        }
                        Text("可组合 Ctrl、Alt、Shift 与一个字母或数字。",style=MaterialTheme.typography.bodySmall)
                        Button({perform {
                            val parsed=edits.values.map {requireNotNull(Hotkeys.parse(it)) {"快捷键格式有误"}}
                            require(parsed.distinct().size==parsed.size){"四个动作需要使用不同快捷键"}
                            edits.forEach {(a,v)->WindowsPrefs.put("key.$a",v)};rebind();notice="已重新注册快捷键"
                        }}){Text("应用快捷键")}
                        if(keyError.isNotBlank())Text(keyError,color=MaterialTheme.colorScheme.error)
                    }
                    "数据" -> {
                        Text("本地数据目录",style=MaterialTheme.typography.titleSmall)
                        Text(dataRoot.toString(),style=MaterialTheme.typography.bodySmall)
                        TextButton({perform {Desktop.getDesktop().open(dataRoot.toFile())}}){Text("打开数据文件夹")}
                        Button(enabled=!busy,onClick={
                            val target=selectFile(true,"鸡的一日-${java.time.LocalDate.now()}.chickenday")
                            if(target!=null) scope.launch {
                                busy=true
                                notice=try { withContext(Dispatchers.IO){DesktopBackup.export(cloud,target)};"已导出完整备份" } catch(e:Exception){"导出失败：${e.message}"}
                                busy=false
                            }
                        }){Text("导出课程、待办与页面设置")}
                        OutlinedButton(enabled=!busy,onClick={importing=selectFile(false,extensions=listOf("chickenday","zip","json"))}){Text("导入备份或课表")}
                    }
                    else -> {
                        Text("云同步服务",style=MaterialTheme.typography.titleSmall)
                        OutlinedTextField(url,{url=it},singleLine=true,label={Text("Supabase 项目地址")})
                        OutlinedTextField(key,{key=it},singleLine=true,label={Text("Publishable Key")})
                        TextButton({perform {
                            val cfg=SupabaseConfig(url.trim(),key.trim())
                            val current=WindowsPrefs.cloudConfig()
                            val bound=Files.exists(dataRoot.resolve("files/cloud-v1/library-owner")) || Files.exists(dataRoot.resolve("session.dpapi"))
                            require(!bound || current?.url==cfg.url){"此资料库已绑定云服务"}
                            WindowsPrefs.put("cloud.url",cfg.url); WindowsPrefs.put("cloud.key",cfg.publicKey);notice="已保存。重新启动后可登录。"
                        }}) {Text("保存云服务配置")}
                        TextButton({ recognition = true }) { Text("待办识别 API") }
                    }
                }
                if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodySmall)
            }
        }
    },confirmButton={TextButton(enabled=!busy,onClick=close){Text("完成")}})
    if (recognition) DesktopRecognitionSettings { recognition = false }
    importing?.let { ImportPrompt(it,cloud){importing=null} }
}

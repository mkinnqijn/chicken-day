package com.xingheyuzhuan.shiguangschedule.cloud

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AndroidCloudSettings(cloud: AndroidCloudSync?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backup = cloud?.preMergeBackup?.archive
    val conflicts = remember { mutableStateOf<ByteArray?>(null) }
    val exportConflicts = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val bytes = conflicts.value
        conflicts.value = null
        if (uri != null && bytes != null) scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
                }
                "已导出冲突原始版本"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "冲突导出失败"
            }
            Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null || backup == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).use { output ->
                        backup.inputStream().use { it.copyTo(output) }
                    }
                }
                "已导出首次同步前备份"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "备份导出失败"
            }
            Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
        }
    }
    val lastSuccess = cloud?.lastSuccess?.collectAsState()?.value
    CloudSettings(cloud?.account, cloud?.status?.collectAsState()?.value ?: CloudStatus.Idle,
        syncNow = { cloud?.syncNow() ?: false }, logout = { cloud?.logout() },
        backupAvailable = { backup?.isFile == true }, exportBackup = { export.launch("chicken-day-before-cloud.zip") },
        lastSuccess = lastSuccess, exportConflicts = {
            conflicts.value = it
            exportConflicts.launch("chicken-day-sync-conflicts.json")
        })
}

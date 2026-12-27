package com.xingheyuzhuan.shiguangschedule.ui.settings.conversion

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.Destination
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.tool.FileManagerCallbacks
import com.xingheyuzhuan.shiguangschedule.tool.rememberFileManager
import com.xingheyuzhuan.shiguangschedule.ui.components.ShareDialog
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.SYSTEM
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.a11y_back
import shiguangschedule.shared.generated.resources.a11y_details
import shiguangschedule.shared.generated.resources.arrow_back_24px
import shiguangschedule.shared.generated.resources.chevron_right_24px
import shiguangschedule.shared.generated.resources.desc_backup_restore
import shiguangschedule.shared.generated.resources.desc_export_ics_with_alarm
import shiguangschedule.shared.generated.resources.desc_export_json_with_config
import shiguangschedule.shared.generated.resources.desc_export_personalized_course
import shiguangschedule.shared.generated.resources.desc_import_json
import shiguangschedule.shared.generated.resources.desc_import_personalized_course
import shiguangschedule.shared.generated.resources.desc_sync_to_system_calendar
import shiguangschedule.shared.generated.resources.item_generate_calendar_ics
import shiguangschedule.shared.generated.resources.desc_generate_calendar_ics
import shiguangschedule.shared.generated.resources.item_backup_restore
import shiguangschedule.shared.generated.resources.item_export_course_file
import shiguangschedule.shared.generated.resources.item_export_ics_file
import shiguangschedule.shared.generated.resources.item_export_personalized_course
import shiguangschedule.shared.generated.resources.item_import_course_file
import shiguangschedule.shared.generated.resources.item_import_personalized_course
import shiguangschedule.shared.generated.resources.item_sync_to_system_calendar
import shiguangschedule.shared.generated.resources.section_file_conversion
import shiguangschedule.shared.generated.resources.section_sync
import shiguangschedule.shared.generated.resources.snackbar_file_save_canceled
import shiguangschedule.shared.generated.resources.snackbar_file_selection_canceled
import shiguangschedule.shared.generated.resources.title_conversion
import kotlin.time.Clock

/**
 * 课表导入导出与转换设置主界面。
 * 整合了本地课表文件导入导出和系统日历同步等功能。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseTableConversionScreen(
    onNavigate: (Destination) -> Unit,
    onBack: () -> Unit,
    viewModel: CourseTableConversionViewModel = koinViewModel(),
    appStorage: AppStorage = koinInject(),
    showPersonalizedImport: Boolean = true,
    showPersonalizedExport: Boolean = false,
    calendarIcsPath: String? = null
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val snackbarFileSelectionCanceled = stringResource(Res.string.snackbar_file_selection_canceled)
    val snackbarFileSaveCanceled = stringResource(Res.string.snackbar_file_save_canceled)

    var pendingImportTableId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPersonalizedImport by rememberSaveable { mutableStateOf(false) }

    // 用于暂存导出的缓存路径和触发 ShareDialog 的路径状态
    var pendingShareFilePath by remember { mutableStateOf<String?>(null) }
    var shareFilePath by remember { mutableStateOf<String?>(null) }
    var shareFileMimeType by remember { mutableStateOf("application/json") }

    val fileManager = rememberFileManager(
        callbacks = FileManagerCallbacks(
            onFileImported = { bytes, _ ->
                val tableId = pendingImportTableId
                if (bytes != null && tableId != null) {
                    val source = Buffer().write(bytes)
                    viewModel.handleFileImport(tableId, source, pendingPersonalizedImport)
                } else if (bytes == null) {
                    coroutineScope.launch { snackbarHostState.showSnackbar(snackbarFileSelectionCanceled) }
                }
                pendingImportTableId = null
            },
            onFileExported = { success ->
                if (success) {
                    shareFilePath = pendingShareFilePath
                } else {
                    pendingShareFilePath = null
                    coroutineScope.launch { snackbarHostState.showSnackbar(snackbarFileSaveCanceled) }
                }
            }
        )
    )

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ConversionEvent.LaunchImportFilePicker -> {
                    pendingImportTableId = event.tableId
                    pendingPersonalizedImport = event.personalized
                    fileManager.importFile(listOf("json"))
                }
                is ConversionEvent.LaunchExportFileCreator -> {
                    val timestamp = Clock.System.now().toEpochMilliseconds()
                    val suffix = if (event.personalized) "_personalized" else ""
                    val fileName = "shiguangschedule_$timestamp$suffix.json"

                    val shareTempDir = appStorage.cacheDir / "share_temp"
                    val tempFilePath = shareTempDir / fileName
                    val bytes = withContext(Dispatchers.IO) {
                        event.jsonContent.encodeToByteArray().also { data ->
                            FileSystem.SYSTEM.createDirectories(shareTempDir)
                            runCatching {
                                FileSystem.SYSTEM.list(shareTempDir).forEach { FileSystem.SYSTEM.delete(it, mustExist = false) }
                            }
                            FileSystem.SYSTEM.write(tempFilePath) { write(data) }
                        }
                    }
                    pendingShareFilePath = tempFilePath.toString()
                    shareFileMimeType = "application/json"
                    fileManager.exportFile(fileName, bytes)
                }
                is ConversionEvent.LaunchExportIcsFileCreator -> {
                    val timestamp = Clock.System.now().toEpochMilliseconds()
                    val fileName = "shiguangschedule_$timestamp.ics"
                    val bytes = event.icsContent.encodeToByteArray()
                    val shareTempDir = appStorage.cacheDir / "share_temp"
                    val tempFilePath = shareTempDir / fileName
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        FileSystem.SYSTEM.createDirectories(shareTempDir)
                        runCatching {
                            FileSystem.SYSTEM.list(shareTempDir).forEach { FileSystem.SYSTEM.delete(it, mustExist = false) }
                        }
                        FileSystem.SYSTEM.write(tempFilePath) {
                            write(bytes)
                        }
                    }
                    pendingShareFilePath = tempFilePath.toString()
                    shareFileMimeType = "text/calendar"

                    fileManager.exportFile(fileName, bytes)
                }
                is ConversionEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(stringResource(Res.string.title_conversion)) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = vectorResource(Res.drawable.arrow_back_24px),
                                contentDescription = stringResource(Res.string.a11y_back)
                            )
                        }
                    }
                )
                if (uiState.isLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(16.dp))

            Text(stringResource(Res.string.section_file_conversion), style = MaterialTheme.typography.titleLarge, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    ConversionRow(
                        title = stringResource(Res.string.item_import_course_file),
                        desc = stringResource(Res.string.desc_import_json),
                        enabled = !uiState.isLoading,
                        onClick = { viewModel.onImportClick() }
                    )
                    if (showPersonalizedImport) {
                        HorizontalDivider()
                        ConversionRow(
                            title = stringResource(Res.string.item_import_personalized_course),
                            desc = stringResource(Res.string.desc_import_personalized_course),
                            enabled = !uiState.isLoading,
                            onClick = { viewModel.onImportClick(personalized = true) }
                        )
                    }
                    HorizontalDivider()
                    ConversionRow(
                        title = stringResource(Res.string.item_export_course_file),
                        desc = stringResource(Res.string.desc_export_json_with_config),
                        enabled = !uiState.isLoading,
                        onClick = { viewModel.onExportClick() }
                    )
                    if (showPersonalizedExport) {
                        HorizontalDivider()
                        ConversionRow(
                            title = stringResource(Res.string.item_export_personalized_course),
                            desc = stringResource(Res.string.desc_export_personalized_course),
                            enabled = !uiState.isLoading,
                            onClick = { viewModel.onExportClick(personalized = true) }
                        )
                    }
                    HorizontalDivider()
                    ConversionRow(
                        title = stringResource(Res.string.item_export_ics_file),
                        desc = stringResource(Res.string.desc_export_ics_with_alarm),
                        enabled = !uiState.isLoading,
                        onClick = { viewModel.onExportIcsClick() }
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Text(stringResource(Res.string.section_sync), style = MaterialTheme.typography.titleLarge, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    ConversionRow(
                        title = stringResource(if (calendarIcsPath == null) Res.string.item_sync_to_system_calendar
                            else Res.string.item_generate_calendar_ics),
                        desc = stringResource(if (calendarIcsPath == null) Res.string.desc_sync_to_system_calendar
                            else Res.string.desc_generate_calendar_ics),
                        onClick = { viewModel.onSyncToCalendarClick(calendarIcsPath) }
                    )
                    HorizontalDivider()
                    ConversionRow(
                        title = stringResource(Res.string.item_backup_restore),
                        desc = stringResource(Res.string.desc_backup_restore),
                        onClick = { onNavigate(Destination.BackupAndRestore) }
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    ConversionDialogOverlay(
        uiState = uiState,
        onDismiss = { viewModel.dismissDialog() },
        onConfirmImport = { viewModel.onImportTableSelected(it) },
        onConfirmExport = { id, mins -> viewModel.onExportTableSelected(id, mins) }
    )

    shareFilePath?.let { path ->
        ShareDialog(
            filePath = path,
            mimeType = shareFileMimeType,
            onDismiss = {
                shareFilePath = null
                pendingShareFilePath = null
            }
        )
    }
}

/**
 * 转换页面的列表行子组件。
 */
@Composable
private fun ConversionRow(
    title: String,
    desc: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(4.dp))
            Text(desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            imageVector = vectorResource(Res.drawable.chevron_right_24px),
            contentDescription = stringResource(Res.string.a11y_details),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

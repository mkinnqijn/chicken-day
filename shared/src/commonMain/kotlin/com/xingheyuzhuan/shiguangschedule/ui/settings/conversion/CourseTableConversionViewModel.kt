package com.xingheyuzhuan.shiguangschedule.ui.settings.conversion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xingheyuzhuan.shiguangschedule.data.model.CourseImportExport
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseConversionRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.PersonalizedCourseTransferRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.use
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.KoinViewModel
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.*

/**
 * 课表导入/导出界面的 ViewModel。
 * 负责处理跨平台课表数据的导入、导出、日历同步等业务逻辑，并通过状态与一次性事件与 UI 交互。
 */
@KoinViewModel
class CourseTableConversionViewModel(
    private val courseConversionRepository: CourseConversionRepository,
    private val personalizedTransfer: PersonalizedCourseTransferRepository
) : ViewModel() {

    // UI 状态流：维护界面加载状态及各类对话框的显隐控制
    private val _uiState = MutableStateFlow(ConversionUiState())
    val uiState = _uiState.asStateFlow()

    // UI 事件通道：用于向前端发送一次性副作用事件（如拉起文件选择器、弹出提示消息等）
    private val _events = Channel<ConversionEvent>()
    val events = _events.receiveAsFlow()

    /**
     * 点击导入按钮：显示导入课表选择对话框
     */
    fun onImportClick(personalized: Boolean = false) {
        _uiState.value = _uiState.value.copy(showImportTableDialog = true, personalizedImport = personalized)
    }

    /**
     * 点击导出 JSON 按钮：显示导出选择对话框并指定类型为 JSON
     */
    fun onExportClick(personalized: Boolean = false) {
        _uiState.value = _uiState.value.copy(
            showExportTableDialog = true,
            exportType = if (personalized) ExportType.PERSONALIZED_JSON else ExportType.JSON
        )
    }

    /**
     * 点击导出 ICS 按钮：显示导出选择对话框并指定类型为 ICS
     */
    fun onExportIcsClick() {
        _uiState.value = _uiState.value.copy(
            showExportTableDialog = true,
            exportType = ExportType.ICS
        )
    }

    /**
     * 关闭所有弹窗对话框
     */
    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(
            showImportTableDialog = false,
            showExportTableDialog = false
        )
    }

    /**
     * 当用户在弹窗中选择具体某张课表进行导入时触发
     */
    fun onImportTableSelected(tableId: String) {
        val personalized = _uiState.value.personalizedImport
        viewModelScope.launch {
            _events.send(ConversionEvent.LaunchImportFilePicker(tableId, personalized))
            dismissDialog()
        }
    }

    /**
     * 当用户在弹窗中确认导出课表时触发（根据当前 exportType 区分 JSON 或 ICS）
     */
    fun onExportTableSelected(tableId: String, alarmMinutes: Int?) {
        val exportType = _uiState.value.exportType
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            try {
                if (exportType == ExportType.JSON || exportType == ExportType.PERSONALIZED_JSON) {
                    val personalized = exportType == ExportType.PERSONALIZED_JSON
                    val jsonString = if (personalized) {
                        personalizedTransfer.export(tableId)
                    } else {
                        courseConversionRepository.exportCourseTableToJson(tableId)?.let { model ->
                            CourseImportExport.json.encodeToString(CourseImportExport.CourseTableExportModel.serializer(), model)
                        }
                    }
                    if (jsonString != null) {
                        _events.send(ConversionEvent.LaunchExportFileCreator(jsonString, personalized))
                    } else {
                        val message = getString(Res.string.error_export_table_not_found)
                        _events.send(ConversionEvent.ShowMessage(message))
                    }
                } else if (exportType == ExportType.ICS) {
                    val icsContent = courseConversionRepository.exportToIcsString(tableId, alarmMinutes)
                    if (icsContent != null) {
                        _events.send(ConversionEvent.LaunchExportIcsFileCreator(icsContent))
                    } else {
                        val message = getString(Res.string.error_ics_export_data_failed)
                        _events.send(ConversionEvent.ShowMessage(message))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorMessage = e.message ?: ""
                val message = getString(Res.string.error_export_failed, errorMessage)
                _events.send(ConversionEvent.ShowMessage(message))
            } finally {
                _uiState.value = _uiState.value.copy(isLoading = false)
                dismissDialog()
            }
        }
    }

    /**
     * 处理文件导入逻辑：通过 Okio 的 BufferedSource 读取文件文本并解析入库
     */
    fun handleFileImport(tableId: String, source: BufferedSource, personalized: Boolean) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            try {
                val jsonString = withContext(Dispatchers.Default) { source.use { it.readUtf8() } }
                if (personalized) {
                    personalizedTransfer.import(tableId, jsonString)
                } else {
                    val model = CourseImportExport.json.decodeFromString<CourseImportExport.CourseTableImportModel>(jsonString)
                    courseConversionRepository.importCourseTableFromJson(tableId, model)
                }

                val message = getString(Res.string.toast_import_success)
                _events.send(ConversionEvent.ShowMessage(message))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                val error = if (personalized) Res.string.error_import_personalized_course else Res.string.error_import_failed
                val message = getString(error)
                _events.send(ConversionEvent.ShowMessage(message))
            } finally {
                _uiState.value = _uiState.value.copy(isLoading = false)
            }
        }
    }

    /**
     * 点击同步到系统日历按钮触发的逻辑
     */
    fun onSyncToCalendarClick(calendarIcsPath: String? = null) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            val failure = if (calendarIcsPath == null) Res.string.error_sync_calendar_failed else Res.string.error_calendar_ics_failed
            try {
                val success = courseConversionRepository.syncCurrentTableToSystemCalendar()
                val message = when {
                    !success -> getString(failure)
                    calendarIcsPath != null -> getString(Res.string.toast_calendar_ics_generated, calendarIcsPath)
                    else -> getString(Res.string.toast_sync_calendar_success)
                }
                _events.send(ConversionEvent.ShowMessage(message))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _events.send(ConversionEvent.ShowMessage(getString(failure)))
            } finally {
                _uiState.value = _uiState.value.copy(isLoading = false)
            }
        }
    }
}

/**
 * 课表转换界面的 UI 状态数据类
 */
data class ConversionUiState(
    val isLoading: Boolean = false,
    val showImportTableDialog: Boolean = false,
    val showExportTableDialog: Boolean = false,
    val personalizedImport: Boolean = false,
    val exportType: ExportType = ExportType.NONE
)

/**
 * 导出类型枚举
 */
enum class ExportType {
    NONE,
    JSON,
    PERSONALIZED_JSON,
    ICS
}

/**
 * 界面一次性副作用事件密封类
 */
sealed class ConversionEvent {
    data class LaunchImportFilePicker(val tableId: String, val personalized: Boolean) : ConversionEvent()
    data class LaunchExportFileCreator(val jsonContent: String, val personalized: Boolean) : ConversionEvent()
    data class LaunchExportIcsFileCreator(val icsContent: String) : ConversionEvent()
    data class ShowMessage(val message: String) : ConversionEvent()
}

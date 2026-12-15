package com.xingheyuzhuan.shiguangschedule.widget

import com.nevoit.cresto.data.todo.isLibraryProtected
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.data.model.schedule_style.ScheduleGridStyleProto
import com.xingheyuzhuan.shiguangschedule.data.model.toProto
import com.xingheyuzhuan.shiguangschedule.data.repository.WidgetRepository
import com.xingheyuzhuan.shiguangschedule.data.sync.WidgetDataSynchronizer
import com.xingheyuzhuan.shiguangschedule.widget.compact.CompactNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.compact.CompactNativeRenderer
import com.xingheyuzhuan.shiguangschedule.widget.double_days.DoubleDaysNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.double_days.DoubleDaysNativeRenderer
import com.xingheyuzhuan.shiguangschedule.widget.list_vertical.ListVerticalNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.list_vertical.ListVerticalNativeRenderer
import com.xingheyuzhuan.shiguangschedule.widget.tiny.TinyNativeProvider
import com.xingheyuzhuan.shiguangschedule.widget.tiny.TinyNativeRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.time.LocalDate

// 创建一个局部的注入代理中心，用于在全局顶层方法中安全提取注入实例
private object WidgetDependencyContainer : KoinComponent {
    val repository: WidgetRepository by inject()
    val synchronizer: WidgetDataSynchronizer by inject()
    val styleDataStore: DataStore<ScheduleGridStyleProto> by inject()
}

/**
 * 系统或定时任务主动刷新 Widget 时，先把主数据库的当前数据同步到 Widget 缓存，
 * 再生成 RemoteViews，避免把旧缓存误判成当天无课。
 */
suspend fun syncAndUpdateAllWidgets(context: Context): Boolean {
    if (context.isLibraryProtected()) return false
    try {
        WidgetDependencyContainer.synchronizer.syncNow(notifyCompletion = false)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        // Do not replace an existing launcher display with potentially expired rows.
        Log.e("WidgetUpdateHelper", "同步 Widget 数据失败，保留上次显示", error)
        return false
    }
    return updateAllWidgets(context)
}

private val renderLock = Mutex()

suspend fun updateAllWidgets(context: Context): Boolean = withContext(Dispatchers.IO) {
    renderLock.withLock { renderWidgets(context) }
}

private suspend fun renderWidgets(context: Context): Boolean {
    return try {
        // 1. 从 Koin 容器中动态获取单例化的仓库与 DataStore
        val repository = WidgetDependencyContainer.repository
        val styleDataStore = WidgetDependencyContainer.styleDataStore

        // 2. 准备基础数据
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)

        val dbCourses = readWidgetValue(3_000L) {
            repository.getWidgetCoursesByDateRange(today.toString(), tomorrow.toString()).first()
        } ?: return false

        val currentWeek = readWidgetValue(2_000L) {
            repository.getCurrentWeekFlow().first() ?: 0
        } ?: return false

        val currentStyle = readWidgetValue(2_000L) {
            styleDataStore.data.first()
        } ?: return false

        val finalStyleToSync = if (currentStyle.course_color_maps.isEmpty()) {
            ScheduleGridStyle.DEFAULT.toProto()
        } else {
            currentStyle
        }

        // 3. 构造数据快照 (Protobuf)
        val courseProtoList = dbCourses.map { course ->
            WidgetCourseProto(
                id = course.id,
                name = course.name,
                widget_short_name = course.widgetShortName.orEmpty(),
                teacher = course.teacher,
                position = course.position,
                start_time = course.startTime,
                end_time = course.endTime,
                color_int = course.colorInt,
                is_skipped = course.isSkipped,
                date = course.date
            )
        }

        val snapshot = WidgetSnapshot(
            current_week = currentWeek,
            style = finalStyleToSync,
            courses = courseProtoList
        )

        // 4. 定义所有原生尺寸的映射列表
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val nativeConfigs = listOf(
            TinyNativeProvider::class.java to TinyNativeRenderer::render,
            CompactNativeProvider::class.java to CompactNativeRenderer::render,
            DoubleDaysNativeProvider::class.java to DoubleDaysNativeRenderer::render,
            ListVerticalNativeProvider::class.java to ListVerticalNativeRenderer::render
        )

        // 5. 统一分发更新
        var rendered = true
        nativeConfigs.forEach { (providerClass, renderFunc) ->
            val componentName = ComponentName(context, providerClass)
            val ids = appWidgetManager.getAppWidgetIds(componentName)

            if (ids.isNotEmpty()) {
                try {
                    val remoteViews = renderFunc(context, snapshot)
                    appWidgetManager.updateAppWidget(componentName, remoteViews)
                    Log.d("WidgetUpdateHelper", "成功刷新规格 ${providerClass.simpleName}")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    rendered = false
                    Log.e("WidgetUpdateHelper", "规格 ${providerClass.simpleName} 渲染失败", e)
                }
            }
        }

        rendered
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Log.e("WidgetUpdateHelper", "更新流程异常", e)
        false
    }
}

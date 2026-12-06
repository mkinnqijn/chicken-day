package com.xingheyuzhuan.shiguangschedule.widget.compact

import com.xingheyuzhuan.shiguangschedule.widget.bindWidgetCloudSync
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.xingheyuzhuan.shiguangschedule.MainActivity
import com.xingheyuzhuan.shiguangschedule.R
import com.xingheyuzhuan.shiguangschedule.widget.WidgetCourseItemRenderer
import com.xingheyuzhuan.shiguangschedule.widget.WidgetSnapshot
import com.xingheyuzhuan.shiguangschedule.widget.narrowDisplayName
import com.xingheyuzhuan.shiguangschedule.widget.WidgetCourseProto
import com.xingheyuzhuan.shiguangschedule.widget.selectTodayCourses
import com.xingheyuzhuan.shiguangschedule.widget.validCoursesOn
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

object CompactNativeRenderer {

    fun render(context: Context, snapshot: WidgetSnapshot): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_today_compact_native)

        // 状态彻底重置
        resetWidgetState(rv)

        // 设置点击跳转
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.OPEN_COURSE_SCHEDULE
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        rv.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
        rv.bindWidgetCloudSync(context)

        // 数据准备
        val now = LocalTime.now()
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val currentWeek = if (snapshot.current_week <= 0) null else snapshot.current_week

        // 头部基础信息渲染
        val weekDaysArray = context.resources.getStringArray(R.array.week_days_names)
        val dayOfWeekStr = weekDaysArray[today.dayOfWeek.value - 1]
        rv.setTextViewText(R.id.tv_header_title, dayOfWeekStr)

        // 渲染周数
        if (currentWeek != null) {
            rv.setViewVisibility(R.id.tv_current_week, View.VISIBLE)
            rv.setTextViewText(R.id.tv_current_week, context.getString(R.string.status_current_week_format, currentWeek))
        } else {
            rv.setViewVisibility(R.id.tv_current_week, View.GONE)
        }

        // 情况 A：假期处理 (直接显示全屏遮罩)
        if (currentWeek == null) {
            showStatus(rv, context, context.getString(R.string.title_vacation), context.getString(R.string.widget_vacation_expecting), isFullCover = true)
            return rv
        }

        // 核心调度逻辑
        val todaySelection = snapshot.selectTodayCourses(today, now)
        val todayRemaining = todaySelection.remainingTodayCourses
        val tomorrowCourses = snapshot.validCoursesOn(tomorrow)

        // 决定渲染路径
        when {
            todayRemaining.isNotEmpty() -> {
                // 状态 1：今日剩余
                renderCourseContent(context, rv, todayRemaining, snapshot, false)
            }
            tomorrowCourses.isNotEmpty() -> {
                // 状态 2：明日预告
                rv.setTextViewText(R.id.tv_header_title, context.getString(R.string.widget_tomorrow_course_preview))
                renderCourseContent(context, rv, tomorrowCourses, snapshot, true)
            }
            else -> {
                // 状态 3：今明无课
                val tip = if (todaySelection.allTodayCourses.isEmpty()) {
                    context.getString(R.string.text_no_courses_today)
                } else {
                    context.getString(R.string.widget_today_courses_finished)
                }
                showStatus(rv, context, tip, "", isFullCover = false)
            }
        }

        return rv
    }

    /**
     * 重置所有 View 的可见性。
     */
    private fun resetWidgetState(rv: RemoteViews) {
        rv.setViewVisibility(R.id.container_full_status, View.GONE)
        rv.setViewVisibility(R.id.inner_content_card, View.VISIBLE)
        rv.setViewVisibility(R.id.container_courses, View.GONE)
        rv.setViewVisibility(R.id.container_status, View.GONE)
        rv.setViewVisibility(R.id.tv_footer, View.GONE)
        for (slotId in COURSE_SLOT_IDS) {
            rv.removeAllViews(slotId)
            rv.setViewVisibility(slotId, View.INVISIBLE)
        }
        rv.setViewVisibility(R.id.divider_compact_courses, View.GONE)
    }

    /**
     * 渲染具体的课程列表
     */
    private fun renderCourseContent(context: Context, rv: RemoteViews, courses: List<WidgetCourseProto>, snapshot: WidgetSnapshot, isTomorrow: Boolean) {
        rv.setViewVisibility(R.id.container_courses, View.VISIBLE)
        rv.setViewVisibility(R.id.container_status, View.GONE)
        rv.setViewVisibility(R.id.tv_footer, View.VISIBLE)

        val visibleCourses = courses.take(COURSE_SLOT_IDS.size)
        visibleCourses.forEachIndexed { index, course ->
            val itemRv = WidgetCourseItemRenderer.create(
                context = context,
                course = course,
                displayName = course.narrowDisplayName(),
                snapshot = snapshot
            )
            // Keep the text's top inset; reclaim only trailing space inside compact items.
            val density = context.resources.displayMetrics.density
            val itemPadding = (4 * density).roundToInt()
            itemRv.setViewPadding(R.id.course_item_root, itemPadding, itemPadding, itemPadding,
                (2 * density).roundToInt())
            val slotId = COURSE_SLOT_IDS[index]
            rv.addView(slotId, itemRv)
            rv.setViewVisibility(slotId, View.VISIBLE)
        }
        rv.setViewVisibility(
            R.id.divider_compact_courses,
            if (visibleCourses.size == 2) View.VISIBLE else View.GONE
        )

        val footerRes = if (isTomorrow) R.string.widget_course_total_count else R.string.widget_course_remaining_count
        rv.setTextViewText(R.id.tv_footer, context.getString(footerRes, courses.size))
    }

    private fun showStatus(rv: RemoteViews, context: Context, title: String, msg: String?, isFullCover: Boolean) {
        if (isFullCover) {
            rv.setViewVisibility(R.id.inner_content_card, View.GONE)
            rv.setViewVisibility(R.id.container_status, View.GONE)
            rv.setViewVisibility(R.id.container_full_status, View.VISIBLE)
            rv.setTextViewText(R.id.tv_full_status_title, title)
            if (!msg.isNullOrBlank()) {
                rv.setTextViewText(R.id.tv_full_status_msg, msg)
                rv.setViewVisibility(R.id.tv_full_status_msg, View.VISIBLE)
            }
        } else {
            rv.setViewVisibility(R.id.inner_content_card, View.VISIBLE)
            rv.setViewVisibility(R.id.container_courses, View.GONE)
            rv.setViewVisibility(R.id.tv_footer, View.GONE)
            rv.setViewVisibility(R.id.container_status, View.VISIBLE)
            rv.setViewVisibility(R.id.container_full_status, View.GONE)
            rv.setTextViewText(R.id.tv_status_title, title)
            if (!msg.isNullOrBlank()) {
                rv.setTextViewText(R.id.tv_status_msg, msg)
                rv.setViewVisibility(R.id.tv_status_msg, View.VISIBLE)
            } else {
                rv.setViewVisibility(R.id.tv_status_msg, View.GONE)
            }
        }
    }

    private val COURSE_SLOT_IDS = intArrayOf(
        R.id.container_compact_course_1,
        R.id.container_compact_course_2
    )
}

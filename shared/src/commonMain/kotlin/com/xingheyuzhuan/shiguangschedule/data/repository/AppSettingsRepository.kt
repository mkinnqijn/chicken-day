package com.xingheyuzhuan.shiguangschedule.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfigDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableDao
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import com.xingheyuzhuan.shiguangschedule.data.model.CourseAppearance
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toLocalDateTime
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import kotlin.time.Clock

/**
 * 应用配置领域仓库
 *
 * 核心职责：
 * 1. 协调全局偏好设置 (DataStore) 与课表物理配置 (Room) 之间的数据流。
 * 2. 提供时间维度计算算法（周次偏移、日期回溯）。
 */
@Single
class AppSettingsRepository(
    @Named("AppSettings") private val dataStore: DataStore<Preferences>,
    private val courseTableDao: CourseTableDao,
    private val courseTableConfigDao: CourseTableConfigDao
) {
    private val DATE_FORMATTER = LocalDate.Format {
        year()
        char('-')
        monthNumber()
        char('-')
        day()
    }

    /**
     * 课表配置模板
     * 当 DataStore 选中的课表在数据库中尚未初始化配置时，以此模板为基础进行创建。
     */
    private val COURSE_CONFIG_TEMPLATE = CourseTableConfig(
        courseTableId = "",
        showWeekends = false,
        semesterStartDate = null,
        semesterTotalWeeks = 20,
        firstDayOfWeek = DayOfWeek.MONDAY.isoDayNumber
    )

    // 应用全局设置 (DataStore)

    /**
     * 获取应用设置数据流。
     */
    fun getAppSettings(): Flow<AppSettingsModel> =
        combine(dataStore.data, courseTableDao.observeFirstTableId()) { prefs, firstTableId ->
            AppSettingsModel.fromPreferences(prefs, firstTableId.orEmpty())
        }.distinctUntilChanged()

    /**
     * 获取一次性的应用设置快照。
     */
    suspend fun getAppSettingsOnce(): AppSettingsModel {
        return getAppSettings().first()
    }

    internal suspend fun storedCourseSelection(): String? =
        dataStore.data.first()[AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID]

    internal suspend fun setStoredCourseSelection(id: String?) {
        dataStore.edit { prefs ->
            if (id == null) prefs.remove(AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID)
            else prefs[AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID] = id
        }
    }

    internal suspend fun markLocalCourseSeed(id: String) {
        dataStore.edit { it[AppSettingsModel.KEY_LOCAL_COURSE_SEED] = id }
    }

    suspend fun repairCourseSelectionAfterCloudMerge() {
        val selected = dataStore.data.first()[AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID] ?: return
        if (courseTableDao.getCourseTableById(selected) != null) return
        dataStore.edit { prefs ->
            if (prefs[AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID] == selected) {
                prefs.remove(AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID)
            }
        }
    }

    // Preserve absent keys during crash recovery; writing implicit defaults would sync new preferences.
    internal suspend fun storedCourseAppearance(): StoredCourseAppearance {
        val prefs = dataStore.data.first()
        return StoredCourseAppearance(
            prefs[AppSettingsModel.KEY_THEME_MODE], prefs[AppSettingsModel.KEY_USE_DYNAMIC_COLOR],
            prefs[AppSettingsModel.KEY_CUSTOM_LIGHT_PRIMARY], prefs[AppSettingsModel.KEY_CUSTOM_DARK_PRIMARY],
            prefs[AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES]
        )
    }

    internal suspend fun restoreCourseAppearance(appearance: StoredCourseAppearance) {
        dataStore.edit { prefs ->
            fun <T> restore(key: Preferences.Key<T>, value: T?) {
                if (value == null) prefs.remove(key) else prefs[key] = value
            }
            restore(AppSettingsModel.KEY_THEME_MODE, appearance.theme)
            restore(AppSettingsModel.KEY_USE_DYNAMIC_COLOR, appearance.dynamic)
            restore(AppSettingsModel.KEY_CUSTOM_LIGHT_PRIMARY, appearance.light)
            restore(AppSettingsModel.KEY_CUSTOM_DARK_PRIMARY, appearance.dark)
            restore(AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES, appearance.showOtherWeeks)
        }
    }

    internal suspend fun applyCourseAppearance(appearance: CourseAppearance) {
        dataStore.edit { prefs ->
            prefs[AppSettingsModel.KEY_THEME_MODE] = appearance.themeMode
            prefs[AppSettingsModel.KEY_USE_DYNAMIC_COLOR] = appearance.useDynamicColor
            prefs[AppSettingsModel.KEY_CUSTOM_LIGHT_PRIMARY] = appearance.lightPrimary
            prefs[AppSettingsModel.KEY_CUSTOM_DARK_PRIMARY] = appearance.darkPrimary
            prefs[AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES] = appearance.showNonCurrentWeekCourses
        }
    }

    /**
     * 更新应用设置。
     * 将对象解构并原子化地写入 DataStore。
     */
    suspend fun insertOrUpdateAppSettings(newSettings: AppSettingsModel) {
        dataStore.edit { prefs ->
            val defaults = AppSettingsModel()
            // Changing a device setting must not create unrelated sync records for implicit defaults.
            fun <T> setWhenConfigured(key: Preferences.Key<T>, value: T, default: T) {
                if (prefs[key] != null || value != default) prefs[key] = value
            }

            prefs[AppSettingsModel.KEY_CURRENT_COURSE_TABLE_ID] = newSettings.currentCourseTableId
            prefs[AppSettingsModel.KEY_REMINDER_ENABLED] = newSettings.reminderEnabled
            prefs[AppSettingsModel.KEY_REMIND_BEFORE_MINUTES] = newSettings.remindBeforeMinutes
            val anySkippedConfigured = prefs[AppSettingsModel.KEY_SKIPPED_DATES] != null ||
                prefs[AppSettingsModel.KEY_OFFICIAL_SKIPPED_DATES] != null ||
                prefs[AppSettingsModel.KEY_MANUAL_SKIPPED_DATES] != null ||
                prefs[AppSettingsModel.KEY_EXCLUDED_OFFICIAL_SKIPPED_DATES] != null ||
                newSettings.skippedDates.isNotEmpty() ||
                newSettings.officialSkippedDates.isNotEmpty() ||
                newSettings.manualSkippedDates.isNotEmpty() ||
                newSettings.excludedOfficialSkippedDates.isNotEmpty()
            if (anySkippedConfigured) {
                prefs[AppSettingsModel.KEY_SKIPPED_DATES] = newSettings.skippedDates
                prefs[AppSettingsModel.KEY_OFFICIAL_SKIPPED_DATES] = newSettings.officialSkippedDates
                prefs[AppSettingsModel.KEY_MANUAL_SKIPPED_DATES] = newSettings.manualSkippedDates
                prefs[AppSettingsModel.KEY_EXCLUDED_OFFICIAL_SKIPPED_DATES] = newSettings.excludedOfficialSkippedDates
            }
            prefs[AppSettingsModel.KEY_AUTO_MODE_ENABLED] = newSettings.autoModeEnabled
            prefs[AppSettingsModel.KEY_AUTO_CONTROL_MODE] = newSettings.autoControlMode.value
            prefs[AppSettingsModel.KEY_COMPAT_WEARABLE_SYNC] = newSettings.compatWearableSync
            prefs[AppSettingsModel.KEY_START_SCREEN] = newSettings.startScreen.value
            setWhenConfigured(AppSettingsModel.KEY_SHOW_NON_CURRENT_WEEK_COURSES,
                newSettings.showNonCurrentWeekCourses, defaults.showNonCurrentWeekCourses)
            setWhenConfigured(AppSettingsModel.KEY_THEME_MODE, newSettings.themeMode.value, defaults.themeMode.value)
            setWhenConfigured(AppSettingsModel.KEY_USE_DYNAMIC_COLOR, newSettings.useDynamicColor, defaults.useDynamicColor)
            setWhenConfigured(AppSettingsModel.KEY_CUSTOM_LIGHT_PRIMARY, newSettings.customLightPrimary, defaults.customLightPrimary)
            setWhenConfigured(AppSettingsModel.KEY_CUSTOM_DARK_PRIMARY, newSettings.customDarkPrimary, defaults.customDarkPrimary)
            prefs[AppSettingsModel.KEY_DEVELOPER_MODE_ENABLED] = newSettings.developerModeEnabled
        }
    }

    // 课表具体物理配置 (Room)

    /**
     * 根据课表ID获取一次性配置快照。
     */
    suspend fun getCourseConfigOnce(tableId: String): CourseTableConfig? {
        return courseTableConfigDao.getConfigOnce(tableId)
    }

    /**
     * 根据课表ID实时获取配置数据流。
     */
    fun getCourseTableConfigFlow(courseTableId: String): Flow<CourseTableConfig?> {
        return courseTableConfigDao.getConfigById(courseTableId)
    }

    /**
     * 更新或插入特定课表的物理配置。
     */
    suspend fun insertOrUpdateCourseConfig(newConfig: CourseTableConfig) {
        val constrainedConfig = when {
            newConfig.firstDayOfWeek == DayOfWeek.SUNDAY.isoDayNumber -> {
                newConfig.copy(showWeekends = true)
            }
            !newConfig.showWeekends -> {
                newConfig.copy(firstDayOfWeek = DayOfWeek.MONDAY.isoDayNumber)
            }
            else -> newConfig
        }
        courseTableConfigDao.insertOrUpdate(constrainedConfig)
    }

    // 业务算法 (时间、周次计算)

    /**
     * 核心周次偏移算法。
     */
    internal fun quickActionWeek(date: LocalDate, start: LocalDate, firstDay: Int): Int? {
        if (date < start) return null
        return getWeekIndexAtDate(date, start.toString(), firstDay)
    }

    fun getWeekIndexAtDate(
        targetDate: LocalDate,
        startDateStr: String?,
        firstDayOfWeekInt: Int
    ): Int? {
        if (startDateStr.isNullOrEmpty()) return null
        return try {
            val targetFirstDayOfWeek = DayOfWeek(firstDayOfWeekInt)
            val parsedStartDate = LocalDate.parse(startDateStr, DATE_FORMATTER)

            val alignedStartDate = getPreviousOrSameDayOfWeek(parsedStartDate, targetFirstDayOfWeek)
            val alignedTargetDate = getPreviousOrSameDayOfWeek(targetDate, targetFirstDayOfWeek)

            val diffDays = alignedTargetDate.toEpochDays() - alignedStartDate.toEpochDays()
            val diffWeeks = (diffDays / 7).toInt()
            diffWeeks + 1
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * 基于当前数据库/DataStore状态计算当前自然周次。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun calculateCurrentWeekFromDb(): Flow<Int?> = getAppSettings().flatMapLatest { appSettings ->
        val currentCourseId = appSettings.currentCourseTableId.ifEmpty {
            return@flatMapLatest flowOf(null)
        }
        courseTableConfigDao.getConfigById(currentCourseId).map { config ->
            if (config == null) return@map null
            val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val rawWeek = getWeekIndexAtDate(
                targetDate = today,
                startDateStr = config.semesterStartDate,
                firstDayOfWeekInt = config.firstDayOfWeek
            ) ?: return@map null
            if (rawWeek in 1..config.semesterTotalWeeks) rawWeek else null
        }
    }

    /**
     * 根据目标周数反推开学日期。
     */
    suspend fun setSemesterStartDateFromWeek(week: Int?) {
        val appSettings = getAppSettingsOnce()
        val currentCourseId = appSettings.currentCourseTableId.ifEmpty { return }

        val currentConfig = courseTableConfigDao.getConfigOnce(currentCourseId)
            ?: COURSE_CONFIG_TEMPLATE.copy(courseTableId = currentCourseId)

        val newStartDate = if (week != null) {
            calculateSemesterStartDate(week, currentConfig.firstDayOfWeek)
        } else {
            null
        }

        val updatedConfig = currentConfig.copy(semesterStartDate = newStartDate)
        courseTableConfigDao.insertOrUpdate(updatedConfig)
    }

    /**
     * 辅助函数：根据目标周数反推开学日期。
     */
    private fun calculateSemesterStartDate(week: Int, firstDayOfWeekInt: Int): String {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val firstDayOfWeek = if (firstDayOfWeekInt in 1..7) DayOfWeek(firstDayOfWeekInt) else DayOfWeek.MONDAY
        val startOfThisWeek = getPreviousOrSameDayOfWeek(today, firstDayOfWeek)
        val daysToSubtract = (week - 1) * 7
        val semesterStartDate = LocalDate.fromEpochDays(startOfThisWeek.toEpochDays() - daysToSubtract)
        return semesterStartDate.format(DATE_FORMATTER)
    }

    /**
     * 对齐日期到指定每周首日的指定星期几。
     */
    private fun getPreviousOrSameDayOfWeek(date: LocalDate, targetDayOfWeek: DayOfWeek): LocalDate {
        val currentDay = date.dayOfWeek.isoDayNumber
        val targetDay = targetDayOfWeek.isoDayNumber
        val daysToSubtract = if (currentDay >= targetDay) {
            currentDay - targetDay
        } else {
            7 - (targetDay - currentDay)
        }
        return LocalDate.fromEpochDays(date.toEpochDays() - daysToSubtract)
    }
}

package com.xingheyuzhuan.shiguangschedule.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
internal data class CoursePersonalization(
    val version: Int,
    val appearance: CourseAppearance,
    val showWeekends: Boolean,
    val style: String,
    val wallpaper: String? = null
)

@Serializable
internal data class CourseAppearance(
    val themeMode: String,
    val useDynamicColor: Boolean,
    val lightPrimary: Long,
    val darkPrimary: Long,
    val showNonCurrentWeekCourses: Boolean
) {
    companion object {
        fun fromSettings(settings: AppSettingsModel) = CourseAppearance(
            settings.themeMode.value,
            settings.useDynamicColor,
            settings.customLightPrimary,
            settings.customDarkPrimary,
            settings.showNonCurrentWeekCourses
        )
    }
}

internal object PersonalizedCourseFile {
    const val VERSION = 1
    private const val KEY = "personalization"
    private val json = CourseImportExport.json

    fun encode(
        table: CourseImportExport.CourseTableExportModel,
        personalization: CoursePersonalization
    ): String {
        val tableFields = json.encodeToJsonElement(table).jsonObject
        return JsonObject(tableFields + (KEY to json.encodeToJsonElement(personalization))).toString()
    }

    fun decode(text: String): Pair<CourseImportExport.CourseTableImportModel, CoursePersonalization> {
        val document = json.parseToJsonElement(text).jsonObject
        val personalization = json.decodeFromJsonElement<CoursePersonalization>(document.getValue(KEY))
        require(personalization.version == VERSION)
        return json.decodeFromJsonElement<CourseImportExport.CourseTableImportModel>(document) to personalization
    }
}

package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.data.repository.DEFAULT_COURSE_TABLE_NAME
import com.xingheyuzhuan.shiguangschedule.data.repository.defaultTimeSlots
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Only called for the ID generated on this device. Any customization keeps the whole graph. */
internal fun unusedSeedKeys(rows: Map<String, JsonObject>, id: String): Set<String> {
    val ref = JsonPrimitive(id)
    val table = rows["course_tables/$id"] ?: return emptySet()
    val config = rows["course_table_config/$id"] ?: return emptySet()
    val times = rows["time_tables/$id"] ?: return emptySet()
    if (table["name"] != JsonPrimitive(DEFAULT_COURSE_TABLE_NAME) ||
        config["semesterStartDate"] != JsonNull || config["semesterTotalWeeks"] != JsonPrimitive(20) ||
        config["showWeekends"] != JsonPrimitive(0) || config["firstDayOfWeek"] != JsonPrimitive(1) ||
        times["name"] != JsonNull || times["defaultClassDuration"] != JsonPrimitive(45) ||
        times["defaultBreakDuration"] != JsonPrimitive(10) || times["createdAt"] != table["createdAt"]
    ) return emptySet()

    val keys = mutableSetOf("course_tables/$id", "course_table_config/$id", "time_tables/$id")
    for ((key, row) in rows) {
        if (key in keys) continue
        if (row["courseTableId"] == ref || row["targetId"] == ref ||
            row["baseTimeTableId"] == ref || row["targetTimeTableId"] == ref
        ) return emptySet()
        if (row["timeTableId"] != ref) continue
        val slot = defaultTimeSlots.find { row["number"] == JsonPrimitive(it.number) } ?: return emptySet()
        if (row["startTime"] != JsonPrimitive(slot.startTime) || row["endTime"] != JsonPrimitive(slot.endTime) ||
            row["alias"] != JsonNull
        ) return emptySet()
        keys.add(key)
    }
    return keys.takeIf { it.size == defaultTimeSlots.size + 3 }.orEmpty()
}

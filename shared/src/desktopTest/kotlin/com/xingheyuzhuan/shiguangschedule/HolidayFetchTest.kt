package com.xingheyuzhuan.shiguangschedule

import com.xingheyuzhuan.shiguangschedule.data.api.date.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class HolidayFetchTest {
    @Test fun failedSecondYearCannotPublishFirstYear() = runBlocking {
        val original = mapOf(2026 to setOf("2026-10-01"))
        var published = original
        assertFailsWith<IllegalStateException> {
            published = ApiDateImporter.fetchOfficialUpdates(2026) { year ->
                if (year == 2027) error("offline")
                ApiResponse(0, mapOf("01-01" to HolidayInfo("2026-01-01", true)))
            }
        }
        assertEquals(original, published)
    }

    @Test fun explicitYearsIncludePublishedHolidaysAndSkipUnpublishedNextYear() = runBlocking {
        val both = ApiDateImporter.fetchOfficialUpdates(2026) { year ->
            ApiResponse(0, mapOf("01-01" to HolidayInfo("$year-01-01", true)))
        }
        assertEquals(setOf(2026, 2027), both.keys)
        val current = ApiDateImporter.fetchOfficialUpdates(2026) { year ->
            ApiResponse(0, if (year == 2026) mapOf("01-01" to HolidayInfo("2026-01-01", true)) else emptyMap())
        }
        assertEquals(setOf(2026), current.keys)
    }
}

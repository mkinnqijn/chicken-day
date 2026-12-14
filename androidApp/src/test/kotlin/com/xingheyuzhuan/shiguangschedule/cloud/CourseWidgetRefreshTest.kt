package com.xingheyuzhuan.shiguangschedule.cloud

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class CourseWidgetRefreshTest {
    @Test
    fun confirmedCloudSuccessDoesNotRebuildTheWidgetTwice() = runBlocking {
        val result = refreshWidget({ WidgetCloudResult.Synced }) { fail("Already refreshed by cloud sync") }
        assertEquals(WidgetCloudResult.Synced, result)
    }

    @Test
    fun refreshStillWorksLocallyWhenCloudIsUnavailable() = runBlocking {
        var localRefreshes = 0
        assertEquals(WidgetCloudResult.LocalOnly, refreshWidget(null) { localRefreshes++ })
        assertEquals(WidgetCloudResult.LocalOnly, refreshWidget({ WidgetCloudResult.LocalOnly }) { localRefreshes++ })
        assertEquals(2, localRefreshes)
    }

    @Test
    fun localFallbackDoesNotTurnACloudFailureIntoSuccess() = runBlocking {
        var localRefreshes = 0
        assertEquals(WidgetCloudResult.Failed, refreshWidget({ WidgetCloudResult.Failed }) { localRefreshes++ })
        assertEquals(1, localRefreshes)
    }
}

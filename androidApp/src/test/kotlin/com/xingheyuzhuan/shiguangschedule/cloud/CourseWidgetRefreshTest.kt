package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.widget.readWidgetValue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class CourseWidgetRefreshTest {
    @Test
    fun aTimeoutIsNotAnEmptySchedule() = runBlocking {
        assertEquals(null, readWidgetValue<List<String>>(20) { awaitCancellation() })
        assertEquals(emptyList<String>(), readWidgetValue(1_000) { emptyList<String>() })
    }

    @Test
    fun receiptComesAfterLocalRefreshAndSuccessfulRender() = runBlocking {
        val phases = mutableListOf<String>()
        val failed = refreshWidget(null, { phases += "render"; false }) { phases += "local" }
        assertEquals(listOf("local", "render"), phases)
        assertEquals(WidgetCloudResult.Failed, failed)
        assertEquals(WidgetCloudResult.Failed, refreshWidget({ WidgetCloudResult.Synced }, { false }) {
            fail("Cloud cache is ready")
        })
    }

    @Test
    fun confirmedCloudSuccessDoesNotRebuildTheWidgetTwice() = runBlocking {
        val result = refreshWidget({ WidgetCloudResult.Synced }, { true }) { fail("Already refreshed by cloud sync") }
        assertEquals(WidgetCloudResult.Synced, result)
    }

    @Test
    fun refreshStillWorksLocallyWhenCloudIsUnavailable() = runBlocking {
        var localRefreshes = 0
        assertEquals(WidgetCloudResult.LocalOnly, refreshWidget(null, { true }) { localRefreshes++ })
        assertEquals(WidgetCloudResult.LocalOnly, refreshWidget({ WidgetCloudResult.LocalOnly }, { true }) { localRefreshes++ })
        assertEquals(2, localRefreshes)
    }

    @Test
    fun localFallbackDoesNotTurnACloudFailureIntoSuccess() = runBlocking {
        var localRefreshes = 0
        assertEquals(WidgetCloudResult.Failed, refreshWidget({ WidgetCloudResult.Failed }, { true }) { localRefreshes++ })
        assertEquals(1, localRefreshes)
    }
}

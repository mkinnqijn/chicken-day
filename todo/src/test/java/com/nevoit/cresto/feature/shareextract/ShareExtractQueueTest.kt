package com.nevoit.cresto.feature.shareextract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareExtractQueueTest {
    @Test fun secondStartQueuesInsteadOfStoppingTheService() {
        val queue = ShareExtractQueue<String>()
        assertTrue(queue.submit(4, "First"))
        assertEquals("First", queue.poll()) // extraction suspends while networking/reading
        assertFalse(queue.submit(5, "Second"))
        assertFalse(queue.submit(6, "Third"))
        assertEquals("Second", queue.poll())
        assertEquals("Third", queue.poll())
        assertNull(queue.poll())
        assertEquals(6, queue.latestStartId)
        assertTrue(queue.submit(7, "Next session"))
    }
}

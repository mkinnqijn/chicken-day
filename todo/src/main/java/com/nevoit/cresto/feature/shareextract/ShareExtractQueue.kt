package com.nevoit.cresto.feature.shareextract

/** The started service owns this FIFO entirely on its main dispatcher. */
internal class ShareExtractQueue<Request : Any> {
    private val pending = ArrayDeque<Request>()
    private var draining = false
    var latestStartId: Int = 0
        private set

    fun submit(startId: Int, request: Request): Boolean {
        latestStartId = startId
        pending.addLast(request)
        if (draining) return false
        draining = true
        return true
    }

    fun poll(): Request? {
        val request = pending.removeFirstOrNull()
        if (request == null) draining = false
        return request
    }
}

package com.nevoit.cresto.feature.shareextract

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.nevoit.cresto.R
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.todo.isLibraryProtected
import com.nevoit.cresto.feature.recognition.RecognitionEvents
import com.nevoit.cresto.feature.recognition.toRecognitionErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

class ShareExtractService : Service() {
    private data class Request(val text: String, val images: List<Uri>)

    private val todoRepository: TodoRepository by inject()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val queue = ShareExtractQueue<Request>()
    @Volatile
    private var finalizedNotification = false
    private var inForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (isLibraryProtected()) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val request = Request(
            text = intent?.getStringExtra(EXTRA_SHARED_TEXT).orEmpty(),
            images = intent?.let {
                IntentCompat.getParcelableArrayListExtra(it, EXTRA_IMAGE_URIS, Uri::class.java)
            }.orEmpty()
        )
        if (queue.submit(startId, request)) serviceScope.launch { drainQueue() }
        return START_NOT_STICKY
    }

    private suspend fun drainQueue() {
        finalizedNotification = false
        val startNotification = ShareExtractNotifications.buildProgressNotification(this, ShareExtractPhase.Starting)
        runCatching {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            } else 0
            ServiceCompat.startForeground(this, ShareExtractNotifications.NOTIFICATION_ID, startNotification, fgsType)
            inForeground = true
        }.onFailure {
            ShareExtractNotifications.showProgress(this, ShareExtractPhase.Starting)
        }
        val repository = ShareExtractRepository(context = this, todoRepository = todoRepository)
        var completedReview = false
        var lastError: String? = null
        try {
            while (true) {
                val request = queue.poll() ?: break
                try {
                    ShareExtractNotifications.showProgress(this, ShareExtractPhase.Starting)
                    val items = withContext(Dispatchers.IO) {
                        repository.extract(request.text, request.images) { phase ->
                            ShareExtractNotifications.showProgress(this@ShareExtractService, phase)
                        }
                    }
                    // Publish a review only after it has been saved locally. Notification
                    // permission and the currently shown screen never control persistence.
                    RecognitionEvents.stageSharedReview(this, items)
                    completedReview = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    lastError = failure.toRecognitionErrorMessage(getString(R.string.share_extract_failed))
                }
            }

            if (inForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
                inForeground = false
            }
            if (completedReview) {
                if (RecognitionEvents.isMainUiOpen()) {
                    ShareExtractNotifications.cancel(this)
                } else {
                    ShareExtractNotifications.showReadyForReview(this, hadFailure = lastError != null)
                }
            } else {
                lastError?.let { ShareExtractNotifications.showFailure(this, it) }
                    ?: ShareExtractNotifications.cancel(this)
            }
            if (RecognitionEvents.isMainUiOpen()) lastError?.let(RecognitionEvents::emitError)
            finalizedNotification = true
        } finally {
            if (inForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                inForeground = false
            }
            // Do not stop between requests; their temporary URI grants belong to this service.
            stopSelfResult(queue.latestStartId)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (!finalizedNotification && !RecognitionEvents.isMainUiOpen()) {
            ShareExtractNotifications.cancel(this)
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SHARED_TEXT = "com.nevoit.cresto.extra.SHARED_TEXT"
        const val EXTRA_IMAGE_URIS = "com.nevoit.cresto.extra.IMAGE_URIS"
    }
}

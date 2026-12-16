package com.nevoit.cresto.feature.recognition

import android.content.Context
import android.util.AtomicFile
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.utils.EventItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.core.context.GlobalContext
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicBoolean

object RecognitionEvents {
    const val EXTRA_ERROR_MESSAGE = "com.nevoit.cresto.extra.RECOGNITION_ERROR_MESSAGE"

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val errors = _errors.asSharedFlow()

    private val reviewQueue = RecognitionReviewQueue { savedIds ->
        GlobalContext.get().get<TodoRepository>().committedSharedReviews(savedIds)
    }
    val pendingTodos = reviewQueue.pending

    private val mainUiOpen = AtomicBoolean(false)

    fun emitError(message: String) {
        _errors.tryEmit(message)
    }

    fun setMainUiOpen(isOpen: Boolean) {
        mainUiOpen.set(isOpen)
    }

    fun isMainUiOpen(): Boolean = mainUiOpen.get()

    fun emitPendingTodos(items: List<EventItem>, source: AiExtractSource) {
        require(source == AiExtractSource.InApp)
        reviewQueue.addInApp(items)
    }

    suspend fun restoreSharedReviews(context: Context) = reviewQueue.restore(storage(context))

    suspend fun stageSharedReview(context: Context, items: List<EventItem>) =
        reviewQueue.addShare(storage(context), items)

    suspend fun clearPendingTodos(context: Context, id: String) =
        reviewQueue.remove(storage(context), id)

    suspend fun confirmPendingTodos(
        context: Context,
        id: String,
        saveReviewedTodos: suspend (sharedReviewId: String?) -> Unit
    ) = reviewQueue.confirm(storage(context), id, saveReviewedTodos)

    private fun storage(context: Context): SharedReviewStorage =
        FileSharedReviewStorage(File(context.noBackupFilesDir, "shared-todo-review-v1.json"))
}

/** Only recognized candidates are retained, in app-private storage excluded from backups. */
internal class FileSharedReviewStorage(path: File) : SharedReviewStorage {
    private val file = AtomicFile(path)
    // Encode the IDs as well as the items; each review is acknowledged independently.
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    override suspend fun read(): List<PendingAiTodos>? = withContext(Dispatchers.IO) {
        try {
            json.decodeFromString<List<PendingAiTodos>>(file.readFully().decodeToString())
        } catch (failure: FileNotFoundException) {
            if (file.baseFile.exists()) throw failure
            null
        }
    }

    override suspend fun write(batches: List<PendingAiTodos>) = withContext(Dispatchers.IO) {
        val output = file.startWrite()
        try {
            output.write(json.encodeToString(batches).encodeToByteArray())
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }
}

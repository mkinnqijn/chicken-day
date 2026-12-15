package com.xingheyuzhuan.shiguangschedule.windows

import com.xingheyuzhuan.shiguangschedule.cloud.DesktopTodoStore
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ReminderLoadingTest {
    @Test fun doNotReplaceTheSystemQueueUntilAllInputsAreReady() = runBlocking {
        val root = Files.createTempDirectory("reminder-load-test")
        try {
            DesktopTodoStore(root.resolve("test.sqlite").toString()).use { store ->
                val settings = AppSettingsModel()
                assertNull(Reminders.whenLoaded(store.snapshot.value, emptyList(), settings))
                store.refresh()
                val loaded = store.snapshot.value
                assertNull(Reminders.whenLoaded(loaded, null, settings))
                assertNull(Reminders.whenLoaded(loaded, emptyList(), null))
                assertEquals(emptyList<Reminder>(), Reminders.whenLoaded(loaded, emptyList(), settings))
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}

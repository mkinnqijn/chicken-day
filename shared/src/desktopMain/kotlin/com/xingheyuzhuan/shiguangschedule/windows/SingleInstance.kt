package com.xingheyuzhuan.shiguangschedule.windows

import java.nio.file.*
import java.nio.channels.FileChannel
import java.awt.EventQueue
import java.util.UUID
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import kotlin.concurrent.thread
import kotlin.io.path.readText

internal class SingleInstance private constructor(private val channel: FileChannel, private val inbox: Path) : AutoCloseable {
    private val events = inbox.fileSystem.newWatchService()
    private var watcher: Thread? = null

    fun listen(accept: (String) -> Unit) {
        inbox.register(events, ENTRY_CREATE)
        watcher = thread(isDaemon = true, name = "ChickenDay activation") {
            try {
                while (true) {
                    Files.newDirectoryStream(inbox, "*.cmd").use { files ->
                        files.sorted().forEach { file ->
                            try {
                                val command = file.readText()
                                Files.deleteIfExists(file)
                                EventQueue.invokeLater { accept(command) }
                            } catch (_: java.io.IOException) {
                                // Ignore transient locks or files deleted concurrently.
                            }
                        }
                    }
                    val key = events.take()
                    key.pollEvents()
                    if (!key.reset()) break
                }
            } catch (_: ClosedWatchServiceException) {
                // Closing the window group releases the blocking watcher.
            }
        }
    }

    override fun close() {
        events.close()
        channel.close()
        watcher?.join()
    }
    companion object {
        fun acquire(command: String): SingleInstance? {
            val inbox = Files.createDirectories(dataRoot.resolve("activation"))
            val channel = FileChannel.open(dataRoot.resolve("instance.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE)
            if (channel.tryLock() != null) {
                runCatching {
                    Files.newDirectoryStream(inbox, "*.cmd").use { files ->
                        files.forEach { runCatching { Files.deleteIfExists(it) } }
                    }
                }
                return SingleInstance(channel,inbox)
            }
            channel.close()
            atomicWrite(inbox.resolve(UUID.randomUUID().toString()+".cmd")) { Files.writeString(it,command) }
            return null
        }
    }
}

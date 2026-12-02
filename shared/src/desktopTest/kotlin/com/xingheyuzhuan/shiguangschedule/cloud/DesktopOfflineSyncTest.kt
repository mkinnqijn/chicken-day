package com.xingheyuzhuan.shiguangschedule.cloud

import java.nio.file.Files
import java.io.IOException
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okio.Path.Companion.toOkioPath
import okio.SYSTEM
import okio.FileSystem
import kotlin.test.*

class DesktopOfflineSyncTest {
    @Test fun retryConflictAndDeleteAcrossTwoWindowsLibraries() = runBlocking {
        val dir=Files.createTempDirectory("day-sync")
        try {
            Device(dir.resolve("a")).use { a -> Device(dir.resolve("b")).use { b ->
                val server=Ledger()
                val id=a.todos.save(null,DesktopTodoDraft("跨设备","2026-12-02",notes="初稿"))
                server.loseNextAck=true
                assertFailsWith<IOException> { a.engine.sync(server) }
                val committed=server.changes.size
                a.engine.sync(server)
                assertEquals(committed,server.changes.size)
                b.engine.sync(server)
                val mirror=b.todos.snapshot.value.todos.single()
                a.todos.save(id,mirror.draft.copy(notes="甲"))
                b.todos.save(mirror.id,mirror.draft.copy(notes="乙"))
                a.engine.sync(server);b.engine.sync(server);a.engine.sync(server)
                assertEquals(a.snapshot(),b.snapshot())
                assertTrue(server.changes.any {it.conflict!=null})
                b.todos.delete(mirror.id,false)
                b.todos.delete(mirror.id,true)
                b.engine.sync(server);a.engine.sync(server)
                assertTrue(a.todos.snapshot.value.todos.isEmpty())
                assertTrue(server.changes.any {it.body==null})
                assertEquals(1,a.backups)
            } }
        } finally {dir.toFile().deleteRecursively()}
        Unit
    }
    private class Device(val root:Path):LocalSyncStore,AutoCloseable {
        init {Files.createDirectories(root)}
        val todos=DesktopTodoStore(root.resolve("agenda.db").toString())
        private val store=SqlSyncStore.todos(todos)
        val engine=SyncEngine(FileSyncCheckpoint(FileSystem.SYSTEM,root.resolve("checkpoint.json").toOkioPath()),this)
        var backups=0
        override suspend fun snapshot()=store.snapshot()
        override suspend fun backupBeforeFirstMerge() {todos.backupTo(root.resolve("before.sqlite").toString());backups++}
        override suspend fun refreshAfterMerge()=todos.refresh()
        override suspend fun apply(expected:Map<String,JsonObject>,changes:Map<String,JsonObject?>)=store.apply(expected,changes)
        override fun close()=todos.close()
    }
    private class Ledger:CloudTransport {
        val changes=mutableListOf<CloudChange>()
        val receipts=mutableSetOf<Pair<String,String>>()
        var loseNextAck=false
        override suspend fun pull(after:Long,limit:Int)=changes.filter{it.cursor>after}.take(limit)
        override suspend fun push(deviceId:String,batch:CloudBatch):Boolean {
            if(deviceId to batch.id in receipts)return true
            if(batch.changes.any { m-> (changes.lastOrNull{it.id==m.id && it.kind==m.kind}?.version ?: 0L)!=m.baseVersion })return false
            batch.changes.forEach { m->changes+=CloudChange(changes.size+1L,m.kind,m.id,m.baseVersion+1,m.body,m.conflict) }
            receipts+=deviceId to batch.id
            if(loseNextAck){loseNextAck=false;throw IOException("lost response")}
            return true
        }
    }
}

package com.xingheyuzhuan.shiguangschedule.cloud

import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonPrimitive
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
    private fun pair(block: suspend (Device, Device, Ledger) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("agenda-sync-regression")
        try {
            Device(dir.resolve("a")).use { a -> Device(dir.resolve("b")).use { b -> block(a, b, Ledger()) } }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private val firstDay = LocalDate.parse("2026-12-15")
    private val daily = DesktopTodoDraft("练习", firstDay.toString(),
        rule = AgendaRecurrence(AgendaFrequency.Daily, firstDay))

    @Test fun offlineGeneratedChildrenConvergeWithoutCollapsingRepeatedLabels() = pair { a, b, server ->
        val labels = listOf("复习", "复习", "写作业")
        val root = a.todos.save(null, daily, mapOf(null to labels))
        a.engine.sync(server)
        b.engine.sync(server)
        val mirror = b.todos.snapshot.value.todos.single().id
        a.todos.complete(root, true)
        b.todos.complete(mirror, true)
        a.engine.sync(server)
        b.engine.sync(server)
        a.engine.sync(server)
        assertEquals(a.snapshot(), b.snapshot())
        for (device in listOf(a, b)) {
            val next = device.todos.snapshot.value.todos.single { !it.completed }
            assertEquals(labels.sorted(), next.children.map { it.description }.sorted())
        }
    }

    @Test fun shiftedTenOccurrenceSeriesDoesNotStealALiveIdOrExhaustSyncRetries() = pair { a, b, server ->
        a.todos.save(null, daily, mapOf(null to listOf("p1")))
        repeat(9) { a.todos.complete(a.todos.snapshot.value.todos.single { !it.completed }.id, true) }
        a.engine.sync(server)
        b.engine.sync(server)
        val before = a.snapshot().filterKeys { it.startsWith("todo_items/") }.keys
        val last = a.todos.snapshot.value.todos.single { !it.completed }
        a.todos.save(last.id, last.draft.copy(dueDate = "2026-12-23"), repeatScope = DesktopRepeatScope.EntireSeries)
        a.engine.sync(server)
        b.engine.sync(server)
        a.todos.complete(last.id, true)
        a.engine.sync(server)
        b.engine.sync(server)
        assertEquals(a.snapshot(), b.snapshot())
        val items = a.snapshot().filterKeys { it.startsWith("todo_items/") }
        assertEquals(11, items.size)
        assertTrue(items.keys.containsAll(before))
        assertEquals(11, items.values.map { it["occurrenceDate"] }.distinct().size)
        assertTrue(server.changes.filter { it.kind == "todo_items" }.all { it.body?.get("id") == JsonPrimitive(it.id) })
        assertTrue(b.todos.snapshot.value.todos.all { it.children.single().description == "p1" })
    }

    @Test fun trashRetainsTheRuleButDoesNotMaterializeUntilExplicitRestore() = pair { a, b, server ->
        val weekly = daily.copy(rule = AgendaRecurrence(AgendaFrequency.Weekly, firstDay))
        val id = a.todos.save(null, weekly)
        a.engine.sync(server)
        b.engine.sync(server)
        a.todos.deleteSeries(id)
        a.engine.sync(server)
        b.engine.sync(server)
        val next = LocalDate.parse("2026-12-22")
        assertFalse(b.todos.prepareCalendar(next))
        assertTrue(b.todos.snapshot.value.visibleTodos().isEmpty())
        val copy = b.todos.snapshot.value.todos.single()
        b.todos.restore(copy.id)
        assertEquals(weekly.rule, b.todos.snapshot.value.todos.single().rule)
        assertTrue(b.todos.prepareCalendar(next))
        assertEquals(2, b.todos.snapshot.value.visibleTodos().size)
        b.todos.deleteSeries(copy.id)
        b.todos.delete(copy.id, true)
        assertTrue(b.snapshot().keys.any { it.startsWith("repeat_rules/") })
        b.todos.delete(b.todos.snapshot.value.todos.single().id, true)
        assertFalse(b.snapshot().keys.any { it.startsWith("repeat_rules/") })
    }

    private suspend fun reconcile(first: Device, second: Device, server: Ledger) {
        first.engine.sync(server)
        second.engine.sync(server)
        first.engine.sync(server)
        assertEquals(first.snapshot(), second.snapshot())
    }

    @Test fun trashingAnEntireSeriesAlsoTrashesOfflineGeneratedOccurrencesInEitherSyncOrder() {
        for (deleteFirst in listOf(true, false)) pair { a, b, server ->
            val id = a.todos.save(null, daily, mapOf(null to listOf("复习")))
            reconcile(a, b, server)
            a.todos.deleteSeries(id)
            b.todos.complete(b.todos.snapshot.value.todos.single().id, true)
            if (deleteFirst) reconcile(a, b, server) else reconcile(b, a, server)
            assertTrue(a.todos.snapshot.value.visibleTodos().isEmpty())
            val rows = a.todos.snapshot.value.todos
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.deleted && it.rule == daily.rule })
            // Explicitly restoring the newly generated row is still allowed.
            a.todos.restore(rows.single { !it.completed }.id)
            reconcile(a, b, server)
            assertEquals("2026-12-16", b.todos.snapshot.value.visibleTodos().single().dueDate)
        }
    }

    @Test fun deletingAnOlderOccurrenceAfterCompletionDoesNotTrashItsKnownSuccessor() = pair { a, b, server ->
        val id = a.todos.save(null, daily)
        reconcile(a, b, server)
        a.todos.complete(id, true)
        a.todos.delete(id, false)
        reconcile(a, b, server)
        assertEquals("2026-12-16", b.todos.snapshot.value.visibleTodos().single().dueDate)
    }

    @Test fun offlineEditsSurviveAutomaticUndoButNotAnExplicitPurge() {
        for (undoFirst in listOf(true, false)) pair { a, b, server ->
            val id = a.todos.save(null, daily, mapOf(null to listOf("复习")))
            a.todos.complete(id, true)
            reconcile(a, b, server)
            val next = b.todos.snapshot.value.todos.single { !it.completed }
            a.todos.complete(id, false)
            b.todos.setPinned(next.id, true)
            if (undoFirst) reconcile(a, b, server) else reconcile(b, a, server)
            // Only the earliest open daily occurrence is visible until it is completed.
            val kept = a.todos.snapshot.value.todos.single { it.draft.pinned && !it.deleted }
            assertEquals("复习", kept.children.single().description)
            assertFalse(a.todos.snapshot.value.todos.first { it.id == id }.completed)
            a.todos.complete(id, true)
            reconcile(a, b, server)
            assertEquals(kept.id, a.todos.snapshot.value.visibleTodos().single { !it.completed }.id)
            a.todos.delete(kept.id, false)
            a.todos.delete(kept.id, true)
            b.todos.flagSelected(listOf(next.id), 3)
            reconcile(a, b, server)
            assertEquals(1, b.todos.snapshot.value.todos.size)
        }
    }

    @Test fun localEditsSurviveUndoAndRestoringOneItemSkipsDeletedSlots() = pair { a, _, _ ->
        for (usePin in listOf(true, false)) {
            val id = a.todos.save(null, daily)
            a.todos.complete(id, true)
            val next = a.todos.snapshot.value.todos.single { !it.completed && !it.deleted }
            if (usePin) a.todos.setPinned(next.id, true) else a.todos.flagSelected(listOf(next.id), 3)
            a.todos.complete(id, false)
            assertTrue(a.todos.snapshot.value.todos.any { it.id == next.id })
            a.todos.deleteSeries(id)
            a.todos.restore(id)
            a.todos.complete(id, true)
            val after = a.todos.snapshot.value.visibleTodos().single { !it.completed }
            assertEquals("2026-12-17", after.dueDate)
            assertTrue(a.todos.snapshot.value.todos.single { it.id == next.id }.deleted)
            a.todos.deleteSeries(id)
        }
    }

    @Test fun aMissingOrOversizedWallpaperDoesNotDeleteCloudDataOrBlockTodoUploads() = pair { a, _, server ->
        val path = a.root.resolve("wallpaper.jpg")
        val files = CloudWallpaperFiles(FileSystem.SYSTEM, a.root.resolve("cache").toOkioPath(), a.root.toOkioPath())
        var selected = path.toString()
        val key = "wallpaper/" + syncUuid("wallpaper", "course")
        val local = object : LocalSyncStore by a {
            override suspend fun snapshotForSync(): LocalSyncSnapshot {
                val records = a.snapshot().toMutableMap()
                val hash = files.capture(selected)
                if (hash != null) records[key] = JsonObject(mapOf("sha256" to JsonPrimitive(hash)))
                return LocalSyncSnapshot(records, if (selected.isNotBlank() && hash == null) setOf(key) else emptySet())
            }
        }
        val engine = SyncEngine(FileSyncCheckpoint(FileSystem.SYSTEM, a.root.resolve("wp.json").toOkioPath()), local)
        Files.write(path, byteArrayOf(1, 2, 3))
        engine.sync(server)
        Files.delete(path)
        a.todos.save(null, DesktopTodoDraft("图片不存在"))
        engine.sync(server)
        java.io.RandomAccessFile(path.toFile(), "rw").use { it.setLength(MAX_WALLPAPER_BYTES + 1L) }
        a.todos.save(null, DesktopTodoDraft("图片过大"))
        engine.sync(server)
        assertEquals(2, server.changes.count { it.kind == "todo_items" })
        assertNotNull(server.changes.single { it.kind == "wallpaper" }.body)
        selected = ""
        engine.sync(server)
        assertNull(server.changes.last { it.kind == "wallpaper" }.body)
    }

    @Test fun deletedBindingTargetsFallBackButLateBatchesAreOnlyDeferred() {
        for ((type, kind) in listOf("SINGLE" to "time_tables", "COMBO" to "time_table_combos")) {
            val key = "course_time_bindings/t"
            val binding = JsonObject(mapOf("courseTableId" to JsonPrimitive("t"),
                "targetType" to JsonPrimitive(type), "targetId" to JsonPrimitive("other")))
            fun rows() = mutableMapOf("course_tables/t" to JsonObject(emptyMap()), key to binding)
            val delayed = rows()
            assertEquals(setOf(key), normalizeRelations(delayed, mutableMapOf(), emptySet()))
            assertFalse(key in delayed)
            val removed = rows()
            assertTrue(normalizeRelations(removed, mutableMapOf(), setOf("$kind/other")).isEmpty())
            assertFalse(key in removed)
            val restored = rows().apply { put("$kind/other", JsonObject(emptyMap())) }
            assertTrue(normalizeRelations(restored, mutableMapOf(), emptySet()).isEmpty())
            assertEquals(binding, restored[key])
        }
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

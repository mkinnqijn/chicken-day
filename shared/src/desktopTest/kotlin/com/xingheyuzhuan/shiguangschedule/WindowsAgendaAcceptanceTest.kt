package com.xingheyuzhuan.shiguangschedule

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaFrequency
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaRecurrence
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaBackupReview
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaCalendarExporter
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaEditor
import com.xingheyuzhuan.shiguangschedule.agenda.DesktopAgendaScreen
import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import com.xingheyuzhuan.shiguangschedule.data.model.StartScreen
import com.xingheyuzhuan.shiguangschedule.ui.theme.ShiguangScheduleTheme
import com.xingheyuzhuan.shiguangschedule.ui.theme.desktopChickenDayColors
import com.xingheyuzhuan.shiguangschedule.windows.Reminders
import com.xingheyuzhuan.shiguangschedule.windows.WidgetView
import com.xingheyuzhuan.shiguangschedule.windows.widgetSectionTitle
import com.xingheyuzhuan.shiguangschedule.windows.WindowsPrefs
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.test.*
import kotlinx.serialization.json.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.xingheyuzhuan.shiguangschedule.agenda.AgendaEditorState
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

@OptIn(ExperimentalTestApi::class)
class WindowsAgendaAcceptanceTest {
    private fun temporaryStore() = DesktopTodoStore(Files.createTempDirectory("chicken-win-agenda").resolve("todos.sqlite").toString())

    private fun ComposeUiTest.capture(name: String, dialogTitle: String? = null) {
        val root = dialogTitle?.let { onNode(isRoot() and hasAnyDescendant(hasText(it))) }
            ?: onAllNodes(isRoot()).onFirst()
        val dir = Files.createDirectories(Path.of("build", "reports", "windows-screens"))
        Image.makeFromBitmap(root.captureToImage().asSkiaBitmap()).use { image ->
            requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { Files.write(dir.resolve("$name.png"), it.bytes) }
        }
    }

    @Test fun desktopRoutesUseTheAndroidPageOrder() {
        assertEquals(listOf("日程", "课程表", "总览", "设置"), windowsTabs.values.toList())
        val destinations = listOf(Destination.TodaySchedule, Destination.CourseSchedule, Destination.DayPlan, Destination.Settings)
        assertEquals(destinations, windowsTabs.keys.toList())
        assertEquals(destinations, listOf(Key.One, Key.Two, Key.Three, Key.Four).map(::windowsTabForKey))
        assertEquals(Destination.TodaySchedule, windowsStartupPage(null))
        assertEquals(Destination.CourseSchedule, windowsStartupPage(StartScreen.COURSE_SCHEDULE.value))
        assertEquals(Destination.TodaySchedule, windowsRowDestination("t-2"))
        assertEquals(Destination.AddEditCourse("test-course"), windowsRowDestination("c-test-course"))
    }

    @Test fun editorPickersChooseScopeAndPlanWindowsReminders() {
        val store = temporaryStore()
        val base = kotlinx.datetime.LocalDate.parse("2027-01-15")
        val repeat = AgendaRecurrence(AgendaFrequency.Daily, base)
        val id = runBlocking { store.save(null, DesktopTodoDraft("CI 系列", base.toString(), rule = repeat)) }
        val original = store.snapshot.value.todos.single()
        var result: Pair<DesktopTodoDraft, DesktopRepeatScope>? = null
        runSkikoComposeUiTest(size = Size(500f, 450f)) {
            setContent {
                ShiguangScheduleTheme(desktopChickenDayColors(false, 0xffff8a30L), false) {
                    DesktopAgendaEditor(original, original.draft, emptyList(), base,
                        onDismiss = {}, onSendCalendar = null, onCompleteChild = { _, _ -> }, onExtractText = {},
                        onExtractImage = {}, onSave = { draft, _, scope -> result = draft to scope })
                }
            }
            onNodeWithText("日期  2027-01-15").performClick()
            onNodeWithContentDescription("2027-01-18").performClick()
            onNodeWithText("确定").performClick()
            onNodeWithText("日期  2027-01-18").assertExists()
            onNodeWithText("开始时间").performClick()
            onNodeWithText("确定").performClick()
            onNodeWithText("开始时间  09:00").assertExists()
            val dueReminder = onNodeWithTag("agenda-due-reminder")
            dueReminder.performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            dueReminder.assertIsSelected()
            onNodeWithTag("agenda-editor-form").performMouseInput { moveTo(center); scroll(700f) }
            onNodeWithText("强提醒").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithText("强提醒").assertIsSelected()
            onNodeWithText("持续提醒").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            onNodeWithText("持续提醒").assertIsSelected()
            capture("windows-reminder-editor", "待办详情")
            onNodeWithTag("agenda-editor-title").performScrollTo().performClick()
            onNodeWithTag("agenda-editor-title").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
            onNodeWithText("只改这次").performClick()
        }
        val (draft, scope) = requireNotNull(result)
        assertEquals(DesktopRepeatScope.OnlyThis, scope)
        runBlocking { store.save(id, draft, repeatScope = scope) }
        val row = store.snapshot.value.todos.single { it.id == id }
        val untouched = store.snapshot.value.todos.single { it.id != id }
        assertEquals("2027-01-16", untouched.dueDate)
        assertEquals(base.toString(), row.occurrenceDate)
        assertEquals("2027-01-18", row.dueDate)
        assertEquals("09:00", row.startTime)
        assertEquals(true, row.draft.reminder?.strong)
        assertEquals(true, row.draft.reminder?.persistent)
        val plan = Reminders.wanted(listOf(row), emptyList(), AppSettingsModel(),
            Instant.parse("2027-01-18T00:00:00Z"), ZoneOffset.UTC).single()
        val toast = plan.payload().getValue("xml").toString()
        assertContains(toast, "reminder")
        assertContains(toast, "ms-winsoundevent:Notification.Reminder")
        assertContains(toast, "snooze/todo/$id")
        assertContains(toast, "complete/todo/$id")
        runBlocking { store.save(id, draft.copy(rule = null), repeatScope = scope) }
        assertNull(store.snapshot.value.todos.single { it.id == id }.rule)
        assertEquals(repeat, store.snapshot.value.todos.single { it.id != id }.rule)
        val imported = temporaryStore()
        runBlocking { DesktopAgendaBackup(imported).restore(DesktopAgendaBackup(store).export()) }
        assertEquals(1, imported.snapshot.value.todos.map { it.seriesId }.distinct().size)
        assertEquals(base.toString(), imported.snapshot.value.todos.single { it.rule == null }.occurrenceDate)
        runBlocking {
            val other = store.snapshot.value.todos.single { it.id != id }
            store.save(other.id, other.draft.copy(title = "改整个系列"), repeatScope = DesktopRepeatScope.EntireSeries)
        }
        assertEquals("CI 系列", store.snapshot.value.todos.single { it.id == id }.title)
    }

    @Test fun rangeRemindersUseTheDeadlineWithoutMovingTheStartReminder() {
        fun reminder(config: DesktopAgendaReminder, end: String? = "2026-12-07"): Instant? {
            val draft = DesktopTodoDraft("CI 提醒", "2026-12-05", endDate = end, startTime = "08:30",
                reminder = config)
            val row = DesktopTodo(1, draft, false, "", null, false, null, emptyList(), null, null, null)
            return Reminders.todoTime(row, ZoneOffset.UTC)
        }
        val due = DesktopAgendaReminder("BeforeDueDate", dayOffset = 0, time = "09:00")
        assertEquals(Instant.parse("2026-12-07T09:00:00Z"), reminder(due))
        assertEquals(Instant.parse("2026-12-07T08:00:00Z"), reminder(due.copy(time = null, dayOffset = null)))
        assertEquals(Instant.parse("2026-12-06T09:00:00Z"), reminder(due.copy(dayOffset = 1)))
        assertEquals(Instant.parse("2026-12-05T09:00:00Z"), reminder(due, end = null))
        assertEquals(Instant.parse("2026-12-05T08:20:00Z"),
            reminder(DesktopAgendaReminder("BeforeStart", offsetMinutes = 10)))
    }

    @Test fun calendarFileIsAvailableWithoutAnAssociatedCalendarApplication() {
        val dir = Files.createTempDirectory("chicken-ics-acceptance")
        val exporter = DesktopAgendaCalendarExporter(dir) { throw UnsupportedOperationException("No ICS handler") }
        val row = DesktopTodo(1, DesktopTodoDraft("跨日", "2026-12-05", "2026-12-07",
            startTime = "08:30", location = "CI 教室"), false, "", null, false, null, emptyList(), null, null, null)
        try {
            val export = assertNotNull(exporter.send(listOf(row)))
            assertEquals(1, export.count)
            assertFalse(export.opened)
            val file = Files.readString(export.file)
            assertContains(file, "DTSTART:20261205T083000")
            assertContains(file, "DTEND:20261207T083000")
            assertContains(file, "LOCATION:CI 教室")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun duplicateSeriesMatchTheirOwnOccurrencesAndSubtasks() = runBlocking {
        val source = temporaryStore()
        val target = temporaryStore()
        val day = kotlinx.datetime.LocalDate.parse("2026-12-01")
        val draft = DesktopTodoDraft("同一标题", day.toString(), rule = AgendaRecurrence(AgendaFrequency.Daily, day))
        val roots = listOf("甲步骤", "乙步骤").map { child ->
            source.save(null, draft, mapOf(null to listOf(child))).also { source.complete(it, true) }
        }.toSet()
        source.transaction { it.execute("UPDATE todo_items SET creationDateTime='2026-12-01T12:00:00'") }
        val original = DesktopAgendaBackup(source).export()
        val json = syncJson.parseToJsonElement(original.decodeToString()).jsonObject
        val partial = JsonObject(json + mapOf(
            "todos" to JsonArray((json.getValue("todos") as JsonArray).filter {
                it.jsonObject.getValue("id").jsonPrimitive.long in roots
            }.reversed()),
            "subTodos" to JsonArray((json.getValue("subTodos") as JsonArray).filter {
                it.jsonObject.getValue("parentId").jsonPrimitive.long in roots
            })
        )).toString().encodeToByteArray()
        val backup = DesktopAgendaBackup(target)
        assertEquals(0, backup.preview(original).duplicates)
        assertEquals(2, backup.restore(partial))
        val beforePreview = SqlSyncStore.todos(target).snapshot()
        val preview = backup.preview(original)
        assertEquals(4, preview.total)
        assertEquals(4, preview.children)
        assertEquals(2, preview.duplicates)
        assertEquals(beforePreview, SqlSyncStore.todos(target).snapshot())
        assertEquals(2, backup.restore(original))
        assertEquals(4, backup.preview(original).duplicates)
        assertEquals(0, backup.restore(original))
        val byChild = target.snapshot.value.todos.groupBy { it.children.single().description }
        assertEquals(setOf("甲步骤", "乙步骤"), byChild.keys)
        assertEquals(2, byChild.values.map { group -> group.map { it.seriesId }.distinct().single() }.toSet().size)
        for (group in byChild.values) {
            val root = group.single(DesktopTodo::completed)
            val next = group.single { !it.completed }
            assertEquals("2026-12-02", next.occurrenceDate)
            assertEquals(root.ruleId, next.ruleId)
            assertEquals(root.id, target.transaction {
                it.query("SELECT generatedFromTodoId FROM todo_items WHERE id=?", listOf(next.id))
                    .single().getValue("generatedFromTodoId")
            })
        }
        target.transaction { it.execute("UPDATE todo_items SET title='edited locally'") }
        assertEquals(4, backup.preview(original).duplicates)
        assertEquals(0, backup.restore(original))
        assertEquals(4, backup.restore(original, skipDuplicates = false))
        assertEquals(4, target.snapshot.value.todos.map { it.seriesId }.toSet().size)
        source.close()
        target.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun failedEditorSaveRetainsDraftAndAllowsOneRetry() = runTest {
        val editor = AgendaEditorState<DesktopTodoDraft>()
        val draft = DesktopTodoDraft("unsaved title", notes = "unsaved notes", groupId = 73)
        editor.request = draft
        val release = CompletableDeferred<Unit>()
        var attempts = 0
        var errors = 0
        editor.save(this, draft, { errors++ }) {
            attempts++
            release.await()
            error("Missing group")
        }
        editor.save(this, draft, { errors++ }) { attempts++ }
        runCurrent()
        assertTrue(editor.saving)
        release.complete(Unit)
        runCurrent()
        assertSame(draft, editor.request)
        assertTrue(editor.failed)
        assertFalse(editor.saving)
        assertEquals(1, errors)
        assertEquals(1, attempts)
        editor.save(this, draft, { errors++ }) { committed -> attempts++; committed() }
        runCurrent()
        assertNull(editor.request)
        assertFalse(editor.failed)
        assertEquals(2, attempts)
        editor.save(this, draft, { errors++ }) { attempts++ }
        runCurrent()
        assertEquals(2, attempts)
    }

    @Test fun widgetUsesAppLanguageForTodayAndDateLabels() {
        val english = com.xingheyuzhuan.shiguangschedule.windows.widgetLocale("en")
        val traditional = com.xingheyuzhuan.shiguangschedule.windows.widgetLocale("zh-TW")
        assertEquals("Today 12/6", com.xingheyuzhuan.shiguangschedule.windows.widgetSectionTitle("今天 12/6", english))
        assertEquals("今天 12/6", com.xingheyuzhuan.shiguangschedule.windows.widgetSectionTitle("今天 12/6", traditional))
    }

    @Test fun expiredRealtimeTokenRetriesAfterFailedConnection() = runBlocking {
        val loopback = java.net.InetAddress.getByName("127.0.0.1")
        java.net.ServerSocket(0, 10, loopback).use { listener ->
            listener.soTimeout = 20_000
            val api = SupabaseApi(SupabaseConfig("https://127.0.0.1:${listener.localPort}", "sb_publishable_test"))
            val session = CloudSession("expired", "test-refresh", 0, CloudUser("test-user"))
            val account = CloudAccount(api, object : CloudSessionVault {
                override suspend fun read() = session
                override suspend fun write(session: CloudSession?) = error("Unexpected session change")
            }, object : LocalAccountBinding {
                override suspend fun bind(userId: String) = true
            })
            account.restore()
            val watch = launch(Dispatchers.IO) { watchCloudRealtime(account, api, session.user.id) {} }
            try {
                val times = List(3) {
                    listener.accept().use { connection ->
                        connection.soTimeout = 4000
                        assertEquals(22, connection.getInputStream().read()) // TLS handshake record
                        System.nanoTime()
                    }
                }
                val intervals = times.zipWithNext { a, b -> (b - a) / 1_000_000 }
                println("Expired token, failed TLS connections, intervals in ms: $intervals")
                assertTrue(intervals[0] >= 2900)
                assertTrue(intervals[1] >= 5900)
            } finally {
                watch.cancelAndJoin()
            }
        }
    }

    @Test fun duplicateGroupNamesGetTheNextAvailableSuffix() = runBlocking {
        val store = temporaryStore()
        store.saveGroup(null, "项目")
        store.saveGroup(null, " 项目 ")
        store.saveGroup(null, "项目")
        val groups = store.snapshot.value.groups
        assertEquals(listOf("项目", "项目 (1)", "项目 (2)"), groups.map { it.name })
        store.saveGroup(groups.last().id, "项目")
        assertEquals(groups, store.snapshot.value.groups)
        store.saveGroup(groups.first().id, groups.first().name)
        assertEquals(groups, store.snapshot.value.groups)
        assertFails { store.saveGroup(null, "  ") }
        store.close()
    }

    @Test fun duplicateNamesCanBeSubmittedInGroupDialog() {
        initKoin()
        val store = temporaryStore()
        val cloud = DesktopCloudSync(store)
        runBlocking { store.saveGroup(null, "Work"); store.saveGroup(null, "Life") }
        runComposeUiTest {
            setContent {
                ShiguangScheduleTheme(desktopChickenDayColors(false, 0xffff8a30L), false) {
                    DesktopAgendaScreen(cloud, {})
                }
            }
            onNodeWithContentDescription("待办分组").performClick()
            onNodeWithContentDescription("新建分组").performClick()
            onNodeWithText("保存").assertIsNotEnabled()
            onNode(hasSetTextAction()).performTextReplacement("Work")
            onNodeWithText("保存").assertIsEnabled().performClick()
            waitUntil { store.snapshot.value.groups.any { it.name == "Work (1)" } }
            onNodeWithContentDescription("管理 Life").performClick()
            onNodeWithText("重命名").performClick()
            onNode(hasSetTextAction()).performTextReplacement("Work")
            onNodeWithText("保存").assertIsEnabled().performClick()
            waitUntil { store.snapshot.value.groups.any { it.name == "Work (2)" } }
            onNodeWithContentDescription("管理 Work (2)").performClick()
            onNodeWithText("重命名").performClick()
            onNodeWithText("保存").assertIsEnabled().performClick()
            waitForIdle()
            assertEquals(listOf("Work", "Work (2)", "Work (1)"), store.snapshot.value.groups.map { it.name })
        }
    }

    @Test fun groupHandleReordersWithMouse() {
        initKoin()
        val store = temporaryStore()
        val cloud = DesktopCloudSync(store)
        runBlocking { store.saveGroup(null, "CI 第一组"); store.saveGroup(null, "CI 第二组") }
        runComposeUiTest {
            setContent {
                ShiguangScheduleTheme(desktopChickenDayColors(false, 0xffff8a30L), false) {
                    DesktopAgendaScreen(cloud, {})
                }
            }
            onNodeWithContentDescription("待办分组").performClick()
            val first = onNodeWithContentDescription("拖动排序 CI 第一组", substring = true)
            val second = onNodeWithContentDescription("拖动排序 CI 第二组", substring = true)
            first.assertExists()
            val delta = second.fetchSemanticsNode().boundsInRoot.center.y - first.fetchSemanticsNode().boundsInRoot.center.y
            first.performMouseInput {
                moveTo(center)
                press()
                moveBy(Offset(0f, delta / 2))
                moveBy(Offset(0f, delta / 2))
                release()
            }
            waitUntil { store.snapshot.value.groups.first().name == "CI 第二组" }
            capture("windows-group-drag", "待办分组")
            first.performSemanticsAction(SemanticsActions.RequestFocus)
            first.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            waitUntil { store.snapshot.value.groups.first().name == "CI 第一组" }
        }
    }

    @Test fun backupPreviewCanCancelOrImportDuplicates() {
        initKoin()
        val store = temporaryStore()
        val cloud = DesktopCloudSync(store)
        val bytes = """{"schemaVersion":1,"todos":[{"id":1,"title":"CI 旧版待办","creationDateTime":"2026-01-01T12:00:00"}],"subTodos":[{"id":2,"parentId":1,"description":"CI 子待办","isCompleted":true}]}""".encodeToByteArray()
        assertEquals(1, runBlocking { cloud.agendaBackup.restore(bytes) })
        val before = runBlocking { SqlSyncStore.todos(store).snapshot() }
        assertEquals(1, runBlocking { cloud.agendaBackup.preview(bytes) }.duplicates)
        var show by mutableStateOf(false)
        var message: String? = null
        runComposeUiTest {
            setContent {
                ShiguangScheduleTheme(desktopChickenDayColors(false, 0xffff8a30L), false) {
                    Box(Modifier.fillMaxSize()) {
                        TextButton({ show = true }) { Text("选择备份") }
                        if (show) DesktopAgendaBackupReview(cloud, bytes) { show = false; message = it }
                    }
                }
            }
            onNodeWithText("选择备份").performClick()
            onNodeWithText("待办导入预览").assertExists()
            try {
                waitUntilAtLeastOneExists(hasTestTag("backup-skip"), 15_000)
            } catch (failure: ComposeTimeoutException) {
                onAllNodes(isRoot()).printToLog("BACKUP_PREVIEW")
                capture("windows-backup-preview-failure")
                throw failure
            }
            onNodeWithText("1 项待办 · 1 项重复 · 0 个分组").assertExists()
            capture("windows-backup-preview", "待办导入预览")
            onNodeWithText("取消").performClick()
            assertNull(message)
            assertEquals(before, runBlocking { SqlSyncStore.todos(store).snapshot() })
            onNodeWithText("选择备份").performClick()
            waitUntilAtLeastOneExists(hasTestTag("backup-all"), 15_000)
            onNodeWithTag("backup-all").performClick()
            onNodeWithText("导入").performClick()
            waitUntil { !show }
        }
        assertEquals("已导入 1 项待办。", message)
        assertEquals(2, store.snapshot.value.todos.size)
        assertTrue(store.snapshot.value.todos.all { it.children.single().description == "CI 子待办" && it.children.single().completed })
        assertEquals(0, runBlocking { cloud.agendaBackup.restore(bytes) })
    }

    @Test fun widgetMouseCornerHidesOnlyTheCurrentCompletion() {
        initKoin()
        val store = temporaryStore()
        val cloud = DesktopCloudSync(store)
        val day = LocalDate.now()
        val title = "CI 小组件点击"
        val id = runBlocking {
            store.save(null, DesktopTodoDraft(title, day.minusDays(1).toString(), day.plusDays(1).toString(),
                startTime = "08:30", endTime = "12:40", location = "CI 地点"))
        }
        val oldMode = WindowsPrefs.value("widget.mode")
        val oldHidden = WindowsPrefs.value("widget.hidden-completions")
        val oldOverdue = WindowsPrefs.value("widget.overdue")
        WindowsPrefs.put("widget.mode", "Tasks")
        WindowsPrefs.putBoolean("widget.overdue", true)
        WindowsPrefs.remove("widget.hidden-completions")
        var opened: String? = null
        try {
            runComposeUiTest {
                setContent {
                    ShiguangScheduleTheme(desktopChickenDayColors(false, 0xffff8a30L), false) {
                        Surface(Modifier.width(280.dp)) { WidgetView(cloud, day, { opened = it }, {}) }
                    }
                }
                val hideSelector = hasContentDescription("从小组件隐藏已完成待办")
                onNodeWithText(title).assertExists()
                onNodeWithText("08:30 - 12:40").assertIsDisplayed()
                onNodeWithText("CI 地点").assertIsDisplayed()
                onNodeWithText("${day.minusDays(1).monthValue}/${day.minusDays(1).dayOfMonth} - ${day.plusDays(1).monthValue}/${day.plusDays(1).dayOfMonth}").assertIsDisplayed()
                onNodeWithContentDescription("完成待办").performClick()
                waitUntilAtLeastOneExists(hideSelector, 15_000)
                onNodeWithContentDescription("撤销完成").performClick()
                waitUntil { store.snapshot.value.todos.single().completedAt == null }
                onNodeWithContentDescription("完成待办").performClick()
                waitUntilAtLeastOneExists(hideSelector, 15_000)
                val row = store.snapshot.value.todos.single()
                val hide = onNode(hideSelector)
                val size = hide.fetchSemanticsNode().size
                val expected = with(density) { 48.dp.roundToPx() }
                assertTrue(abs(size.width - expected) <= 1)
                assertTrue(abs(size.height - expected) <= 1)
                val snapshot = runBlocking { SqlSyncStore.todos(store).snapshot() }
                capture("windows-widget-hide-target")
                hide.performMouseInput { click(Offset(1f, height - 2f)) }
                waitUntilDoesNotExist(hasText(title), 15_000)
                assertNull(opened)
                assertEquals(row, store.snapshot.value.todos.single())
                assertEquals(snapshot, runBlocking { SqlSyncStore.todos(store).snapshot() })
                runBlocking { store.complete(id, false); store.complete(id, true) }
                waitUntilAtLeastOneExists(hideSelector, 15_000)
                onNodeWithText(title).performMouseInput { click(center) }
                assertEquals("t-$id", opened)
                runBlocking { store.save(null, DesktopTodoDraft("CI 过期待办", day.minusDays(1).toString())) }
                waitUntilAtLeastOneExists(hasText("CI 过期待办"), 15_000)
                onNode(hasScrollToIndexAction()).performScrollToIndex(0)
                val overdue = onNodeWithText(widgetSectionTitle("已逾期"))
                val today = onNodeWithText(widgetSectionTitle("今天"))
                assertTrue(overdue.fetchSemanticsNode().boundsInRoot.top < today.fetchSemanticsNode().boundsInRoot.top)
                capture("windows-widget-overdue")
            }
        } finally {
            if (oldMode == null) WindowsPrefs.remove("widget.mode") else WindowsPrefs.put("widget.mode", oldMode)
            if (oldHidden == null) WindowsPrefs.remove("widget.hidden-completions") else WindowsPrefs.put("widget.hidden-completions", oldHidden)
            if (oldOverdue == null) WindowsPrefs.remove("widget.overdue") else WindowsPrefs.put("widget.overdue", oldOverdue)
        }
    }
}

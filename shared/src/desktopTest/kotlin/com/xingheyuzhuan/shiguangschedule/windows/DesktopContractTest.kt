package com.xingheyuzhuan.shiguangschedule.windows

import com.xingheyuzhuan.shiguangschedule.cloud.*
import com.xingheyuzhuan.shiguangschedule.data.db.main.*
import com.xingheyuzhuan.shiguangschedule.data.di.AppStorage
import com.xingheyuzhuan.shiguangschedule.data.model.AppSettingsModel
import com.xingheyuzhuan.shiguangschedule.ui.today.CourseDisplayModel
import com.xingheyuzhuan.shiguangschedule.tool.SecureCrypto
import com.xingheyuzhuan.shiguangschedule.tool.ZipUtils
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okio.Path.Companion.toOkioPath
import java.awt.Rectangle
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import kotlin.test.*

class DesktopContractTest {
    private fun todo(id:Long,time:String?,title:String="待办",completed:Boolean=false) = DesktopTodo(id,
        DesktopTodoDraft(title,"2026-12-02",startTime=time,reminder=DesktopAgendaReminder("BeforeStart",15)),
        completed,"2026-11-30",null,false,null,emptyList(),null,null,null)

    @Test fun mixedTimelineSortsAllDayFirstAndFiltersByDate() {
        val course=Course("id","table","课程","教师","A101",3,1,2,false,null,null,0)
        val rows=dayRows("2026-12-02",listOf(todo(1,"13:30"),todo(2,null),
            todo(3,null).copy(draft=DesktopTodoDraft("昨天","2026-12-01"))),
            listOf(CourseDisplayModel(course,"09:00","09:45")))
        assertEquals(listOf("t-2","c-id","t-1"),rows.map {it.key})
        assertEquals("A101 · 教师",rows[1].detail)
    }

    @Test fun remindersUseLocalZoneAndEscapeActions() {
        val zone=ZoneId.of("Asia/Shanghai")
        val todo=todo(5,"09:00","A & <B>")
        assertEquals(Instant.parse("2026-12-02T00:45:00Z"),Reminders.todoTime(todo,zone))
        val rows=Reminders.wanted(listOf(todo,todo(6,"09:01",completed=true)),emptyList(),AppSettingsModel(),Instant.parse("2026-12-01T00:00:00Z"),zone)
        assertEquals(1,rows.size)
        val payload=rows.single().payload()
        assertEquals(payload,rows.single().payload())
        assertEquals(15,payload.getValue("id").jsonPrimitive.content.length)
        val doc=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(payload.getValue("xml").jsonPrimitive.content.byteInputStream())
        assertEquals("A & <B>",doc.getElementsByTagName("text").item(0).textContent)
        assertEquals(2,doc.getElementsByTagName("action").length)
        assertEquals("chickenday://open/todo/5",doc.documentElement.getAttribute("launch"))
    }

    @Test fun positionsSurviveScreenRemovalAndPreserveNegativeMonitorCoordinates() {
        val left=Rectangle(-1920,0,1920,1080)
        val right=Rectangle(0,0,1366,768)
        val old=Rectangle(-1600,80,640,550)
        assertEquals(old,NativeWindow.clamp(old,listOf(left,right)))
        val restored=NativeWindow.clamp(old,listOf(right))
        assertTrue(right.contains(restored));assertEquals(640,restored.width)
    }

    @Test fun hotkeyParserAndDpapiRoundTrip() {
        assertEquals(0x4003 to 'J'.code,Hotkeys.parse("Ctrl+Alt+J"))
        assertNull(Hotkeys.parse("Win+D"));assertNull(Hotkeys.parse("Ctrl+Ctrl+J"));assertNull(Hotkeys.parse("N"))
        val crypto=SecureCrypto()
        val enc=assertNotNull(crypto.encrypt("测试-仅此账户"))
        assertNotEquals("测试-仅此账户",enc.encryptedData)
        assertEquals("测试-仅此账户",crypto.decrypt(enc.encryptedData,enc.iv))
    }

    @Test fun backupRejectsOversizedAndRoundTripsNames() {
        val data=mapOf("meta.json" to "{}".encodeToByteArray(),"资料.bin" to byteArrayOf(1,2,3))
        val result=DesktopBackup.readZip(ZipUtils.createZip(data))
        assertFailsWith<IllegalArgumentException> { DesktopBackup.readZip(ZipUtils.createZip(data),2) }
        assertEquals(data.keys,result.keys)
        data.forEach { (key,bytes)->assertContentEquals(bytes,result[key]) }
    }

    @Test fun roomSixMigratesAndPreservesWeeks() = runBlocking {
        val root=Files.createTempDirectory("chickenday-room")
        val storage=object:AppStorage {
            override val filesDir=root.toOkioPath()
            override val cacheDir=filesDir
            override fun getDatabasePath(dbName:String)=root.resolve(dbName).toString()
        }
        try {
            val schema=checkNotNull(javaClass.getResourceAsStream("/com.xingheyuzhuan.shiguangschedule.data.db.main.MainAppDatabase/6.json"))
                .bufferedReader().use {Json.parseToJsonElement(it.readText()).jsonObject.getValue("database").jsonObject}
            BundledSQLiteDriver().open(storage.getDatabasePath("main_app_database")).use { old->
                for(entity in schema.getValue("entities").jsonArray.map {it.jsonObject}) {
                    val table=entity.getValue("tableName").jsonPrimitive.content
                    fun sql(text:String)=text.replace("\${TABLE_NAME}",table)
                    old.execSQL(sql(entity.getValue("createSql").jsonPrimitive.content))
                    entity["indices"]?.jsonArray?.forEach {old.execSQL(sql(it.jsonObject.getValue("createSql").jsonPrimitive.content))}
                }
                old.execSQL("INSERT INTO course_tables VALUES ('a','旧课表',0)")
                old.execSQL("INSERT INTO courses(id,courseTableId,name,teacher,position,day,startSection,endSection,isCustomTime,colorInt) VALUES('b','a','保留课程','','',3,1,2,0,0)")
                old.execSQL("INSERT INTO course_weeks VALUES ('b',7)")
                old.execSQL("PRAGMA user_version=6")
            }
            val db=createMainDatabase(storage)
            try {
                CourseRoomSql(db).transaction { sql ->
                    assertEquals("保留课程",sql.query("SELECT name FROM courses").single()["name"])
                    assertEquals(7L,sql.query("SELECT weekNumber FROM course_weeks").single()["weekNumber"])
                    assertEquals(7L,sql.query("PRAGMA user_version").single().values.single())
                }
                assertTrue(Files.list(root).use {paths->paths.anyMatch {it.fileName.toString().contains("before-v7")}})
            } finally { db.close() }
        } finally { root.toFile().deleteRecursively() }
        Unit
    }
    @Test fun androidTodo26MigratesItsOriginalRowsAndMonthlyRule() = runBlocking {
        val root = Files.createTempDirectory("chicken-todo-migration")
        val path = root.resolve("todo_database").toString()
        try {
            val name = "/com.nevoit.cresto.data.todo.TodoDatabase/26.json"
            val schema = javaClass.getResourceAsStream(name)!!.bufferedReader().use {
                Json.parseToJsonElement(it.readText()).jsonObject.getValue("database").jsonObject
            }
            BundledSQLiteDriver().open(path).use { old ->
                schema.getValue("entities").jsonArray.forEach {
                    val entity = it.jsonObject
                    val table = entity.getValue("tableName").jsonPrimitive.content
                    old.execSQL(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}",table))
                }
                old.execSQL("INSERT INTO repeat_rules(id,anchorDate,createNextOnCompletion,frequency,interval,monthDay,seriesId) VALUES('r','2026-12-01',1,'Monthly',1,12,'s')")
                old.execSQL("INSERT INTO todo_items(id,title,creationDateTime,isCompleted,flag,notes,reminderPersistent,reminderStrong) VALUES(101,'原事项','2026-11-30T09:00',0,0,'',0,0)")
                old.execSQL("PRAGMA user_version=26")
            }
            DesktopTodoStore(path).use { store ->
                store.transaction { db ->
                    assertEquals("原事项",db.query("SELECT title FROM todo_items WHERE id=101").single()["title"])
                    assertEquals("12",db.query("SELECT monthDays FROM repeat_rules WHERE id='r'").single()["monthDays"])
                    assertEquals(32L,db.query("PRAGMA user_version").single().values.single())
                }
            }
        } finally { root.toFile().deleteRecursively() }
        Unit
    }
}

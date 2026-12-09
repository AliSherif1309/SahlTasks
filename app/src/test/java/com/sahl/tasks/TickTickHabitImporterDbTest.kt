package com.sahl.tasks

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, manifest = Config.NONE)
class TickTickHabitImporterDbTest {
    private fun workbook(): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            listOf(
                "xl/workbook.xml" to "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheet name=\"Read\" r:id=\"r1\"/></workbook>",
                "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"r1\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
                "xl/worksheets/sheet1.xml" to """<worksheet><sheetData>
                    <row r="1"><c r="A1" t="inlineStr"><is><t>Basic Information
Habit Name: Read
Goal: 3 Count/day
Habit Status: ARCHIVED
Reminder: 05:00</t></is></c></row>
                    <row r="4"><c r="A4" t="inlineStr"><is><t>2026-01-01</t></is></c><c r="D4"><v>3</v></c><c r="F4" t="inlineStr"><is><t>note</t></is></c></row>
                    </sheetData></worksheet>"""
            ).forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
        }
    }.toByteArray()

    @Test fun databaseReimportUpsertsByHabitAndDayAndLeavesOtherDataIntact() {
        val app = RuntimeEnvironment.getApplication<Application>()
        app.deleteDatabase(TaskDb.NAME)
        TaskDb(app).use { db ->
            db.upsert(Habit("old", " read ", notes = "old"))
            db.upsert(HabitLog("old", 20454, 1, "old"))
            db.upsert(Task("task", title = "Keep me"))
            val first = TickTickHabitImporter.import(workbook().inputStream(), db, 100)
            assertEquals(TickTickHabitImporter.ImportResult(0, 1, 1, 0), first)
            val habit = db.habits().single()
            assertEquals("old", habit.id)
            assertTrue(habit.isArchived)
            assertEquals(300, habit.reminderTimeMin)
            assertEquals(3, db.habitLogs().single().value)
            assertEquals("note", db.habitLogs().single().note)
            val second = TickTickHabitImporter.import(workbook().inputStream(), db, 200)
            assertEquals(TickTickHabitImporter.ImportResult(0, 0, 0, 0), second)
            assertEquals(100L, db.habits().single().updatedAt)
            assertEquals(1, db.tasks().size)
            assertEquals(1, db.habitLogs().size)
            try { TickTickHabitImporter.import(byteArrayOf(1).inputStream(), db, 300); fail() } catch (_: IllegalStateException) { }
            assertEquals(habit, db.habits().single())
        }
    }
}

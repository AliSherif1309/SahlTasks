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
import java.util.zip.ZipException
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

    @Test fun androidPullParserImportsStreamingTickTickArabicWorkbook() {
        assertNotNull(android.util.Xml.newPullParser())
        val names = listOf("الرحيق المختوم", "صيام ٣ أيام في الشهر")
        val entries = listOf(
            "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>
                <sheet name="${names[0]}" r:id="rId3"/><sheet name="${names[1]}" r:id="rId4"/>
                </sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId3" Target="worksheets/sheet1.xml"/>
                <Relationship Id="rId4" Target="/xl/worksheets/sheet2.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="0" uniqueCount="0"/>"""
        ) + names.mapIndexed { i, name ->
            "xl/worksheets/sheet${i + 1}.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1" t="inlineStr"><is><r><t>Basic Information&#xa;Habit Name: $name&#xa;</t></r><r><t>Goal: 1 Count/day&#xa;Frequency: every day</t></r></is></c></row>
                <row r="4"><c r="A4" t="inlineStr"><is><t>2026-12-01</t></is></c><c r="C4" t="inlineStr"><is><t>Completed</t></is></c><c r="F4" t="inlineStr"><is><t>سطر&#xa;ثان</t></is></c></row>
                </sheetData></worksheet>"""
        }
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip -> entries.forEach { (name, xml) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(xml.toByteArray()); zip.closeEntry()
            } }
        }.toByteArray()
        assertEquals(8, bytes[6].toInt() and 8) // Data descriptor flag, no size in local header.
        java.util.zip.ZipInputStream(bytes.inputStream()).use { assertEquals(-1L, it.nextEntry.size) }
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(TaskDb.NAME)
        TaskDb(app).use { db ->
            val result = TickTickHabitImporter.import(bytes.inputStream(), db, 123)
            assertEquals(2, result.habitsCreated)
            assertEquals(2, result.logsImported)
            assertEquals(names.toSet(), db.habits().map { it.name }.toSet())
            assertTrue(db.habitLogs().all { it.note == "سطر\nثان" && it.value == 1 })
            assertEquals(0, TickTickHabitImporter.import(bytes.inputStream(), db, 124).habitsCreated)
        }
    }

    @Test fun databaseReimportUpsertsByHabitAndDayAndLeavesOtherDataIntact() {
        val app = RuntimeEnvironment.getApplication()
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
            assertThrows(ZipException::class.java) {
                TickTickHabitImporter.import(byteArrayOf(1).inputStream(), db, 300)
            }
            assertEquals(habit, db.habits().single())
        }
    }
}

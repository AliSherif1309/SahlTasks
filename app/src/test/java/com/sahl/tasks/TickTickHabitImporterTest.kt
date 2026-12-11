package com.sahl.tasks

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [30], manifest = org.robolectric.annotation.Config.NONE, application = android.app.Application::class)
class TickTickHabitImporterTest {
    @get:Rule val cache = TemporaryFolder()

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
    private fun cell(ref: String, value: String, type: String = "inlineStr") =
        if (type == "inlineStr") "<c r=\"$ref\" t=\"inlineStr\"><is><t>${esc(value)}</t></is></c>"
        else "<c r=\"$ref\" t=\"$type\"><v>${esc(value)}</v></c>"
    private fun sheet(meta: String = "Habit Name: Read\nGoal: 10 Minute/day\nFrequency: every Tuesday, Friday\nReminder: 05:00 19:00",
                      rows: String = "", headers: String = "", date: String = "Date:2026-01-01~2026-12-31") =
        "<worksheet><sheetData><row r=\"1\">${cell("A1", "Basic Information\n$meta")}</row>" +
            "<row r=\"2\">${cell("A2", date)}</row><row r=\"3\">$headers</row>$rows</sheetData></worksheet>"
    private fun row(day: String, count: String = "", status: String = "Completed", note: String = "", r: Int = 4) =
        "<row r=\"$r\">${cell("A$r", day)}${cell("C$r", status)}${cell("D$r", count, "n")}${cell("F$r", note)}</row>"
    private fun zip(entries: List<Pair<String, String>>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (name, content) ->
            z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray()); z.closeEntry()
        } }
    }.toByteArray()
    private fun workbook(sheets: List<Pair<String, String>>, extra: List<Pair<String, String>> = emptyList()): ByteArray {
        val book = "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>" +
            sheets.mapIndexed { i, s -> "<sheet name=\"${esc(s.first)}\" r:id=\"r${i + 1}\"/>" }.joinToString("") + "</sheets></workbook>"
        val rels = "<Relationships>" + sheets.indices.joinToString("") { i ->
            "<Relationship Id=\"r${i + 1}\" Target=\"worksheets/sheet${i + 1}.xml\"/>"
        } + "</Relationships>"
        // ZIP entry order deliberately differs from workbook order.
        return zip(listOf("xl/workbook.xml" to book, "xl/_rels/workbook.xml.rels" to rels) +
            sheets.mapIndexed { i, s -> "xl/worksheets/sheet${i + 1}.xml" to s.second }.reversed() + extra)
    }
    private fun littleEndian(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    /** Force ZIP64 local headers and 64-bit streaming descriptors on a small ZIP. */
    private fun streamingZip64(bytes: ByteArray): ByteArray {
        val zip = littleEndian(bytes)
        val end = bytes.size - 22
        val entryCount = zip.getShort(end + 10).toInt()
        var centralOffset = zip.getInt(end + 16)
        val local = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        repeat(entryCount) {
            val localOffset = zip.getInt(centralOffset + 42)
            val compressedSize = zip.getInt(centralOffset + 20)
            val size = zip.getInt(centralOffset + 24)
            val nameLength = zip.getShort(localOffset + 26).toInt()
            val extraLength = zip.getShort(localOffset + 28).toInt()
            val dataOffset = localOffset + 30 + nameLength + extraLength
            val descriptor = dataOffset + compressedSize
            check(zip.getShort(localOffset + 6).toInt() and 0x8 != 0)
            check(zip.getInt(descriptor) == 0x08074b50)

            val newOffset = local.size()
            val header = littleEndian(bytes.copyOfRange(localOffset, localOffset + 30))
            header.putShort(4, 45)
            header.putInt(18, -1).putInt(22, -1)
            header.putShort(28, (extraLength + 20).toShort())
            local.write(header.array())
            local.write(bytes, localOffset + 30, nameLength + extraLength)
            // Sizes are unknown in the local ZIP64 extra field until the descriptor.
            local.write(littleEndian(ByteArray(20)).putShort(1).putShort(16).putLong(0).putLong(0).array())
            local.write(bytes, dataOffset, compressedSize)
            local.write(bytes, descriptor, 8) // Signature and CRC.
            local.write(littleEndian(ByteArray(16)).putLong(compressedSize.toLong()).putLong(size.toLong()).array())

            val next = centralOffset + 46 + zip.getShort(centralOffset + 28) +
                zip.getShort(centralOffset + 30) + zip.getShort(centralOffset + 32)
            val record = littleEndian(bytes.copyOfRange(centralOffset, next))
            record.putShort(6, 45).putInt(42, newOffset)
            central.write(record.array())
            centralOffset = next
        }
        val footer = littleEndian(bytes.copyOfRange(end, bytes.size))
        footer.putInt(12, central.size()).putInt(16, local.size())
        central.writeTo(local)
        local.write(footer.array())
        return local.toByteArray()
    }

    private fun parse(bytes: ByteArray) =
        TickTickHabitImporter.parse(bytes.inputStream(), 42L, ZoneOffset.UTC, cache.root)

    private fun reject(bytes: ByteArray) {
        try { parse(bytes); fail("Expected invalid workbook to be rejected") } catch (_: IllegalArgumentException) {
        } catch (_: IllegalStateException) { } catch (_: org.xmlpull.v1.XmlPullParserException) { } catch (_: ZipException) { }
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }

    @Test fun importsAllSheetsAndLogsFromStreamingZip64() {
        val bytes = streamingZip64(workbook(listOf(
            "Read" to sheet(rows = row("2026-01-03", "4", note = "Four pages")),
            "Walk" to sheet("Goal: 1 Count/day", rows = row("2026-01-04"))
        )))
        val firstHeader = littleEndian(bytes)
        assertEquals(45, firstHeader.getShort(4).toInt())
        assertEquals(0x8, firstHeader.getShort(6).toInt() and 0x8)
        assertEquals(-1, firstHeader.getInt(18))
        assertEquals(-1, firstHeader.getInt(22))

        val parsed = parse(bytes)
        assertEquals(listOf("Read", "Walk"), parsed.habits.map { it.name })
        assertEquals(parsed.habits.map { it.id }, parsed.logs.map { it.habitId })
        assertEquals(listOf(4, 1), parsed.logs.map { it.value })
        assertEquals("Four pages", parsed.logs.first().note)
        assertEquals(0, parsed.skippedRows)
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }

    @Test fun importsMetadataSparseLogsAndWorkbookOrder() {
        val parsed = parse(workbook(listOf(
            "Sheet 1" to sheet("Habit Name: قراءة\nQuote: Keep: going\nGoal: 10 Minute/day\nHabit Status: archived\nFrequency: every Tuesday, Friday\nReminder: 05:00 19:00",
                row("2026-01-03", note = "ملاحظة\nثانية") + row("2026-01-04", "4", "In Progress", r = 5)),
            "Sheet 2" to sheet("Goal: 1 Count/day\nFrequency: daily\nReminder:")
        )))
        assertEquals(listOf("قراءة", "Sheet 2"), parsed.habits.map { it.name })
        val h = parsed.habits.first()
        assertEquals("Keep: going", h.notes)
        assertEquals(HabitGoal.COUNT, h.goalType)
        assertEquals(10, h.targetCount)
        assertEquals("Minute", h.unitLabel)
        assertEquals(HabitFrequency.WEEKDAYS, h.frequencyType)
        assertEquals("2,5", h.weekdaysCsv)
        assertEquals(300, h.reminderTimeMin)
        assertEquals(listOf(1140), h.extraReminderTimes)
        assertTrue(h.isArchived)
        assertEquals(LocalDate.of(2026, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(), h.createdAt)
        assertEquals(listOf(10, 4), parsed.logs.map { it.value })
        assertEquals("ملاحظة\nثانية", parsed.logs.first().note)
        assertEquals(LocalDate.of(2026, 1, 3).toEpochDay(), parsed.logs.first().epochDay)
        assertEquals(HabitGoal.CHECK, parsed.habits[1].goalType)
        assertNull(parsed.habits[1].reminderTimeMin)
        assertTrue(parsed.habits[1].extraReminderTimes.isEmpty())
    }

    @Test fun importsNamedTickTickHabitsWithNormalArchivedAndPartialLogs() {
        val shared = "<sst><si><t>Basic Information\nHabit Name: الرحيق المختوم\nGoal: 1 Count/day\nHabit Status: NORMAL\nFrequency: every day\nReminder:</t></si></sst>"
        val arabic = "<worksheet><sheetData><row r=\"1\">${cell("A1", "0", "s")}</row>" +
            row("2026-01-02", "1", "Completed") + "</sheetData></worksheet>"
        val parsed = parse(workbook(listOf(
            "Quran" to sheet("Habit Name: Quran\nGoal: 10 Minute/day\nHabit Status: NORMAL\nFrequency: every Tuesday, Friday\nReminder: 05:00 19:00",
                row("2026-01-02", "4", "Partially Completed", "Read four minutes") +
                    row("2026-01-03", "0", "Not Completed", r = 5)),
            "الرحيق المختوم" to arabic,
            "Take Kenazole" to sheet("Habit Name: Take Kenazole\nGoal: 1 Count/day\nHabit Status: ARCHIVED\nFrequency: 3 days per week\nReminder:",
                row("2026-01-02"))
        ), listOf("xl/sharedStrings.xml" to shared)))
        assertEquals(listOf("Quran", "الرحيق المختوم", "Take Kenazole"), parsed.habits.map { it.name })
        assertEquals(listOf(false, false, true), parsed.habits.map { it.isArchived })
        assertEquals(listOf(HabitGoal.COUNT, HabitGoal.CHECK, HabitGoal.CHECK), parsed.habits.map { it.goalType })
        assertEquals(listOf(HabitFrequency.WEEKDAYS, HabitFrequency.DAILY, HabitFrequency.WEEKLY_TARGET), parsed.habits.map { it.frequencyType })
        assertEquals("2,5", parsed.habits.first().weekdaysCsv)
        assertEquals(3, parsed.habits.last().weeklyTarget)
        assertEquals(300, parsed.habits.first().reminderTimeMin)
        assertEquals(listOf(1140), parsed.habits.first().extraReminderTimes)
        assertNull(parsed.habits[1].reminderTimeMin)
        assertEquals(listOf(4, 1, 1), parsed.logs.map { it.value })
        assertEquals("Read four minutes", parsed.logs.first().note)
        assertEquals(1, parsed.skippedRows)
        val first = TickTickHabitImporter.plan(parsed, emptyList(), emptyList(), 100)
        val second = TickTickHabitImporter.plan(parsed, first.habits, first.logs, 200)
        assertEquals(TickTickHabitImporter.ImportResult(0, 0, 0, 1), second.result)
        assertTrue(second.habits.isEmpty())
        assertTrue(second.logs.isEmpty())
    }

    @Test fun supportsSharedAndRichInlineStringsAndReorderedHeaders() {
        val shared = "<sst><si><r><t>Basic Information\nHabit </t></r><r><t>Name: Shared\nGoal: 3 Count/day</t></r></si>" +
            "<si><t>2026-02-02</t></si></sst>"
        val xml = "<worksheet><sheetData><row r=\"1\">${cell("A1", "0", "s")}</row>" +
            "<row r=\"3\">${cell("F3", "Date")}${cell("A3", "Habit Log")}${cell("E3", "Total check-ins")}${cell("B3", "Status")}</row>" +
            "<row r=\"4\">${cell("F4", "1", "s")}${cell("B4", "completed")}${cell("E4", "2", "n")}" +
            "<c r=\"A4\" t=\"inlineStr\"><is><r><t>one </t></r><r><t>two</t></r></is></c></row></sheetData></worksheet>"
        val result = parse(workbook(listOf("Fallback" to xml), listOf("xl/sharedStrings.xml" to shared)))
        assertEquals("Shared", result.habits.single().name)
        assertEquals(3, result.habits.single().targetCount)
        assertEquals("", result.habits.single().unitLabel)
        assertEquals("one two", result.logs.single().note)
        assertEquals(2, result.logs.single().value)
    }

    @Test fun mapsGoalsFrequenciesAndFirstValidReminder() {
        val cases = listOf(
            "Goal: 1 Count/day\nFrequency: every day" to (HabitFrequency.DAILY to 1),
            "Goal: 1 Page/day\nFrequency: every Saturday" to (HabitFrequency.WEEKDAYS to 1),
            "Goal: 3 Count/day\nFrequency: 3 days per week" to (HabitFrequency.WEEKLY_TARGET to 3),
            "Goal: 1/day\nFrequency: 4 times a week" to (HabitFrequency.WEEKLY_TARGET to 4),
            "Goal: 0 Count/day\nFrequency: 2/week" to (HabitFrequency.WEEKLY_TARGET to 2)
        )
        cases.forEach { (meta, expected) ->
            val h = parse(workbook(listOf("Habit" to sheet(meta + "\nReminder: 25:30 09:75 06:15 12:00", date = "Date:bad~bad")))).habits.single()
            assertEquals(expected.first, h.frequencyType)
            assertEquals(expected.second, h.weeklyTarget)
            assertEquals(375, h.reminderTimeMin)
            assertEquals(42L, h.createdAt)
            if (meta.contains("Page")) { assertEquals(HabitGoal.COUNT, h.goalType); assertEquals("Page", h.unitLabel); assertEquals("6", h.weekdaysCsv) }
            if (meta.contains("0 Count")) { assertEquals(HabitGoal.CHECK, h.goalType); assertEquals(1, h.targetCount) }
        }
    }

    @Test fun skipsInvalidDatesZeroNegativeAndMalformedCounts() {
        val rows = row("2026-02-30", "1") + row("bad", "1", r = 5) +
            row("2026-02-01", "0", "Not completed", r = 6) + row("2026-02-02", "-2", "Missed", r = 7) +
            row("2026-02-03", "", "Missed", r = 8) + row("2026-02-04", "oops", r = 9) +
            row("2026-02-05", "99999999999", r = 10) + row("2026-02-06", "2", "Partial", r = 11)
        val parsed = parse(workbook(listOf("Read" to sheet(rows = rows))))
        assertEquals(7, parsed.skippedRows)
        assertEquals(2, parsed.logs.single().value)
        assertEquals("", parsed.logs.single().note)
    }

    @Test fun reimportIsIdempotentAndMatchesNamesWithoutResurrectingHabits() {
        val source = parse(workbook(listOf("Read" to sheet(rows = row("2026-01-04", "3")))))
        val deleted = Habit("deleted", "Read", deletedAt = 10)
        val first = TickTickHabitImporter.plan(source, listOf(deleted), emptyList(), 100)
        assertEquals(TickTickHabitImporter.ImportResult(1, 0, 1, 0), first.result)
        assertNotEquals("deleted", first.habits.single().id)
        val existing = first.habits.single().copy(name = "  READ  ", colorHex = "#123456", prayerAnchor = "fajr", sortOrder = 99)
        val second = TickTickHabitImporter.plan(source, listOf(existing), first.logs, 200)
        assertEquals(TickTickHabitImporter.ImportResult(0, 1, 0, 0), second.result)
        assertEquals(existing.id, second.habits.single().id)
        assertEquals("#123456", second.habits.single().colorHex)
        assertEquals("fajr", second.habits.single().prayerAnchor)
        assertEquals(99L, second.habits.single().sortOrder)
        val third = TickTickHabitImporter.plan(source, second.habits, first.logs, 300)
        assertEquals(TickTickHabitImporter.ImportResult(0, 0, 0, 0), third.result)
        assertTrue(third.habits.isEmpty()); assertTrue(third.logs.isEmpty())
    }

    @Test fun duplicateNamesAndDaysCoalesceAndArchivedMetadataUpdates() {
        val source = parse(workbook(listOf(
            "One" to sheet(rows = row("2026-01-04", "1")),
            "Two" to sheet("Habit Name: Read\nGoal: 3 Count/day\nHabit Status: ARCHIVED", rows = row("2026-01-04", "2"))
        )))
        val first = TickTickHabitImporter.plan(source, emptyList(), emptyList(), 100)
        assertEquals(1, first.result.habitsCreated)
        assertEquals(0, first.result.habitsUpdated)
        assertEquals(1, first.result.logsImported)
        assertTrue(first.habits.single().isArchived)
        assertEquals(2, first.logs.single().value)
        val tombstone = first.logs.single().copy(deletedAt = 101)
        val next = TickTickHabitImporter.plan(source.copy(habits = listOf(source.habits.last()), logs = listOf(source.logs.last())), first.habits, listOf(tombstone), 200)
        assertEquals(1, next.result.logsImported)
        assertEquals(0L, next.logs.single().deletedAt)
    }

    @Test fun rejectsMalformedXmlDtdBadIndicesAndMissingParts() {
        reject(byteArrayOf(1, 2, 3))
        reject(workbook(listOf("Read" to "<worksheet>")))
        reject(workbook(listOf("Read" to "<!DOCTYPE worksheet [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><worksheet>&x;</worksheet>")))
        reject(workbook(listOf("Read" to "<worksheet><row r=\"1\">${cell("A1", "99", "s")}</row></worksheet>")))
        reject(workbook(listOf("Read" to sheet()), listOf("xl/sharedStrings.xml" to "<sst>")))
        reject(workbook(listOf("Read" to "<worksheet><row r=\"1\">${cell("A1", "Not a habit")}</row></worksheet>")))
        reject(zip(listOf("xl/workbook.xml" to "<workbook/>")))
        reject(zip(listOf("../bad" to "ignored")))
    }

    @Test fun boundsCompressedBytesAndRemovesTemporaryFile() {
        val bytes = workbook(listOf("Read" to sheet())).copyOf(TickTickHabitImporter.MAX_BYTES + 1)
        val error = assertThrows(IllegalArgumentException::class.java) { parse(bytes) }
        assertEquals("Workbook too large", error.message)
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }

    @Test fun boundsEntryCountAndUncompressedBytesIncludingIgnoredEntries() {
        reject(workbook(listOf("Read" to sheet()), (1..TickTickHabitImporter.MAX_ENTRIES).map { "ignored$it" to "" }))
        reject(workbook(listOf("Read" to sheet()), listOf("ignored" to "a".repeat(TickTickHabitImporter.MAX_BYTES))))
    }

    @Test fun rejectsExternalAndTraversalWorksheetTargets() {
        val book = "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheet name=\"Read\" r:id=\"r1\"/></workbook>"
        listOf("<Relationship Id=\"r1\" Target=\"https://example.com/sheet.xml\" TargetMode=\"External\"/>",
            "<Relationship Id=\"r1\" Target=\"../sheet.xml\"/>").forEach { rel ->
            reject(zip(listOf("xl/workbook.xml" to book, "xl/_rels/workbook.xml.rels" to "<Relationships>$rel</Relationships>")))
        }
    }
}

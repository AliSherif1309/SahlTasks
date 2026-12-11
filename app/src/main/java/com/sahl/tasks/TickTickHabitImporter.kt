package com.sahl.tasks

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipFile
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** Bounded, offline OOXML reader. No formulas, external relationships or external entities run. */
object TickTickHabitImporter {
    const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    internal const val MAX_BYTES = 20 * 1024 * 1024
    internal const val MAX_ENTRIES = 200
    data class Parsed(val habits: List<Habit>, val logs: List<HabitLog>, val skippedRows: Int)
    data class ImportResult(val habitsCreated: Int, val habitsUpdated: Int, val logsImported: Int, val skippedRows: Int)
    data class Plan(val habits: List<Habit>, val logs: List<HabitLog>, val result: ImportResult)

    private fun key(name: String) = name.trim().lowercase(Locale.ROOT)
    private fun date(raw: String): LocalDate? = runCatching { LocalDate.parse(raw.trim()) }.getOrNull()

    private fun readWorkbook(input: InputStream, cacheDir: File?): Map<String, ByteArray> = input.use {
        val tempFile = File.createTempFile("ticktick_habits_", ".xlsx", cacheDir)
        try {
            val buffer = ByteArray(8192)
            tempFile.outputStream().use { out ->
                var compressed = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    compressed += count
                    require(compressed <= MAX_BYTES) { "Workbook too large" }
                    out.write(buffer, 0, count)
                }
            }

            // The central directory supplies sizes for streaming ZIP64 entries on Android.
            ZipFile(tempFile).use { zip ->
                require(zip.size() <= MAX_ENTRIES) { "Too many ZIP entries" }
                val files = linkedMapOf<String, ByteArray>()
                val entries = zip.entries()
                var total = 0L
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    require(!name.startsWith('/') && name.split('/').none { it == ".." }) { "Invalid ZIP path" }
                    val keep = name == "xl/workbook.xml" || name == "xl/_rels/workbook.xml.rels" ||
                        name == "xl/sharedStrings.xml" || name.matches(Regex("xl/worksheets/sheet[^/]*\\.xml"))
                    val out = if (keep) ByteArrayOutputStream() else null
                    val crc = CRC32()
                    val start = total
                    zip.getInputStream(entry).use { data ->
                        while (true) {
                            val count = data.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_BYTES) { "Workbook too large" }
                            crc.update(buffer, 0, count)
                            out?.write(buffer, 0, count)
                        }
                    }
                    if (total - start != entry.size || crc.value != entry.crc) {
                        throw ZipException("Invalid ZIP entry size or CRC")
                    }
                    if (out != null) require(files.put(name, out.toByteArray()) == null) { "Duplicate ZIP entry" }
                }
                files
            }
        } finally {
            tempFile.delete()
        }
    }

    /** Parse everything before any DB mutation, so malformed workbooks cannot partly import. */
    fun parse(
        input: InputStream,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        cacheDir: File? = null
    ): Parsed {
        val files = readWorkbook(input, cacheDir)
        val shared = mutableListOf<String>()
        files["xl/sharedStrings.xml"]?.takeIf { it.isNotEmpty() }?.let { bytes ->
            var text = StringBuilder()
            var inText = false
            xml(bytes, { tag, _ -> if (tag == "si") text = StringBuilder(); if (tag == "t") inText = true },
                { if (inText) text.append(it) }, { tag ->
                    if (tag == "t") inText = false
                    if (tag == "si") shared.add(text.toString())
                })
        }
        val relations = mutableMapOf<String, String>()
        xml(files["xl/_rels/workbook.xml.rels"] ?: error("Missing workbook relationships"), { tag, a ->
            if (tag == "Relationship" && a.value("TargetMode") != "External") {
                val target = a.value("Target").orEmpty()
                val path = if (target.startsWith('/')) target.drop(1) else "xl/$target"
                require(path.split('/').none { it == ".." }) { "Invalid worksheet target" }
                relations[a.value("Id").orEmpty()] = path
            }
        })
        val sheets = mutableListOf<Pair<String, String>>()
        xml(files["xl/workbook.xml"] ?: error("Missing workbook"), { tag, a ->
            if (tag == "sheet") {
                val id = a.value("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                    ?: a.value("r:id") ?: a.value("id")
                sheets.add(a.value("name").orEmpty() to (relations[id] ?: error("Missing worksheet relationship")))
            }
        })
        require(sheets.isNotEmpty()) { "No worksheets" }
        val habits = mutableListOf<Habit>()
        val logs = mutableListOf<HabitLog>()
        var skipped = 0
        sheets.forEachIndexed { index, (sheetName, path) ->
            val rows = readSheet(files[path] ?: error("Missing worksheet"), shared)
            val metadata = rows[1]?.get(0).orEmpty()
            require(metadata.lineSequence().firstOrNull()?.trim() == "Basic Information") { "Not a TickTick habit sheet" }
            val fields = metadata.lineSequence().drop(1).mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon < 0) null else key(line.substring(0, colon)) to line.substring(colon + 1).trim()
            }.toMap()
            val name = fields["habit name"].orEmpty().ifBlank { sheetName }.trim()
            require(name.isNotEmpty()) { "Missing habit name" }
            val goal = Regex("^(\\d+)\\s*(.*?)(?:/day)?$", RegexOption.IGNORE_CASE).matchEntire(fields["goal"].orEmpty())
            val target = goal?.groupValues?.get(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val unit = goal?.groupValues?.get(2).orEmpty().trim()
            val countGoal = target > 1 || (unit.isNotEmpty() && !unit.equals("Count", true))
            val reminders = normalizeHabitReminderTimes(
                Regex("(?<![\\d:])([01]\\d|2[0-3]):([0-5]\\d)(?![\\d:])")
                    .findAll(fields["reminder"].orEmpty())
                    .map { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
                    .toList()
            )
            val frequency = key(fields["frequency"].orEmpty())
            val weekly = Regex("^(\\d+)\\s*(?:days per week|times a week|/week)$").matchEntire(frequency)
                ?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 7)
            val days = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
            val weekdays = frequency.removePrefix("every ").split(',').map { days.indexOf(it.trim()) + 1 }.filter { it > 0 }.distinct().sorted()
            val start = Regex("^Date:\\s*(\\d{4}-\\d{2}-\\d{2})~").find(rows[2]?.get(0).orEmpty().trim())
                ?.groupValues?.get(1)?.let { date(it) }
            val habit = Habit(Ids.uuid(), name, notes = fields["quote"].orEmpty(),
                frequencyType = when { weekly != null -> HabitFrequency.WEEKLY_TARGET; weekdays.isNotEmpty() -> HabitFrequency.WEEKDAYS; else -> HabitFrequency.DAILY },
                weekdaysCsv = weekdays.joinToString(","), weeklyTarget = weekly ?: 1,
                goalType = if (countGoal) HabitGoal.COUNT else HabitGoal.CHECK, targetCount = target,
                unitLabel = if (unit.equals("Count", true)) "" else unit,
                reminderTimeMin = reminders.firstOrNull(), isArchived = fields["habit status"].equals("ARCHIVED", true),
                sortOrder = index.toLong(), createdAt = start?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: now, updatedAt = now,
                extraReminderTimes = reminders.drop(1))
            habits.add(habit)
            val headers = rows[3].orEmpty()
            fun column(name: String, fallback: Int) = headers.entries.firstOrNull { it.value.trim().equals(name, true) }?.key ?: fallback
            val dateCol = column("Date", 0); val statusCol = column("Status", 2)
            val countCol = column("Total check-ins", 3); val noteCol = column("Habit Log", 5)
            rows.filterKeys { it >= 4 }.values.forEach { row ->
                val day = date(row[dateCol].orEmpty())
                val completed = row[statusCol].orEmpty().trim().equals("Completed", true)
                val raw = row[countCol].orEmpty().trim()
                val value = if (raw.isEmpty() && completed) target else raw.toIntOrNull()
                if (day == null || value == null || (value <= 0 && !completed)) skipped++
                else logs.add(HabitLog(habit.id, day.toEpochDay(), value.coerceAtLeast(0), row[noteCol].orEmpty(), now))
            }
        }
        return Parsed(habits, logs, skipped)
    }

    /** Only actual metadata/log changes get new sync stamps. Last source row for a day wins. */
    fun plan(parsed: Parsed, existing: List<Habit>, existingLogs: List<HabitLog>, now: Long): Plan {
        val byName = existing.filter { it.deletedAt == 0L }.associateBy { key(it.name) }.toMutableMap()
        val changed = linkedMapOf<String, Habit>()
        val logChanges = linkedMapOf<String, HabitLog>()
        val oldLogs = existingLogs.associateBy { it.id }.toMutableMap()
        val ids = mutableMapOf<String, String>()
        val created = mutableSetOf<String>()
        val updated = mutableSetOf<String>()
        parsed.habits.forEach { source ->
            val old = byName[key(source.name)]
            val candidate = if (old == null) source.copy(updatedAt = now) else old.copy(
                name = source.name, notes = source.notes, frequencyType = source.frequencyType,
                weekdaysCsv = source.weekdaysCsv, weeklyTarget = source.weeklyTarget, goalType = source.goalType,
                targetCount = source.targetCount, unitLabel = source.unitLabel, reminderTimeMin = source.reminderTimeMin,
                extraReminderTimes = source.extraReminderTimes, isArchived = source.isArchived)
            val h = if (old != candidate) candidate.copy(updatedAt = now) else candidate
            ids[source.id] = h.id
            byName[key(h.name)] = h
            if (old == null) created.add(h.id) else if (old != candidate && h.id !in created) updated.add(h.id)
            if (old != candidate) changed[h.id] = h
        }
        parsed.logs.forEach { source ->
            val log = source.copy(habitId = ids.getValue(source.habitId), updatedAt = now)
            val old = oldLogs[log.id]
            if (old == null || old.value != log.value || old.note != log.note || old.deletedAt != 0L) {
                logChanges[log.id] = log
                oldLogs[log.id] = log
            }
        }
        return Plan(changed.values.toList(), logChanges.values.toList(),
            ImportResult(created.size, updated.size, logChanges.size, parsed.skippedRows))
    }

    fun import(
        input: InputStream,
        db: TaskDb,
        now: Long = System.currentTimeMillis(),
        cacheDir: File? = null
    ): ImportResult {
        val parsed = parse(input, now, cacheDir = cacheDir)
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val plan = plan(parsed, db.habits(), db.habitLogs(includeDeleted = true), now)
            db.applyAll(emptyList(), emptyList(), emptyList(), plan.habits, plan.logs)
            sql.setTransactionSuccessful()
            return plan.result
        } finally { sql.endTransaction() }
    }

    private fun readSheet(bytes: ByteArray, shared: List<String>): Map<Int, Map<Int, String>> {
        val rows = linkedMapOf<Int, MutableMap<Int, String>>()
        var row = 0; var column = -1; var type = ""; var capture = false
        var text = StringBuilder(); var cells = 0
        xml(bytes, { tag, a -> when (tag) {
            "row" -> { row = a.value("r")?.toIntOrNull() ?: (row + 1); column = -1 }
            "c" -> {
                require(++cells <= 100_000) { "Too many cells" }
                val ref = a.value("r").orEmpty().takeWhile { it in 'A'..'Z' }
                require(ref.length <= 3) { "Invalid column" }
                column = if (ref.isEmpty()) column + 1 else ref.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1
                require(column in 0..16383) { "Invalid column" }
                type = a.value("t").orEmpty(); text = StringBuilder()
            }
            "v" -> capture = type != "inlineStr"
            "t" -> capture = type == "inlineStr"
        } }, { if (capture) text.append(it) }, { tag -> when (tag) {
            "v", "t" -> capture = false
            "c" -> {
                val value = if (type == "s") shared.getOrNull(text.toString().toIntOrNull() ?: -1)
                    ?: error("Invalid shared string index") else text.toString()
                rows.getOrPut(row) { linkedMapOf() }[column] = value
            }
        } })
        return rows
    }

    /** Pull tokens work on Android and JVM; DTDs are rejected before any entity is used. */
    private class Attributes(private val parser: XmlPullParser) {
        fun value(name: String): String? = (0 until parser.attributeCount).firstOrNull {
            parser.getAttributeName(it) == name || parser.getAttributeName(it).substringAfter(':') == name
        }?.let { parser.getAttributeValue(it) }
        fun value(namespace: String, name: String): String? = parser.getAttributeValue(namespace, name)
    }

    private fun xml(bytes: ByteArray, start: (String, Attributes) -> Unit,
                    text: (String) -> Unit = {}, end: (String) -> Unit = {}) {
        val parser = runCatching { Xml.newPullParser() }.getOrNull()
            ?: XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        parser.setInput(bytes.inputStream(), null)
        var depth = 0
        var elements = 0
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.END_DOCUMENT -> {
                    require(depth == 0 && elements > 0) { "Incomplete XML document" }
                    return
                }
                XmlPullParser.DOCDECL -> error("DTD forbidden")
                XmlPullParser.START_TAG -> {
                    require(++depth <= 64 && ++elements <= 500_000) { "XML too complex" }
                    start(parser.name.substringAfter(':'), Attributes(parser))
                }
                XmlPullParser.END_TAG -> { end(parser.name.substringAfter(':')); depth-- }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.IGNORABLE_WHITESPACE -> text(parser.text.orEmpty())
                XmlPullParser.ENTITY_REF -> text(parser.text ?: error("Unresolved XML entity"))
            }
        }
    }
}

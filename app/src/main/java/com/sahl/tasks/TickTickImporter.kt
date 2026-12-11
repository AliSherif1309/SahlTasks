package com.sahl.tasks

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID

/**
 * Pure-JVM importer for TickTick's official backup CSV ("Settings → Backup & Restore → Generate backup").
 *
 * The file starts with metadata lines (`"Date: …"`, `"Version: …"`, a multi-line quoted `"Status: …"`
 * legend) before the real header row that contains `Title` and `List Name`. Parsing is RFC 4180:
 * quoted fields may contain commas, newlines and escaped `""` quotes.
 *
 * Re-importing the same file updates the same tasks instead of duplicating them: task / checklist ids
 * are derived from TickTick's `taskId` (name-based UUIDs).
 */
object TickTickImporter {
    private val INBOX_NAMES = setOf("", "inbox", "صندوق الوارد", "الوارد")
    private val contentBreaks = Regex("\\r\\n|[\\r\\n\\u2028\\u2029]")
    private val checklistMarkers = Regex("[▫▪]")

    data class Result(
        val newLists: List<TaskList>,
        val tasks: List<Task>,
        val checklistItems: List<ChecklistItem>,
        val skippedRows: Int,
        val unparsedRepeats: Int = 0,
    )

    class ImportException(msg: String) : Exception(msg)

    // ------------------------------------------------------------------ RFC 4180

    fun parseCsv(input: String): List<List<String>> = parseCsv(input, keepQuotedCr = false)

    private fun parseCsv(input: String, keepQuotedCr: Boolean): List<List<String>> {
        val text = input.removePrefix("\uFEFF")
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var fieldStarted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                } else if (c == '\r') {
                    val isCrLf = i + 1 < text.length && text[i + 1] == '\n'
                    field.append(if (keepQuotedCr && !isCrLf) '\r' else '\n')
                    if (isCrLf) i++
                } else field.append(c)
            } else when (c) {
                '"' -> if (field.isEmpty() && !fieldStarted) { quoted = true; fieldStarted = true } else field.append(c)
                ',' -> { row.add(field.toString()); field.setLength(0); fieldStarted = false }
                '\r', '\n' -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(field.toString()); field.setLength(0); fieldStarted = false
                    rows.add(row); row = ArrayList()
                }
                else -> { field.append(c); fieldStarted = true }
            }
            i++
        }
        if (field.isNotEmpty() || fieldStarted || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows.filterNot { r -> r.size == 1 && r[0].isEmpty() }
    }

    // ------------------------------------------------------------------ mapping

    /** TickTick priority 0 none, 1 low, 3 medium, 5 high → 0..3. */
    fun mapPriority(raw: String): Int = when (raw.trim()) {
        "1" -> 1; "3" -> 2; "5" -> 3; else -> 0
    }

    /** Status 0 = normal; 1 (completed), 2 (archived/completed), and -1 (won't do) are closed. */
    fun isCompletedStatus(raw: String): Boolean = raw.trim().let { it == "1" || it == "2" || it == "-1" }

    /** Normalize TickTick variants while retaining calendar selectors and finite limits. */
    fun parseRepeat(raw: String): String {
        var rule = raw.trim().trim('"').trim().uppercase(java.util.Locale.ROOT)
        val completion = rule.startsWith("TRIGGER:")
        rule = rule.removePrefix("RRULE:").removePrefix("TRIGGER:").removePrefix("ERULE:")
        if (rule in setOf("DAILY", "WEEKLY", "MONTHLY", "YEARLY")) return "$rule:1"
        val fields = linkedMapOf<String, String>()
        val supported = setOf("FREQ", "INTERVAL", "BYDAY", "BYMONTHDAY", "BYMONTH", "COUNT", "UNTIL")
        for (part in rule.split(';')) {
            if (part.isBlank()) continue
            val pair = part.split('=', limit = 2).map { it.trim() }
            if (pair.size != 2) return ""
            val key = if (pair[0] == "CYCLE") "FREQ" else pair[0]
            if (key !in supported) continue // WKST and TickTick vendor hints are optional.
            if (fields.put(key, pair[1]) != null) return ""
        }
        val freq = when (val value = fields["FREQ"]) {
            "DAY" -> "DAILY"; "WEEK" -> "WEEKLY"; "MONTH" -> "MONTHLY"; "YEAR" -> "YEARLY"
            else -> value
        }?.takeIf { it in setOf("DAILY", "WEEKLY", "MONTHLY", "YEARLY") } ?: return ""
        val every = (fields["INTERVAL"] ?: "1").toIntOrNull()?.takeIf { it in 1..9999 } ?: return ""
        fields["FREQ"] = freq
        fields["INTERVAL"] = every.toString()
        fields["BYMONTHDAY"]?.let { value ->
            if (freq !in setOf("MONTHLY", "YEARLY") || value.split(',').any {
                val day = it.toIntOrNull(); day == null || day == 0 || day !in -31..31
            }) return ""
        }
        fields["BYMONTH"]?.let { value ->
            if (freq != "YEARLY" || value.toIntOrNull()?.takeIf { it in 1..12 } == null) return ""
        }
        fields["BYDAY"]?.let { value ->
            if (freq !in setOf("WEEKLY", "MONTHLY") || value.split(',').any {
                !Regex("([+-]?[1-5])?(MO|TU|WE|TH|FR|SA|SU)").matches(it) ||
                    (freq == "WEEKLY" && it.length != 2)
            }) return ""
        }
        fields["COUNT"]?.let { if (it.toIntOrNull()?.takeIf { n -> n > 0 } == null) return "" }
        fields["UNTIL"]?.let { if (RecurrenceEngine.untilDay(it) == null) return "" }
        if (completion) fields["FROMCOMPLETION"] = "1"
        if (fields.keys.any { it in setOf("BYMONTHDAY", "BYMONTH", "COUNT", "UNTIL") } ||
            (freq == "MONTHLY" && fields.containsKey("BYDAY")) ||
            (completion && fields.containsKey("BYDAY"))) {
            return "RRULE:" + fields.entries.joinToString(";") { "${it.key}=${it.value}" }
        }
        if (completion) return "AFTER_COMPLETE:$every" + mapOf("DAILY" to "D", "WEEKLY" to "W", "MONTHLY" to "M", "YEARLY" to "Y")[freq]
        val names = mapOf("MO" to "MON", "TU" to "TUE", "WE" to "WED", "TH" to "THU", "FR" to "FRI", "SA" to "SAT", "SU" to "SUN")
        val days = fields["BYDAY"]?.split(',')?.distinct()?.joinToString(",") { names.getValue(it) }
        return "$freq:$every" + (days?.let { ":$it" } ?: "")
    }

    private val TT_FORMAT: DateTimeFormatter = DateTimeFormatterBuilder()
        .appendPattern("yyyy-MM-dd'T'HH:mm:ss")
        .optionalStart().appendPattern("[.SSS]").optionalEnd()
        .appendPattern("[XXX][XX][X]")
        .toFormatter()

    private fun parseInstant(raw: String): OffsetDateTime? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return try { OffsetDateTime.parse(s, TT_FORMAT) } catch (_: Exception) {
            try { OffsetDateTime.parse(s) } catch (_: Exception) { null }
        }
    }

    /** Returns (epochDay, minuteOfDay-or-null) in [zone]; all-day tasks carry no time. */
    fun parseDue(raw: String, allDay: Boolean, zone: ZoneId): Pair<Long, Int?>? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val odt = parseInstant(s)
        if (odt == null) {
            return try { LocalDate.parse(s.take(10)).toEpochDay() to null } catch (_: Exception) {
                try { LocalDateTime.parse(s).let { it.toLocalDate().toEpochDay() to it.hour * 60 + it.minute } } catch (_: Exception) { null }
            }
        }
        val local = odt.atZoneSameInstant(zone)
        val minute = local.hour * 60 + local.minute
        return local.toLocalDate().toEpochDay() to (if (allDay) null else minute)
    }

    private fun parseMillis(raw: String): Long = parseInstant(raw)?.toInstant()?.toEpochMilli() ?: 0L

    private fun zoneOf(raw: String, fallback: ZoneId): ZoneId =
        raw.trim().takeIf { it.isNotEmpty() }?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallback

    data class ChecklistLine(val text: String, val done: Boolean)

    private data class ChecklistPrefix(val length: Int, val done: Boolean)
    private data class ChecklistGroup(val id: String, val items: List<ChecklistLine>)

    private fun checklistPrefix(line: String): ChecklistPrefix? = when {
        line.startsWith("▫") -> ChecklistPrefix(1, false)
        line.startsWith("▪") -> ChecklistPrefix(1, true)
        line.startsWith("- [ ]") || line.startsWith("* [ ]") -> ChecklistPrefix(5, false)
        line.startsWith("- [x]", true) || line.startsWith("* [x]", true) -> ChecklistPrefix(5, true)
        else -> null
    }

    /** An unmarked prefix keeps the state of the item it came from. */
    internal fun splitChecklistMarkers(text: String, leadingDone: Boolean): List<ChecklistLine> = buildList {
        var start = 0
        var done = leadingDone
        fun addSegment(end: Int) {
            val segment = text.substring(start, end).trim()
            if (segment.isNotEmpty()) add(ChecklistLine(segment, done))
        }
        for (marker in checklistMarkers.findAll(text)) {
            addSegment(marker.range.first)
            start = marker.range.last + 1
            done = marker.value == "▪"
        }
        addSegment(text.length)
    }

    /**
     * Splits TickTick `Content` into notes and checklist lines. TickTick exports checklist items as
     * `▫text` (open) / `▪text` (done); Markdown `- [ ]` / `- [x]` lines are accepted too.
     */
    fun splitContent(content: String): Pair<String, List<ChecklistLine>> {
        val (notes, groups) = readContent(content, "")
        return notes to groups.flatMap { it.items }
    }

    private fun readContent(content: String, taskKey: String): Pair<String, List<ChecklistGroup>> {
        val notes = ArrayList<String>()
        val groups = ArrayList<ChecklistGroup>()
        var legacyIndex = 0
        // v1.14 gave each LF-delimited checklist line one ID, even when it had embedded items.
        // Keep that ID for its first item and use the same child IDs as the database repair.
        for ((lineIndex, legacyLine) in content.replace("\r\n", "\n").split('\n').withIndex()) {
            val trimmed = legacyLine.trimStart()
            val legacyPrefix = checklistPrefix(trimmed)
            val groupId = if (legacyPrefix != null && trimmed.substring(legacyPrefix.length).isNotBlank()) {
                stableId("item", "$taskKey#${legacyIndex++}")
            } else {
                stableId("inline", "$taskKey#$lineIndex")
            }
            val items = buildList {
                for (line in legacyLine.split(contentBreaks)) {
                    val text = line.trimStart()
                    val prefix = checklistPrefix(text)
                    when {
                        prefix != null -> addAll(splitChecklistMarkers(text.substring(prefix.length), prefix.done))
                        checklistMarkers.containsMatchIn(text) -> addAll(splitChecklistMarkers(text, leadingDone = false))
                        else -> notes.add(line)
                    }
                }
            }
            if (items.isNotEmpty()) groups.add(ChecklistGroup(groupId, items))
        }
        return notes.joinToString("\n").trim('\n', ' ') to groups
    }

    private fun stableId(kind: String, key: String) = UUID.nameUUIDFromBytes("ticktick:$kind:$key".toByteArray(Charsets.UTF_8)).toString()

    /**
     * @param existingLists current (non-deleted) lists; matched case-insensitively by name.
     * @param zone fallback time zone when a row has no valid `Timezone`.
     */
    fun import(
        csv: String,
        existingLists: List<TaskList>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        newId: () -> String = Ids::uuid,
    ): Result {
        val rows = parseCsv(csv, keepQuotedCr = true)
        val headerIndex = rows.indexOfFirst { r -> r.any { it.trim().equals("Title", true) } && r.any { it.trim().equals("List Name", true) } }
        if (headerIndex < 0) throw ImportException("Not a TickTick backup: header row with Title / List Name not found")
        val header = rows[headerIndex].map { it.trim() }
        fun col(name: String) = header.indexOfFirst { it.equals(name, ignoreCase = true) }
        val cList = col("List Name"); val cTitle = col("Title"); val cContent = col("Content"); val cTags = col("Tags")
        val cDue = col("Due Date"); val cAllDay = col("Is All Day"); val cPriority = col("Priority"); val cStatus = col("Status")
        val cCreated = col("Created Time"); val cCompleted = col("Completed Time"); val cOrder = col("Order")
        val cTz = col("Timezone"); val cTaskId = col("taskId"); val cParent = col("parentId"); val cRepeat = col("Repeat")
        fun List<String>.at(i: Int) = if (i in indices) this[i] else ""

        val listsByName = existingLists.filter { it.deletedAt == 0L }.associateBy { it.name.trim().lowercase() }.toMutableMap()
        val newLists = ArrayList<TaskList>()
        var nextListOrder = (existingLists.maxOfOrNull { it.sortOrder } ?: 0) + 1
        fun listIdFor(rawName: String): String? {
            val name = rawName.trim()
            if (name.lowercase() in INBOX_NAMES) return null
            listsByName[name.lowercase()]?.let { return it.id }
            val l = TaskList(newId(), name, LIST_COLORS[newLists.size % LIST_COLORS.size], nextListOrder++, now)
            newLists += l; listsByName[name.lowercase()] = l
            return l.id
        }

        data class Row(val r: List<String>, val index: Int)
        val data = rows.drop(headerIndex + 1).mapIndexed { i, r -> Row(r, i) }
        var skipped = 0
        var unparsedRepeats = 0
        val valid = data.filter { (r, _) ->
            val ok = r.at(cTitle).isNotBlank() || r.at(cContent).isNotBlank()
            if (!ok) skipped++
            ok
        }
        val keyOf = valid.associate { row -> row.index to row.r.at(cTaskId).trim().ifEmpty { "row${row.index}" } }
        val ids = valid.map { keyOf[it.index] }.toSet()
        val (subRows, mainRows) = valid.partition { row -> row.r.at(cParent).trim().let { it.isNotEmpty() && it in ids } }

        val tasks = ArrayList<Task>()
        val items = ArrayList<ChecklistItem>()
        val itemCount = HashMap<String, Int>()
        for (row in mainRows) {
            val r = row.r
            val key = keyOf[row.index]!!
            val id = stableId("task", key)
            val (notes, checklist) = readContent(r.at(cContent), key)
            val tz = zoneOf(r.at(cTz), zone)
            val allDay = r.at(cAllDay).trim().let { it.isEmpty() || it.equals("true", true) }
            val due = parseDue(r.at(cDue), allDay, tz)
            val completed = isCompletedStatus(r.at(cStatus))
            val created = parseMillis(r.at(cCreated)).takeIf { it > 0 } ?: now
            val repeat = parseRepeat(r.at(cRepeat))
            if (r.at(cRepeat).isNotBlank() && repeat.isBlank()) unparsedRepeats++
            tasks += Task(
                id = id, listId = listIdFor(r.at(cList)), title = r.at(cTitle).trim().ifEmpty { notes.lineSequence().first().take(80) },
                notes = notes, dueDateEpochDay = due?.first, dueTimeMin = due?.second, priority = mapPriority(r.at(cPriority)),
                isCompleted = completed, completedAt = if (completed) (parseMillis(r.at(cCompleted)).takeIf { it > 0 } ?: now) else 0,
                sortOrder = r.at(cOrder).trim().toLongOrNull() ?: row.index.toLong(), tagsCsv = Tags.join(r.at(cTags).split(',')),
                createdAt = created, updatedAt = now, recurrenceRule = repeat,
            )
            var order = 0
            for (group in checklist) {
                group.items.forEachIndexed { index, line ->
                    val itemId = if (index == 0) group.id else Ids.checklistRepairChild(group.id, index)
                    items += ChecklistItem(itemId, id, line.text, line.done, order++.toLong(), now)
                }
            }
            itemCount[id] = order
        }
        // Subtasks become checklist items of their parent, in TickTick's order.
        for (row in subRows.sortedBy { it.r.at(cOrder).trim().toLongOrNull() ?: it.index.toLong() }) {
            val parentId = stableId("task", row.r.at(cParent).trim())
            if (tasks.none { it.id == parentId }) { skipped++; continue }
            val n = itemCount[parentId] ?: 0
            itemCount[parentId] = n + 1
            val text = row.r.at(cTitle).trim().ifEmpty { row.r.at(cContent).trim() }
            items += ChecklistItem(stableId("sub", keyOf[row.index]!!), parentId, text, isCompletedStatus(row.r.at(cStatus)), n.toLong(), now)
        }
        return Result(newLists, tasks, items, skipped, unparsedRepeats)
    }
}

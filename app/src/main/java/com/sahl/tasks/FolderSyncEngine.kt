package com.sahl.tasks

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-JVM folder-sync core (no Android types) so it is fully unit-testable.
 *
 * Each device writes ONLY its own `sahl_tasks_<deviceId>.json` snapshot into a shared folder. To sync,
 * a device reads every snapshot in the folder and merges them with its local data using a deterministic
 * per-record Last-Write-Wins rule:
 *
 *  1. highest `updatedAt` wins;
 *  2. tie → lexicographically higher `deviceId` (of the snapshot that holds the copy) wins;
 *  3. still tied → a tombstone wins, then the canonical JSON text decides (full determinism).
 *
 * Tombstones (`deletedAt > 0`) are ordinary records with a fresh `updatedAt`, so they beat older edits
 * and are always kept in the merged output so that deletions never resurrect.
 */
object FolderSyncEngine {
    const val FILE_PREFIX = "sahl_tasks_"
    const val FILE_SUFFIX = ".json"
    private val FILE_RE = Regex("^sahl_tasks_([A-Za-z0-9_-]{1,64})\\.json$")

    fun fileNameFor(deviceId: String) = "$FILE_PREFIX$deviceId$FILE_SUFFIX"

    /** Returns the device id encoded in a snapshot file name, or null if the name is not ours. */
    fun deviceIdFromFileName(name: String): String? = FILE_RE.matchEntire(name)?.groupValues?.get(1)

    // ------------------------------------------------------------------ JSON codec

    fun toJson(s: Snapshot): String = toJsonObject(s).toString()

    fun toJsonObject(s: Snapshot): JSONObject = JSONObject().apply {
        put("schemaVersion", s.schemaVersion)
        put("appId", s.appId)
        put("deviceId", s.deviceId)
        put("exportedAt", s.exportedAt)
        put("lists", JSONArray().apply { s.lists.forEach { put(listJson(it)) } })
        put("tasks", JSONArray().apply { s.tasks.forEach { put(taskJson(it)) } })
        put("checklistItems", JSONArray().apply { s.checklistItems.forEach { put(itemJson(it)) } })
        put("habits", JSONArray().apply { s.habits.forEach { put(habitJson(it)) } })
        put("habitLogs", JSONArray().apply { s.habitLogs.forEach { put(logJson(it)) } })
    }

    fun listJson(l: TaskList) = JSONObject().apply {
        put("id", l.id); put("name", l.name); put("colorHex", l.colorHex); put("sortOrder", l.sortOrder)
        put("updatedAt", l.updatedAt); put("deletedAt", l.deletedAt)
    }

    internal fun remindersJson(task: Task) = JSONArray().apply {
        task.reminderChoices().filter { it != TaskReminder.BeforeDue(task.reminderOffsetMin) }.forEach { reminder ->
            put(JSONObject().apply {
                when (reminder) {
                    is TaskReminder.BeforeDue -> put("minutesBeforeDue", reminder.minutes)
                    is TaskReminder.Exact -> put("at", reminder.at)
                }
            })
        }
    }

    internal fun readReminders(array: JSONArray?): List<TaskReminder> {
        if (array == null) return emptyList()
        val reminders = linkedSetOf<TaskReminder>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val at = item.optLong("at", -1)
            val offset = item.optInt("minutesBeforeDue", -1)
            when {
                at > 0 -> reminders.add(TaskReminder.Exact(at))
                offset >= 0 -> reminders.add(TaskReminder.BeforeDue(offset))
            }
            if (reminders.size == MAX_TASK_REMINDERS) break
        }
        return reminders.toList()
    }

    internal fun imagePathsJson(task: Task): JSONArray = JSONArray().apply {
        ImageNames.sanitize(task.imagePaths).forEach { put(it) }
    }

    internal fun readImagePaths(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val names = buildList {
            for (index in 0 until array.length()) {
                val raw = array.optString(index, "").trim()
                if (raw.isNotEmpty()) add(raw)
            }
        }
        return ImageNames.sanitize(names)
    }

    fun taskJson(t: Task) = JSONObject().apply {
        put("id", t.id); put("listId", t.listId ?: JSONObject.NULL); put("title", t.title); put("notes", t.notes)
        put("dueDateEpochDay", t.dueDateEpochDay ?: JSONObject.NULL); put("dueTimeMin", t.dueTimeMin ?: JSONObject.NULL)
        put("priority", t.priority); put("isCompleted", t.isCompleted); put("completedAt", t.completedAt)
        put("sortOrder", t.sortOrder); put("tagsCsv", t.tagsCsv); put("createdAt", t.createdAt)
        put("updatedAt", t.updatedAt); put("deletedAt", t.deletedAt); put("trashedAt", t.trashedAt)
        put("reminderOffsetMin", t.reminderOffsetMin)
        put("recurrenceRule", t.recurrenceRule)
        put("prayerAnchor", t.prayerAnchor)
        put("extraReminders", remindersJson(t))
        put("isPinnedNotification", t.isPinnedNotification)
        put("isPinnedToTop", t.isPinnedToTop)
        put("constantAlertIntervalMin", t.constantAlertIntervalMin.validAlertInterval())
        put("imagePaths", imagePathsJson(t))
    }

    fun itemJson(i: ChecklistItem) = JSONObject().apply {
        put("id", i.id); put("taskId", i.taskId); put("text", i.text); put("isDone", i.isDone)
        put("sortOrder", i.sortOrder); put("updatedAt", i.updatedAt); put("deletedAt", i.deletedAt)
    }

    internal fun readHabitReminderTimes(array: JSONArray?): List<Int> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull {
            array.optInt(it, -1).takeIf { minutes -> minutes in 0..1439 }
        }

    fun habitJson(h: Habit) = JSONObject().apply {
        put("id", h.id); put("name", h.name); put("notes", h.notes); put("frequencyType", h.frequencyType.name)
        put("weekdaysCsv", h.weekdaysCsv); put("weeklyTarget", h.weeklyTarget); put("goalType", h.goalType.name)
        put("targetCount", h.targetCount); put("unitLabel", h.unitLabel); put("colorHex", h.colorHex)
        val reminders = h.reminderTimes()
        put("reminderTimeMin", reminders.firstOrNull() ?: JSONObject.NULL)
        put("extraReminderTimes", JSONArray(reminders.drop(1)))
        put("prayerAnchor", h.prayerAnchor)
        put("isArchived", h.isArchived); put("sortOrder", h.sortOrder); put("createdAt", h.createdAt)
        put("updatedAt", h.updatedAt); put("deletedAt", h.deletedAt)
        put("promptNoteOnCheckIn", h.promptNoteOnCheckIn)
    }
    fun logJson(l: HabitLog) = JSONObject().apply {
        put("id", l.id); put("habitId", l.habitId); put("epochDay", l.epochDay); put("value", l.value)
        put("note", l.note); put("updatedAt", l.updatedAt); put("deletedAt", l.deletedAt)
    }

    /** Thrown for structurally invalid snapshots (wrong app, schema or missing fields). */
    class InvalidSnapshot(msg: String) : Exception(msg)

    /** Strict parse; throws [InvalidSnapshot] (or JSON errors wrapped in it) on any problem. */
    fun parseStrict(text: String): Snapshot {
        val o = try { JSONObject(text) } catch (e: Exception) { throw InvalidSnapshot("Not JSON: ${e.message}") }
        val appId = o.optString("appId")
        if (appId != Snapshot.APP_ID) throw InvalidSnapshot("Wrong appId: $appId")
        val schema = o.optInt("schemaVersion", -1)
        if (schema !in 1..Snapshot.SCHEMA_VERSION) throw InvalidSnapshot("Unsupported schemaVersion: $schema")
        try {
            val lists = o.getJSONArray("lists").objects().map { j ->
                TaskList(
                    id = j.reqId(), name = j.getString("name"), colorHex = j.optString("colorHex", DEFAULT_LIST_COLOR),
                    sortOrder = j.optLong("sortOrder"), updatedAt = j.getLong("updatedAt"), deletedAt = j.optLong("deletedAt"),
                )
            }
            val tasks = o.getJSONArray("tasks").objects().map { j ->
                val task = Task(
                    id = j.reqId(), listId = j.optNullableString("listId"), title = j.getString("title"),
                    notes = j.optString("notes", ""), dueDateEpochDay = j.optNullableLong("dueDateEpochDay"),
                    dueTimeMin = j.optNullableLong("dueTimeMin")?.toInt()?.takeIf { it in 0..1439 },
                    priority = j.optInt("priority").coerceIn(0, 3), isCompleted = j.optBoolean("isCompleted"),
                    completedAt = j.optLong("completedAt"), sortOrder = j.optLong("sortOrder"), tagsCsv = j.optString("tagsCsv", ""),
                    createdAt = j.optLong("createdAt"), updatedAt = j.getLong("updatedAt"), deletedAt = j.optLong("deletedAt"),
                    trashedAt = j.optLong("trashedAt"),
                    reminderOffsetMin = j.optInt("reminderOffsetMin", -1).coerceAtLeast(-1),
                    recurrenceRule = j.optNullableString("recurrenceRule").orEmpty(),
                    prayerAnchor = j.optNullableString("prayerAnchor").orEmpty(),
                    extraReminders = readReminders(j.optJSONArray("extraReminders")),
                    isPinnedNotification = j.optBoolean("isPinnedNotification"),
                    isPinnedToTop = j.optBoolean("isPinnedToTop"),
                    constantAlertIntervalMin = j.optInt("constantAlertIntervalMin").validAlertInterval(),
                    imagePaths = readImagePaths(j.optJSONArray("imagePaths")),
                )
                task.copy(extraReminders = task.reminderChoices().filter { it != TaskReminder.BeforeDue(task.reminderOffsetMin) })
            }
            val items = o.getJSONArray("checklistItems").objects().map { j ->
                ChecklistItem(
                    id = j.reqId(), taskId = j.getString("taskId"), text = j.optString("text", ""), isDone = j.optBoolean("isDone"),
                    sortOrder = j.optLong("sortOrder"), updatedAt = j.getLong("updatedAt"), deletedAt = j.optLong("deletedAt"),
                )
            }
            val habits = (o.optJSONArray("habits") ?: JSONArray()).objects().map { j ->
                Habit(j.reqId(), j.getString("name"), j.optString("notes", ""), HabitFrequency.valueOf(j.getString("frequencyType")),
                    j.optString("weekdaysCsv", ""), j.optInt("weeklyTarget", 1), HabitGoal.valueOf(j.getString("goalType")),
                    j.optInt("targetCount", 1), j.optString("unitLabel", ""), j.optString("colorHex", DEFAULT_LIST_COLOR),
                    j.optInt("reminderTimeMin", -1).takeIf { it in 0..1439 }, j.optString("prayerAnchor", ""), j.optBoolean("isArchived"),
                    j.optLong("sortOrder"), j.optLong("createdAt"), j.getLong("updatedAt"), j.optLong("deletedAt"),
                    readHabitReminderTimes(j.optJSONArray("extraReminderTimes")),
                    promptNoteOnCheckIn = j.optBoolean("promptNoteOnCheckIn", false)).let { it.withReminderTimes(it.reminderTimes()) }
            }
            val logs = (o.optJSONArray("habitLogs") ?: JSONArray()).objects().map { j ->
                val note = if (!j.has("note") || j.isNull("note")) "" else j.getString("note")
                HabitLog(j.getString("habitId"), j.getLong("epochDay"), j.getInt("value"), note,
                    j.getLong("updatedAt"), j.optLong("deletedAt")).also { if (j.reqId() != it.id) throw InvalidSnapshot("Invalid habit log id") }
            }
            return Snapshot(
                deviceId = o.optString("deviceId", ""), exportedAt = o.optLong("exportedAt"),
                lists = lists, tasks = tasks, checklistItems = items, habits = habits, habitLogs = logs,
            )
        } catch (e: InvalidSnapshot) {
            throw e
        } catch (e: Exception) {
            throw InvalidSnapshot("Malformed snapshot: ${e.message}")
        }
    }

    /** Lenient parse for sync: malformed / partial / foreign files simply yield null and are skipped. */
    fun parseOrNull(text: String): Snapshot? = try { parseStrict(text) } catch (_: Exception) { null }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.reqId(): String = getString("id").also { if (it.isBlank()) throw InvalidSnapshot("Blank id") }
    private fun JSONObject.optNullableString(k: String): String? = if (!has(k) || isNull(k)) null else getString(k).ifBlank { null }
    private fun JSONObject.optNullableLong(k: String): Long? = if (!has(k) || isNull(k)) null else getLong(k)

    // ------------------------------------------------------------------ merge

    /** Records whose merged winner differs from the local copy (to be written into the local DB). */
    data class MergeResult(
        val merged: Snapshot,
        val changedLists: List<TaskList>,
        val changedTasks: List<Task>,
        val changedItems: List<ChecklistItem>,
        val changedHabits: List<Habit>,
        val changedLogs: List<HabitLog>,
    ) {
        val changed: Boolean get() = changedLists.isNotEmpty() || changedTasks.isNotEmpty() || changedItems.isNotEmpty() || changedHabits.isNotEmpty() || changedLogs.isNotEmpty()
    }

    private class Candidate<T>(val record: T, val deviceId: String, val updatedAt: Long, val deletedAt: Long, val canon: String)

    private fun <T> pick(a: Candidate<T>, b: Candidate<T>): Candidate<T> {
        if (a.updatedAt != b.updatedAt) return if (a.updatedAt > b.updatedAt) a else b
        val d = a.deviceId.compareTo(b.deviceId)
        if (d != 0) return if (d > 0) a else b
        val aDel = a.deletedAt > 0; val bDel = b.deletedAt > 0
        if (aDel != bDel) return if (aDel) a else b
        return if (a.canon >= b.canon) a else b
    }

    private fun <T> mergeKind(
        local: List<T>, localDevice: String, remotes: List<Snapshot>,
        select: (Snapshot) -> List<T>, id: (T) -> String, upd: (T) -> Long, del: (T) -> Long, canon: (T) -> String,
    ): Pair<List<T>, List<T>> {
        val winners = LinkedHashMap<String, Candidate<T>>()
        fun offer(r: T, dev: String) {
            val c = Candidate(r, dev, upd(r), del(r), canon(r))
            val prev = winners[id(r)]
            winners[id(r)] = if (prev == null) c else pick(prev, c)
        }
        local.forEach { offer(it, localDevice) }
        remotes.forEach { s -> select(s).forEach { offer(it, s.deviceId) } }
        val localById = local.associateBy(id)
        val merged = winners.values.map { it.record }
        val changed = merged.filter { localById[id(it)] != it }
        return merged to changed
    }

    /**
     * Merges [local] with any number of [remotes] (other devices' snapshots, possibly including this
     * device's own stale file). Order of [remotes] never affects the result.
     */
    fun merge(local: Snapshot, remotes: List<Snapshot>, now: Long = System.currentTimeMillis()): MergeResult {
        val valid = remotes.filter { it.appId == Snapshot.APP_ID && it.schemaVersion in 1..Snapshot.SCHEMA_VERSION }
        val (lists, cl) = mergeKind(local.lists, local.deviceId, valid, { it.lists }, { it.id }, { it.updatedAt }, { it.deletedAt },
            { listJson(it).toString() })
        val (tasks, ct) = mergeKind(local.tasks, local.deviceId, valid, { it.tasks }, { it.id }, { it.updatedAt }, { it.deletedAt },
            { taskJson(it).toString() })
        val (items, ci) = mergeKind(local.checklistItems, local.deviceId, valid, { it.checklistItems }, { it.id }, { it.updatedAt },
            { it.deletedAt }, { itemJson(it).toString() })
        val (habits, ch) = mergeKind(local.habits, local.deviceId, valid, { it.habits }, { it.id }, { it.updatedAt }, { it.deletedAt }, { habitJson(it).toString() })
        val (logs, cg) = mergeKind(local.habitLogs, local.deviceId, valid, { it.habitLogs }, { it.id }, { it.updatedAt }, { it.deletedAt }, { logJson(it).toString() })
        val merged = Snapshot(local.deviceId, now, lists.sortedBy { it.id }, tasks.sortedBy { it.id }, items.sortedBy { it.id }, habits = habits.sortedBy { it.id }, habitLogs = logs.sortedBy { it.id })
        return MergeResult(merged, cl, ct, ci, ch, cg)
    }
}

package com.sahl.tasks

import org.json.JSONArray
import org.json.JSONObject

/**
 * Full JSON backup / restore format (`sahl-tasks-backup.json`). It is the same document as a sync
 * snapshot, validated strictly on import: `appId == "com.sahl.tasks"`, `schemaVersion in 1..3`, all
 * required fields present, and checklist items / tasks referencing known parents.
 */
object TasksBackup {
    const val FILE_NAME = "sahl-tasks-backup.json"
    const val MIME = "application/json"
    /** Refuse absurdly large inputs before parsing (protects the UI from OOM on wrong files). */
    const val MAX_BYTES = 64L * 1024 * 1024

    class BackupException(msg: String, cause: Throwable? = null) : Exception(msg, cause)

    fun export(snapshot: Snapshot): String = FolderSyncEngine.toJsonObject(snapshot.copy(habits = snapshot.habits.map { it.withReminderTimes(it.reminderTimes()) })).apply {
        val tasks = getJSONArray("tasks")
        snapshot.tasks.forEachIndexed { index, task -> tasks.getJSONObject(index).put("focusMinutes", task.focusMinutes) }
        put("focusSessions", JSONArray().apply {
            snapshot.focusSessions.forEach { session ->
                put(JSONObject().put("id", session.id).put("epochDay", session.epochDay).put("minutes", session.minutes))
            }
        })
        put("taskTemplates", JSONArray().apply {
            snapshot.taskTemplates.forEach { template ->
                put(JSONObject().apply {
                    put("id", template.id)
                    put("name", template.name)
                    put("title", template.title)
                    put("notes", template.notes)
                    put("priority", template.priority)
                    put("listId", template.listId ?: JSONObject.NULL)
                    put("subtasksJson", JSONArray(template.subtasksJson))
                    put("defaultReminderOffsetMin", template.defaultReminderOffsetMin)
                    put("createdAt", template.createdAt)
                })
            }
        })
    }.toString(2)

    private fun readTemplates(document: JSONObject): List<TaskTemplate> {
        if (!document.has("taskTemplates")) return emptyList()
        val templates = document.getJSONArray("taskTemplates")
        return (0 until templates.length()).map { index ->
            val template = templates.getJSONObject(index)
            val items = template.getJSONArray("subtasksJson")
            require((0 until items.length()).all { items.get(it) is String })
            TaskTemplate(
                id = template.getString("id").also { require(it.isNotBlank()) },
                name = template.getString("name").also { require(it.isNotBlank()) },
                title = template.getString("title").also { require(it.isNotBlank()) },
                notes = template.optString("notes"),
                priority = template.optInt("priority").coerceIn(0, 3),
                listId = if (template.isNull("listId")) null else template.getString("listId"),
                subtasksJson = items.toString(),
                defaultReminderOffsetMin = template.optInt("defaultReminderOffsetMin", -1).coerceAtLeast(-1),
                createdAt = template.optLong("createdAt"),
            )
        }
    }

    private fun readFocusSessions(document: JSONObject): List<FocusSessionLog> {
        if (!document.has("focusSessions")) return emptyList()
        val sessions = document.getJSONArray("focusSessions")
        val ids = HashSet<String>()
        return (0 until sessions.length()).map { index ->
            val row = sessions.getJSONObject(index)
            val id = row.getString("id")
            val minutes = row.getInt("minutes")
            require(id.isNotBlank() && ids.add(id) && minutes > 0)
            FocusSessionLog(id, row.getLong("epochDay"), minutes)
        }
    }

    fun parse(text: String): Snapshot {
        if (text.isBlank()) throw BackupException("Empty file")
        val s = try { FolderSyncEngine.parseStrict(text) } catch (e: FolderSyncEngine.InvalidSnapshot) {
            throw BackupException(e.message ?: "Invalid backup", e)
        }
        val ids = HashSet<String>()
        (s.lists.map { it.id } + s.tasks.map { it.id } + s.checklistItems.map { it.id } + s.habits.map { it.id } + s.habitLogs.map { it.id }).forEach {
            if (!ids.add(it)) throw BackupException("Duplicate id: $it")
        }
        val taskIds = s.tasks.map { it.id }.toSet()
        s.checklistItems.firstOrNull { it.deletedAt == 0L && it.taskId !in taskIds }?.let {
            throw BackupException("Checklist item ${it.id} references a missing task")
        }
        val habitIds = s.habits.map { it.id }.toSet()
        s.habitLogs.firstOrNull { it.deletedAt == 0L && it.habitId !in habitIds }?.let {
            throw BackupException("Habit log ${it.id} references a missing habit")
        }
        val document = JSONObject(text)
        val templates = try {
            readTemplates(document)
        } catch (e: Exception) {
            throw BackupException("Invalid task templates", e)
        }
        if (templates.any { !ids.add(it.id) }) throw BackupException("Duplicate task template id")
        return try {
            val tasks = document.getJSONArray("tasks")
            val minutes = (0 until tasks.length()).associate { index ->
                val task = tasks.getJSONObject(index)
                task.getString("id") to task.optInt("focusMinutes").coerceAtLeast(0)
            }
            s.copy(tasks = s.tasks.map { it.copy(focusMinutes = minutes.getValue(it.id)) },
                habits = s.habits.map { it.withReminderTimes(it.reminderTimes()) },
                taskTemplates = templates, focusSessions = readFocusSessions(document))
        } catch (e: Exception) {
            throw BackupException("Invalid focus history", e)
        }
    }

    data class Summary(val lists: Int, val tasks: Int, val checklistItems: Int)

    fun summary(s: Snapshot) = Summary(
        s.lists.count { it.deletedAt == 0L },
        s.tasks.count { it.deletedAt == 0L },
        s.checklistItems.count { it.deletedAt == 0L },
    )

    /**
     * Turns a parsed backup into the records to write when restoring "replace everything": backup
     * records are re-stamped with [now] (so they win LWW on other synced devices) and every current
     * local record that is absent from the backup becomes a tombstone (so it disappears everywhere).
     */
    fun restorePlan(backup: Snapshot, current: Snapshot, now: Long): Snapshot {
        val bl = backup.lists.map { it.copy(updatedAt = now) }
        val bt = backup.tasks.map { it.copy(updatedAt = now) }
        val bi = backup.checklistItems.map { it.copy(updatedAt = now) }
        val keepL = bl.map { it.id }.toSet(); val keepT = bt.map { it.id }.toSet(); val keepI = bi.map { it.id }.toSet()
        val tl = current.lists.filter { it.id !in keepL && it.deletedAt == 0L }.map { it.copy(deletedAt = now, updatedAt = now) }
        val tt = current.tasks.filter { it.id !in keepT && it.deletedAt == 0L }.map { it.copy(deletedAt = now, updatedAt = now) }
        val ti = current.checklistItems.filter { it.id !in keepI && it.deletedAt == 0L }.map { it.copy(deletedAt = now, updatedAt = now) }
        val bh = backup.habits.map { it.withReminderTimes(it.reminderTimes()).copy(updatedAt = now) }
        val bg = backup.habitLogs.map { it.copy(updatedAt = now) }
        val keepH = bh.map { it.id }.toSet(); val keepG = bg.map { it.id }.toSet()
        val th = current.habits.filter { it.id !in keepH && it.deletedAt == 0L }.map { it.copy(deletedAt = now, updatedAt = now) }
        val tg = current.habitLogs.filter { it.id !in keepG && it.deletedAt == 0L }.map { it.copy(deletedAt = now, updatedAt = now) }
        return Snapshot(current.deviceId, now, bl + tl, bt + tt, bi + ti, habits = bh + th, habitLogs = bg + tg, taskTemplates = backup.taskTemplates,
            focusSessions = backup.focusSessions)
    }
}

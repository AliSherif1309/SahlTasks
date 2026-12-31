package com.sahl.tasks

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID

/**
 * Pure-JVM Firestore sync codec & last-write-wins merge engine matching the SahlTasks Web PWA schema:
 *
 * - `users/{uid}/tasks/{syncId}`:
 *   `{ id, title, notes, dueDate, dueTime, priority, completed, completedAt, recurrence, category, updatedAt, deleted }`
 * - `users/{uid}/habits/{syncId}`:
 *   `{ id, name, frequency, targetDays, reminderTime, color, archived, updatedAt, deleted }`
 * - `users/{uid}/habit_logs/{habitSyncId}_{yyyy-MM-dd}`:
 *   `{ habitId, date, completed, note, updatedAt, deleted }`
 *
 * Optional Android metadata fields are also written alongside the shared schema and preserved when a
 * remote Web PWA edit updates only the shared fields.
 */
object CloudSyncEngine {
    const val COLLECTION_USERS = "users"
    const val COLLECTION_TASKS = "tasks"
    const val COLLECTION_HABITS = "habits"
    const val COLLECTION_HABIT_LOGS = "habit_logs"

    private val TIME_RE = Regex("""^(\d{1,2}):(\d{2})(?::\d{2})?$""")
    private val ISO_DATE_RE = Regex("""^\d{4}-\d{2}-\d{2}$""")

    data class RemoteTask(
        val id: String,
        val title: String,
        val notes: String = "",
        val dueDateEpochDay: Long? = null,
        val dueTimeMin: Int? = null,
        val priority: Int = 0,
        val completed: Boolean = false,
        val completedAt: Long = 0L,
        val recurrence: String = "",
        val category: String = "",
        val updatedAt: Long = 0L,
        val deleted: Boolean = false,
        // Optional Android-preserving fields (null = omitted by Web PWA)
        val listId: String? = null,
        val hasListId: Boolean = false,
        val tagsCsv: String? = null,
        val sortOrder: Long? = null,
        val createdAt: Long? = null,
        val trashedAt: Long? = null,
        val reminderOffsetMin: Int? = null,
        val prayerAnchor: String? = null,
        val isPinnedToTop: Boolean? = null,
        val isPinnedNotification: Boolean? = null,
        val constantAlertIntervalMin: Int? = null,
        val imagePaths: List<String>? = null,
    )

    data class RemoteHabit(
        val id: String,
        val name: String,
        val frequency: HabitFrequency = HabitFrequency.DAILY,
        val targetDays: List<Int> = emptyList(),
        val reminderTimeMin: Int? = null,
        val color: String = DEFAULT_LIST_COLOR,
        val archived: Boolean = false,
        val updatedAt: Long = 0L,
        val deleted: Boolean = false,
        // Optional Android-preserving fields (null = omitted by Web PWA)
        val notes: String? = null,
        val weeklyTarget: Int? = null,
        val goalType: HabitGoal? = null,
        val targetCount: Int? = null,
        val unitLabel: String? = null,
        val prayerAnchor: String? = null,
        val sortOrder: Long? = null,
        val createdAt: Long? = null,
        val extraReminderTimes: List<Int>? = null,
        val promptNoteOnCheckIn: Boolean? = null,
    )

    data class RemoteHabitLog(
        val docId: String,
        val habitId: String,
        val epochDay: Long,
        val completed: Boolean,
        val note: String = "",
        val updatedAt: Long = 0L,
        val deleted: Boolean = false,
        val value: Int? = null,
    )

    data class MergePlan(
        val listsToSaveLocally: List<TaskList> = emptyList(),
        val tasksToSaveLocally: List<Task> = emptyList(),
        val habitsToSaveLocally: List<Habit> = emptyList(),
        val habitLogsToSaveLocally: List<HabitLog> = emptyList(),
        val tasksToPush: List<Pair<String, Map<String, Any?>>> = emptyList(),
        val habitsToPush: List<Pair<String, Map<String, Any?>>> = emptyList(),
        val habitLogsToPush: List<Pair<String, Map<String, Any?>>> = emptyList(),
    ) {
        val hasLocalChanges: Boolean
            get() = listsToSaveLocally.isNotEmpty() || tasksToSaveLocally.isNotEmpty() ||
                habitsToSaveLocally.isNotEmpty() || habitLogsToSaveLocally.isNotEmpty()
        val hasRemotePushes: Boolean
            get() = tasksToPush.isNotEmpty() || habitsToPush.isNotEmpty() || habitLogsToPush.isNotEmpty()
    }

    // ------------------------------------------------------------------ keys & formatting

    fun habitLogDocId(habitSyncId: String, epochDay: Long): String =
        "${habitSyncId}_${LocalDate.ofEpochDay(epochDay)}"

    fun parseHabitLogDocId(docId: String): Pair<String, Long>? {
        val sep = docId.lastIndexOf('_')
        if (sep <= 0 || sep >= docId.length - 1) return null
        val habitId = docId.substring(0, sep)
        val datePart = docId.substring(sep + 1)
        if (!ISO_DATE_RE.matches(datePart)) return null
        val epochDay = runCatching { LocalDate.parse(datePart).toEpochDay() }.getOrNull() ?: return null
        return habitId to epochDay
    }

    fun categoryListId(categoryName: String): String =
        UUID.nameUUIDFromBytes("sahl-tasks:category:${categoryName.trim().lowercase(Locale.ROOT)}".toByteArray(Charsets.UTF_8))
            .toString()

    fun formatDueDate(epochDay: Long?): String? = epochDay?.let { LocalDate.ofEpochDay(it).toString() }

    fun parseDueDate(raw: Any?): Long? = when (raw) {
        null -> null
        is Number -> {
            val v = raw.toLong()
            if (v >= 100_000_000L) Instant.ofEpochMilli(v).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
            else v
        }
        is String -> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) null
            else runCatching { LocalDate.parse(trimmed.take(10)).toEpochDay() }.getOrNull()
        }
        else -> null
    }

    fun formatTimeMin(minutes: Int?): String? =
        minutes?.takeIf { it in 0..1439 }?.let { String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60) }

    fun parseTimeMin(raw: Any?): Int? {
        return when (raw) {
            null -> null
            is Number -> raw.toInt().takeIf { it in 0..1439 }
            is String -> {
                val m = TIME_RE.matchEntire(raw.trim()) ?: return null
                val hour = m.groupValues[1].toIntOrNull() ?: return null
                val min = m.groupValues[2].toIntOrNull() ?: return null
                if (hour in 0..23 && min in 0..59) hour * 60 + min else null
            }
            else -> null
        }
    }

    fun parseEpochMs(raw: Any?): Long = when (raw) {
        null -> 0L
        is Number -> raw.toLong().coerceAtLeast(0L)
        is String -> {
            val s = raw.trim()
            s.toLongOrNull()?.coerceAtLeast(0L)
                ?: runCatching { Instant.parse(s).toEpochMilli().coerceAtLeast(0L) }.getOrDefault(0L)
        }
        else -> 0L
    }

    fun parsePriority(raw: Any?): Int = when (raw) {
        is Number -> raw.toInt().coerceIn(0, 3)
        is String -> when (raw.trim().lowercase(Locale.ROOT)) {
            "3", "high", "urgent" -> 3
            "2", "medium", "med" -> 2
            "1", "low" -> 1
            else -> 0
        }
        else -> 0
    }

    fun normalizeRecurrence(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("none", ignoreCase = true)) return ""
        return when (trimmed.lowercase(Locale.ROOT)) {
            "daily" -> "DAILY:1"
            "weekly" -> "WEEKLY:1"
            "monthly" -> "MONTHLY:1"
            "yearly" -> "YEARLY:1"
            else -> trimmed
        }
    }

    fun parseFrequency(raw: Any?, targetDays: List<Int>): HabitFrequency {
        val s = (raw as? String)?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (s) {
            "daily" -> HabitFrequency.DAILY
            "weekdays", "custom", "specific_days" -> HabitFrequency.WEEKDAYS
            "weekly", "weekly_target" -> HabitFrequency.WEEKLY_TARGET
            else -> if (targetDays.isNotEmpty() && targetDays.size < 7) HabitFrequency.WEEKDAYS else HabitFrequency.DAILY
        }
    }

    fun formatFrequency(freq: HabitFrequency): String = when (freq) {
        HabitFrequency.DAILY -> "daily"
        HabitFrequency.WEEKDAYS -> "weekdays"
        HabitFrequency.WEEKLY_TARGET -> "weekly"
    }

    fun parseTargetDays(raw: Any?): List<Int> {
        val nums: List<Int> = when (raw) {
            is List<*> -> raw.mapNotNull { item ->
                when (item) {
                    is Number -> item.toInt()
                    is String -> parseWeekdayToken(item)
                    else -> null
                }
            }
            is String -> raw.split(',').mapNotNull { parseWeekdayToken(it) }
            else -> emptyList()
        }
        return nums.map { if (it == 0) 7 else it }.filter { it in 1..7 }.distinct().sorted()
    }

    private fun parseWeekdayToken(token: String): Int? {
        val t = token.trim().uppercase(Locale.ROOT)
        t.toIntOrNull()?.let { return it }
        return when {
            t.startsWith("MON") -> 1
            t.startsWith("TUE") -> 2
            t.startsWith("WED") -> 3
            t.startsWith("THU") -> 4
            t.startsWith("FRI") -> 5
            t.startsWith("SAT") -> 6
            t.startsWith("SUN") -> 7
            else -> null
        }
    }

    internal fun effectiveUpdatedAt(updatedAt: Long, createdAt: Long = 0L, deletedAt: Long = 0L): Long =
        maxOf(updatedAt, createdAt, deletedAt)

    // ------------------------------------------------------------------ local -> Firestore maps

    fun taskToFirestoreMap(task: Task, listNameById: Map<String, String>): Map<String, Any?> {
        val deleted = task.deletedAt > 0L
        val updated = effectiveUpdatedAt(task.updatedAt, task.createdAt, task.deletedAt).coerceAtLeast(1L)
        return linkedMapOf(
            "id" to task.id,
            "title" to task.title,
            "notes" to task.notes,
            "dueDate" to formatDueDate(task.dueDateEpochDay),
            "dueTime" to formatTimeMin(task.dueTimeMin),
            "priority" to task.priority.coerceIn(0, 3),
            "completed" to task.isCompleted,
            "completedAt" to if (task.isCompleted && task.completedAt > 0L) task.completedAt else null,
            "recurrence" to task.recurrenceRule,
            "category" to (task.listId?.let { listNameById[it] } ?: ""),
            "updatedAt" to updated,
            "deleted" to deleted,
            // Android-preserving optional metadata
            "listId" to task.listId,
            "tagsCsv" to task.tagsCsv,
            "sortOrder" to task.sortOrder,
            "createdAt" to task.createdAt,
            "trashedAt" to task.trashedAt,
            "reminderOffsetMin" to task.reminderOffsetMin,
            "prayerAnchor" to task.prayerAnchor,
            "isPinnedToTop" to task.isPinnedToTop,
            "isPinnedNotification" to task.isPinnedNotification,
            "constantAlertIntervalMin" to task.constantAlertIntervalMin.validAlertInterval(),
            "imagePaths" to ImageNames.sanitize(task.imagePaths),
        )
    }

    fun habitToFirestoreMap(habit: Habit): Map<String, Any?> {
        val deleted = habit.deletedAt > 0L
        val updated = effectiveUpdatedAt(habit.updatedAt, habit.createdAt, habit.deletedAt).coerceAtLeast(1L)
        val reminders = habit.reminderTimes()
        val targetDays = when (habit.frequencyType) {
            HabitFrequency.DAILY -> listOf(1, 2, 3, 4, 5, 6, 7)
            HabitFrequency.WEEKDAYS -> HabitEngine.weekdaysOf(habit).sorted()
            HabitFrequency.WEEKLY_TARGET -> emptyList()
        }
        return linkedMapOf(
            "id" to habit.id,
            "name" to habit.name,
            "frequency" to formatFrequency(habit.frequencyType),
            "targetDays" to targetDays,
            "reminderTime" to formatTimeMin(reminders.firstOrNull()),
            "color" to habit.colorHex,
            "archived" to habit.isArchived,
            "updatedAt" to updated,
            "deleted" to deleted,
            // Android-preserving optional metadata
            "notes" to habit.notes,
            "weeklyTarget" to habit.weeklyTarget,
            "goalType" to habit.goalType.name,
            "targetCount" to habit.targetCount,
            "unitLabel" to habit.unitLabel,
            "prayerAnchor" to habit.prayerAnchor,
            "sortOrder" to habit.sortOrder,
            "createdAt" to habit.createdAt,
            "extraReminderTimes" to reminders.drop(1),
            "promptNoteOnCheckIn" to habit.promptNoteOnCheckIn,
        )
    }

    fun habitLogToFirestoreMap(log: HabitLog, habit: Habit?): Map<String, Any?> {
        val deleted = log.deletedAt > 0L
        val updated = effectiveUpdatedAt(log.updatedAt, 0L, log.deletedAt).coerceAtLeast(1L)
        val target = habit?.let { HabitEngine.targetCount(it) } ?: 1
        val completed = !deleted && log.value >= target
        return linkedMapOf(
            "habitId" to log.habitId,
            "date" to LocalDate.ofEpochDay(log.epochDay).toString(),
            "completed" to completed,
            "note" to log.note,
            "updatedAt" to updated,
            "deleted" to deleted,
            // Android-preserving optional metadata
            "value" to if (deleted) 0 else log.value.coerceAtLeast(0),
        )
    }

    // ------------------------------------------------------------------ Firestore maps -> remote models

    fun parseRemoteTask(docId: String, data: Map<String, Any?>): RemoteTask? {
        val id = (data["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: docId.trim()
        if (id.isEmpty()) return null
        val deleted = (data["deleted"] as? Boolean) ?: (parseEpochMs(data["deletedAt"]) > 0L)
        val title = (data["title"] as? String) ?: ""
        if (!deleted && title.isBlank()) return null
        val completed = (data["completed"] as? Boolean) ?: (data["isCompleted"] as? Boolean) ?: false
        val completedAt = if (completed) parseEpochMs(data["completedAt"]) else 0L
        val updatedAt = maxOf(parseEpochMs(data["updatedAt"]), parseEpochMs(data["deletedAt"]))
        val hasListId = data.containsKey("listId")
        val listId = (data["listId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        return RemoteTask(
            id = id,
            title = title,
            notes = (data["notes"] as? String) ?: "",
            dueDateEpochDay = parseDueDate(data["dueDate"] ?: data["dueDateEpochDay"]),
            dueTimeMin = parseTimeMin(data["dueTime"] ?: data["dueTimeMin"]),
            priority = parsePriority(data["priority"]),
            completed = completed,
            completedAt = completedAt,
            recurrence = normalizeRecurrence((data["recurrence"] ?: data["recurrenceRule"]) as? String),
            category = (data["category"] as? String)?.trim() ?: "",
            updatedAt = updatedAt,
            deleted = deleted,
            listId = listId,
            hasListId = hasListId,
            tagsCsv = data["tagsCsv"] as? String,
            sortOrder = (data["sortOrder"] as? Number)?.toLong(),
            createdAt = (data["createdAt"] as? Number)?.toLong(),
            trashedAt = (data["trashedAt"] as? Number)?.toLong(),
            reminderOffsetMin = (data["reminderOffsetMin"] as? Number)?.toInt()?.coerceAtLeast(-1),
            prayerAnchor = data["prayerAnchor"] as? String,
            isPinnedToTop = data["isPinnedToTop"] as? Boolean,
            isPinnedNotification = data["isPinnedNotification"] as? Boolean,
            constantAlertIntervalMin = (data["constantAlertIntervalMin"] as? Number)?.toInt()?.validAlertInterval(),
            imagePaths = (data["imagePaths"] as? List<*>)?.mapNotNull { it as? String }?.let { ImageNames.sanitize(it) },
        )
    }

    fun parseRemoteHabit(docId: String, data: Map<String, Any?>): RemoteHabit? {
        val id = (data["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: docId.trim()
        if (id.isEmpty()) return null
        val deleted = (data["deleted"] as? Boolean) ?: (parseEpochMs(data["deletedAt"]) > 0L)
        val name = (data["name"] as? String) ?: ""
        if (!deleted && name.isBlank()) return null
        val targetDays = parseTargetDays(data["targetDays"] ?: data["weekdaysCsv"])
        val frequency = parseFrequency(data["frequency"] ?: data["frequencyType"], targetDays)
        val color = (data["color"] ?: data["colorHex"])?.toString()?.trim()
            ?.takeIf { it.startsWith("#") && (it.length == 7 || it.length == 9) } ?: DEFAULT_LIST_COLOR
        val goalType = (data["goalType"] as? String)?.let { raw ->
            runCatching { HabitGoal.valueOf(raw.uppercase(Locale.ROOT)) }.getOrNull()
        }
        val extraReminders = (data["extraReminderTimes"] as? List<*>)?.mapNotNull { item ->
            parseTimeMin(item)
        }
        val updatedAt = maxOf(parseEpochMs(data["updatedAt"]), parseEpochMs(data["deletedAt"]))
        return RemoteHabit(
            id = id,
            name = name,
            frequency = frequency,
            targetDays = targetDays,
            reminderTimeMin = parseTimeMin(data["reminderTime"] ?: data["reminderTimeMin"]),
            color = color,
            archived = (data["archived"] as? Boolean) ?: (data["isArchived"] as? Boolean) ?: false,
            updatedAt = updatedAt,
            deleted = deleted,
            notes = data["notes"] as? String,
            weeklyTarget = (data["weeklyTarget"] as? Number)?.toInt()?.coerceAtLeast(1),
            goalType = goalType,
            targetCount = (data["targetCount"] as? Number)?.toInt()?.coerceAtLeast(1),
            unitLabel = data["unitLabel"] as? String,
            prayerAnchor = data["prayerAnchor"] as? String,
            sortOrder = (data["sortOrder"] as? Number)?.toLong(),
            createdAt = (data["createdAt"] as? Number)?.toLong(),
            extraReminderTimes = extraReminders,
            promptNoteOnCheckIn = data["promptNoteOnCheckIn"] as? Boolean,
        )
    }

    fun parseRemoteHabitLog(docId: String, data: Map<String, Any?>): RemoteHabitLog? {
        val parsedKey = parseHabitLogDocId(docId)
        val habitId = (data["habitId"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: parsedKey?.first ?: return null
        val epochDay = parseDueDate(data["date"]) ?: (data["epochDay"] as? Number)?.toLong() ?: parsedKey?.second ?: return null
        val deleted = (data["deleted"] as? Boolean) ?: (parseEpochMs(data["deletedAt"]) > 0L)
        val value = (data["value"] as? Number)?.toInt()?.coerceAtLeast(0)
        val completed = (data["completed"] as? Boolean) ?: ((value ?: 0) > 0 && !deleted)
        val note = (data["note"] as? String) ?: ""
        val updatedAt = maxOf(parseEpochMs(data["updatedAt"]), parseEpochMs(data["deletedAt"]))
        return RemoteHabitLog(
            docId = habitLogDocId(habitId, epochDay),
            habitId = habitId,
            epochDay = epochDay,
            completed = completed,
            note = note,
            updatedAt = updatedAt,
            deleted = deleted,
            value = value,
        )
    }

    // ------------------------------------------------------------------ LWW merge

    private enum class Winner { LOCAL, REMOTE, EQUAL }

    private fun resolveLww(localUpdatedAt: Long, localDeleted: Boolean, remoteUpdatedAt: Long, remoteDeleted: Boolean): Winner {
        if (remoteUpdatedAt > localUpdatedAt) return Winner.REMOTE
        if (localUpdatedAt > remoteUpdatedAt) return Winner.LOCAL
        if (remoteDeleted && !localDeleted) return Winner.REMOTE
        if (localDeleted && !remoteDeleted) return Winner.LOCAL
        return Winner.EQUAL
    }

    /**
     * Merges local SQLite state with remote Firestore documents using Last-Write-Wins (`updatedAt`).
     *
     * @param pushAllLocal When `true` (initial sign-in / manual full sync), every local-only active
     *   record and every local-winning conflict is queued for push to Firestore. When `false`
     *   (incremental snapshot listener update), only remote-winning changes are applied locally and
     *   local-only records not included in the incremental batch are left untouched.
     */
    fun merge(
        localLists: List<TaskList>,
        localTasks: List<Task>,
        localHabits: List<Habit>,
        localHabitLogs: List<HabitLog>,
        remoteTasks: List<RemoteTask> = emptyList(),
        remoteHabits: List<RemoteHabit> = emptyList(),
        remoteHabitLogs: List<RemoteHabitLog> = emptyList(),
        pushAllLocal: Boolean = true,
    ): MergePlan {
        val activeLists = localLists.filter { it.deletedAt == 0L }.toMutableList()
        val listById = activeLists.associateBy { it.id }.toMutableMap()
        val listByLowerName = activeLists.associateBy { it.name.trim().lowercase(Locale.ROOT) }.toMutableMap()
        val listNameById = activeLists.associate { it.id to it.name }.toMutableMap()
        val listsToSave = linkedMapOf<String, TaskList>()

        fun resolveCategoryListId(remote: RemoteTask, existing: Task?): String? {
            if (remote.hasListId && remote.listId != null && listById.containsKey(remote.listId)) {
                return remote.listId
            }
            val cat = remote.category.trim()
            if (cat.isEmpty() || cat.equals("inbox", ignoreCase = true)) {
                return null
            }
            val key = cat.lowercase(Locale.ROOT)
            val existingList = listByLowerName[key]
            if (existingList != null) return existingList.id
            // Keep existing local list if its name matches (case-insensitive)
            if (existing?.listId != null && listNameById[existing.listId]?.equals(cat, ignoreCase = true) == true) {
                return existing.listId
            }
            val created = TaskList(
                id = categoryListId(cat),
                name = cat,
                colorHex = DEFAULT_LIST_COLOR,
                sortOrder = activeLists.size.toLong(),
                updatedAt = remote.updatedAt.coerceAtLeast(1L),
                deletedAt = 0L,
            )
            activeLists.add(created)
            listById[created.id] = created
            listByLowerName[key] = created
            listNameById[created.id] = created.name
            listsToSave[created.id] = created
            return created.id
        }

        fun toLocalTask(remote: RemoteTask, existing: Task?): Task {
            val deletedAt = if (remote.deleted) remote.updatedAt.coerceAtLeast(1L) else 0L
            val resolvedListId = resolveCategoryListId(remote, existing)
            return Task(
                id = remote.id,
                listId = resolvedListId,
                title = if (remote.title.isNotEmpty()) remote.title else (existing?.title ?: ""),
                notes = remote.notes,
                dueDateEpochDay = remote.dueDateEpochDay,
                dueTimeMin = remote.dueTimeMin,
                priority = remote.priority.coerceIn(0, 3),
                isCompleted = remote.completed,
                completedAt = if (remote.completed) remote.completedAt else 0L,
                sortOrder = remote.sortOrder ?: existing?.sortOrder ?: 0L,
                tagsCsv = remote.tagsCsv ?: existing?.tagsCsv ?: "",
                createdAt = remote.createdAt ?: existing?.createdAt ?: remote.updatedAt,
                updatedAt = remote.updatedAt,
                deletedAt = deletedAt,
                trashedAt = remote.trashedAt ?: existing?.trashedAt ?: 0L,
                reminderOffsetMin = remote.reminderOffsetMin ?: existing?.reminderOffsetMin ?: -1,
                recurrenceRule = remote.recurrence,
                prayerAnchor = remote.prayerAnchor ?: existing?.prayerAnchor ?: "",
                extraReminders = existing?.extraReminders ?: emptyList(),
                isPinnedNotification = remote.isPinnedNotification ?: existing?.isPinnedNotification ?: false,
                constantAlertIntervalMin = remote.constantAlertIntervalMin ?: existing?.constantAlertIntervalMin ?: 0,
                isPinnedToTop = remote.isPinnedToTop ?: existing?.isPinnedToTop ?: false,
                focusMinutes = existing?.focusMinutes ?: 0,
                imagePaths = remote.imagePaths ?: existing?.imagePaths ?: emptyList(),
            )
        }

        fun toLocalHabit(remote: RemoteHabit, existing: Habit?): Habit {
            val deletedAt = if (remote.deleted) remote.updatedAt.coerceAtLeast(1L) else 0L
            val weekdaysCsv = when (remote.frequency) {
                HabitFrequency.WEEKDAYS -> remote.targetDays.joinToString(",")
                else -> existing?.weekdaysCsv ?: ""
            }
            val reminderTimes = buildList {
                remote.reminderTimeMin?.let { add(it) }
                val extras = remote.extraReminderTimes ?: existing?.extraReminderTimes.orEmpty()
                addAll(extras)
            }
            val base = Habit(
                id = remote.id,
                name = if (remote.name.isNotEmpty()) remote.name else (existing?.name ?: ""),
                notes = remote.notes ?: existing?.notes ?: "",
                frequencyType = remote.frequency,
                weekdaysCsv = weekdaysCsv,
                weeklyTarget = remote.weeklyTarget ?: existing?.weeklyTarget ?: 1,
                goalType = remote.goalType ?: existing?.goalType ?: HabitGoal.CHECK,
                targetCount = remote.targetCount ?: existing?.targetCount ?: 1,
                unitLabel = remote.unitLabel ?: existing?.unitLabel ?: "",
                colorHex = remote.color,
                reminderTimeMin = remote.reminderTimeMin,
                prayerAnchor = remote.prayerAnchor ?: existing?.prayerAnchor ?: "",
                isArchived = remote.archived,
                sortOrder = remote.sortOrder ?: existing?.sortOrder ?: 0L,
                createdAt = remote.createdAt ?: existing?.createdAt ?: remote.updatedAt,
                updatedAt = remote.updatedAt,
                deletedAt = deletedAt,
                extraReminderTimes = emptyList(),
                promptNoteOnCheckIn = remote.promptNoteOnCheckIn ?: existing?.promptNoteOnCheckIn ?: false,
            )
            return base.withReminderTimes(reminderTimes)
        }

        // ---- Tasks merge ----
        val localTaskById = localTasks.associateBy { it.id }
        val remoteTaskById = remoteTasks.associateBy { it.id }
        val tasksToSave = mutableListOf<Task>()
        val tasksToPush = mutableListOf<Pair<String, Map<String, Any?>>>()

        val allTaskIds = linkedSetOf<String>().apply {
            addAll(remoteTaskById.keys)
            if (pushAllLocal) addAll(localTaskById.keys)
        }
        for (id in allTaskIds) {
            val local = localTaskById[id]
            val remote = remoteTaskById[id]
            when {
                local != null && remote != null -> {
                    val localUpd = effectiveUpdatedAt(local.updatedAt, local.createdAt, local.deletedAt)
                    when (resolveLww(localUpd, local.deletedAt > 0L, remote.updatedAt, remote.deleted)) {
                        Winner.REMOTE -> {
                            val merged = toLocalTask(remote, local)
                            if (merged != local) tasksToSave.add(merged)
                        }
                        Winner.LOCAL -> {
                            if (pushAllLocal) tasksToPush.add(local.id to taskToFirestoreMap(local, listNameById))
                        }
                        Winner.EQUAL -> Unit
                    }
                }
                local == null && remote != null -> {
                    tasksToSave.add(toLocalTask(remote, null))
                }
                local != null && remote == null -> {
                    if (pushAllLocal && local.deletedAt == 0L) {
                        tasksToPush.add(local.id to taskToFirestoreMap(local, listNameById))
                    }
                }
            }
        }

        // ---- Habits merge ----
        val localHabitById = localHabits.associateBy { it.id }
        val remoteHabitById = remoteHabits.associateBy { it.id }
        val mergedHabitsById = localHabitById.toMutableMap()
        val habitsToSave = mutableListOf<Habit>()
        val habitsToPush = mutableListOf<Pair<String, Map<String, Any?>>>()

        val allHabitIds = linkedSetOf<String>().apply {
            addAll(remoteHabitById.keys)
            if (pushAllLocal) addAll(localHabitById.keys)
        }
        for (id in allHabitIds) {
            val local = localHabitById[id]
            val remote = remoteHabitById[id]
            when {
                local != null && remote != null -> {
                    val localUpd = effectiveUpdatedAt(local.updatedAt, local.createdAt, local.deletedAt)
                    when (resolveLww(localUpd, local.deletedAt > 0L, remote.updatedAt, remote.deleted)) {
                        Winner.REMOTE -> {
                            val merged = toLocalHabit(remote, local)
                            mergedHabitsById[id] = merged
                            if (merged != local) habitsToSave.add(merged)
                        }
                        Winner.LOCAL -> {
                            if (pushAllLocal) habitsToPush.add(local.id to habitToFirestoreMap(local))
                        }
                        Winner.EQUAL -> Unit
                    }
                }
                local == null && remote != null -> {
                    val created = toLocalHabit(remote, null)
                    mergedHabitsById[id] = created
                    habitsToSave.add(created)
                }
                local != null && remote == null -> {
                    if (pushAllLocal && local.deletedAt == 0L) {
                        habitsToPush.add(local.id to habitToFirestoreMap(local))
                    }
                }
            }
        }

        // ---- Habit logs merge ----
        fun toLocalHabitLog(remote: RemoteHabitLog): HabitLog {
            val habit = mergedHabitsById[remote.habitId]
            val target = habit?.let { HabitEngine.targetCount(it) } ?: 1
            val deletedAt = if (remote.deleted) remote.updatedAt.coerceAtLeast(1L) else 0L
            val resolvedValue = when {
                remote.deleted -> 0
                remote.completed -> if (remote.value != null && remote.value >= target) remote.value else target
                else -> if (remote.value != null && remote.value in 1 until target) remote.value else 0
            }
            return HabitLog(
                habitId = remote.habitId,
                epochDay = remote.epochDay,
                value = resolvedValue,
                note = remote.note,
                updatedAt = remote.updatedAt,
                deletedAt = deletedAt,
            )
        }

        val localLogByDocId = localHabitLogs.associateBy { habitLogDocId(it.habitId, it.epochDay) }
        val remoteLogByDocId = remoteHabitLogs.associateBy { it.docId }
        val logsToSave = mutableListOf<HabitLog>()
        val logsToPush = mutableListOf<Pair<String, Map<String, Any?>>>()

        val allLogDocIds = linkedSetOf<String>().apply {
            addAll(remoteLogByDocId.keys)
            if (pushAllLocal) addAll(localLogByDocId.keys)
        }
        for (docId in allLogDocIds) {
            val local = localLogByDocId[docId]
            val remote = remoteLogByDocId[docId]
            when {
                local != null && remote != null -> {
                    val localUpd = effectiveUpdatedAt(local.updatedAt, 0L, local.deletedAt)
                    when (resolveLww(localUpd, local.deletedAt > 0L, remote.updatedAt, remote.deleted)) {
                        Winner.REMOTE -> {
                            val merged = toLocalHabitLog(remote)
                            if (merged != local) logsToSave.add(merged)
                        }
                        Winner.LOCAL -> {
                            if (pushAllLocal) {
                                logsToPush.add(docId to habitLogToFirestoreMap(local, mergedHabitsById[local.habitId]))
                            }
                        }
                        Winner.EQUAL -> Unit
                    }
                }
                local == null && remote != null -> {
                    logsToSave.add(toLocalHabitLog(remote))
                }
                local != null && remote == null -> {
                    if (pushAllLocal && local.deletedAt == 0L) {
                        logsToPush.add(docId to habitLogToFirestoreMap(local, mergedHabitsById[local.habitId]))
                    }
                }
            }
        }

        return MergePlan(
            listsToSaveLocally = listsToSave.values.toList(),
            tasksToSaveLocally = tasksToSave,
            habitsToSaveLocally = habitsToSave,
            habitLogsToSaveLocally = logsToSave,
            tasksToPush = tasksToPush,
            habitsToPush = habitsToPush,
            habitLogsToPush = logsToPush,
        )
    }
}

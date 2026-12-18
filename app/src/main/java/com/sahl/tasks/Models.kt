package com.sahl.tasks

import java.util.UUID

/**
 * Plain data model shared by the SQLite layer, the folder-sync engine, the TickTick importer and the
 * JSON backup. Every record carries sync metadata: `updatedAt` (epoch millis, last local write) and
 * `deletedAt` (> 0 = tombstone that must propagate to other devices and never be resurrected).
 */
data class TaskList(
    val id: String,
    val name: String,
    val colorHex: String = DEFAULT_LIST_COLOR,
    val sortOrder: Long = 0,
    val updatedAt: Long = 0,
    val deletedAt: Long = 0,
)

data class Task(
    val id: String,
    /** null = Inbox. */
    val listId: String? = null,
    val title: String,
    val notes: String = "",
    val dueDateEpochDay: Long? = null,
    /** Minutes after midnight (0..1439); only meaningful with a due date. */
    val dueTimeMin: Int? = null,
    /** 0 none, 1 low, 2 medium, 3 high. */
    val priority: Int = 0,
    val isCompleted: Boolean = false,
    val completedAt: Long = 0,
    val sortOrder: Long = 0,
    val tagsCsv: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val deletedAt: Long = 0,
    /** > 0 while the task sits in Trash (restorable); deletedAt is the permanent tombstone. */
    val trashedAt: Long = 0,
    val reminderOffsetMin: Int = -1,
    val recurrenceRule: String = "",
    val prayerAnchor: String = "",
    val extraReminders: List<TaskReminder> = emptyList(),
    val isPinnedNotification: Boolean = false,
    val constantAlertIntervalMin: Int = 0,
    val isPinnedToTop: Boolean = false,
    val focusMinutes: Int = 0,
) {
    val tags: List<String> get() = Tags.split(tagsCsv)
}

/** Offsets move with the due date; exact reminders belong to a single occurrence. */
sealed interface TaskReminder {
    data class BeforeDue(val minutes: Int) : TaskReminder
    data class Exact(val at: Long) : TaskReminder
}

internal const val MAX_TASK_REMINDERS = 5

internal fun Task.reminderChoices(): List<TaskReminder> =
    (listOfNotNull(reminderOffsetMin.takeIf { it >= 0 }?.let { TaskReminder.BeforeDue(it) }) + extraReminders)
        .filter { when (it) {
            is TaskReminder.BeforeDue -> it.minutes >= 0
            is TaskReminder.Exact -> it.at > 0
        } }
        .distinct().take(MAX_TASK_REMINDERS)

internal fun Task.withReminderChoices(choices: List<TaskReminder>): Task {
    val normalized = copy(reminderOffsetMin = -1, extraReminders = choices).reminderChoices()
    val primary = normalized.firstOrNull { it is TaskReminder.BeforeDue } as? TaskReminder.BeforeDue
    return copy(reminderOffsetMin = primary?.minutes ?: -1, extraReminders = normalized.filter { it != primary })
}

internal fun Int.validAlertInterval(): Int = if (this == 5 || this == 10) this else 0

data class ChecklistItem(
    val id: String,
    val taskId: String,
    val text: String,
    val isDone: Boolean = false,
    val sortOrder: Long = 0,
    val updatedAt: Long = 0,
    val deletedAt: Long = 0,
)

data class TaskTemplate(
    val id: String,
    val name: String,
    val title: String,
    val notes: String = "",
    val priority: Int = 0,
    val listId: String? = null,
    val subtasksJson: String = "[]",
    val defaultReminderOffsetMin: Int = -1,
    val createdAt: Long = 0,
)

enum class HabitFrequency { DAILY, WEEKDAYS, WEEKLY_TARGET }
enum class HabitGoal { CHECK, COUNT }

data class Habit(
    val id: String, val name: String, val notes: String = "",
    val frequencyType: HabitFrequency = HabitFrequency.DAILY, val weekdaysCsv: String = "",
    val weeklyTarget: Int = 1, val goalType: HabitGoal = HabitGoal.CHECK, val targetCount: Int = 1,
    val unitLabel: String = "", val colorHex: String = DEFAULT_LIST_COLOR,
    val reminderTimeMin: Int? = null, val prayerAnchor: String = "", val isArchived: Boolean = false,
    val sortOrder: Long = 0, val createdAt: Long = 0, val updatedAt: Long = 0, val deletedAt: Long = 0,
    val extraReminderTimes: List<Int> = emptyList(),
    val promptNoteOnCheckIn: Boolean = false,
)

internal const val MAX_HABIT_REMINDERS = 5

internal fun normalizeHabitReminderTimes(times: List<Int>): List<Int> =
    times.filter { it in 0..1439 }.distinct().sorted().take(MAX_HABIT_REMINDERS)

internal fun Habit.reminderTimes(): List<Int> =
    normalizeHabitReminderTimes(listOfNotNull(reminderTimeMin) + extraReminderTimes)

internal fun Habit.withReminderTimes(times: List<Int>): Habit {
    val sorted = normalizeHabitReminderTimes(times)
    return copy(reminderTimeMin = sorted.firstOrNull(), extraReminderTimes = sorted.drop(1))
}

data class HabitLog(
    val habitId: String, val epochDay: Long, val value: Int = 0, val note: String = "",
    val updatedAt: Long = 0, val deletedAt: Long = 0,
) { val id: String get() = "${habitId}_$epochDay" }

/** A completed focus session. The ID makes timer completion safe to retry. */
data class FocusSessionLog(val id: String, val epochDay: Long, val minutes: Int)

/** Complete data set (tombstones included) — the unit of folder sync and JSON backup. */
data class Snapshot(
    val deviceId: String,
    val exportedAt: Long,
    val lists: List<TaskList>,
    val tasks: List<Task>,
    val checklistItems: List<ChecklistItem>,
    val schemaVersion: Int = SCHEMA_VERSION,
    val appId: String = APP_ID,
    val habits: List<Habit> = emptyList(),
    val habitLogs: List<HabitLog> = emptyList(),
    val taskTemplates: List<TaskTemplate> = emptyList(),
    val focusSessions: List<FocusSessionLog> = emptyList(),
) {
    companion object {
        const val SCHEMA_VERSION = 3
        const val APP_ID = "com.sahl.tasks"
    }
}

/** Built-in smart views shown above the user's lists. */
enum class SmartView { INBOX, TODAY, NEXT7, ALL, OVERDUE, HIGH_PRIORITY, COMPLETED, TRASH, LIST, TAG }

enum class SortMode { DUE, PRIORITY, MANUAL }

const val DEFAULT_LIST_COLOR = "#1E8A70"

/** Palette offered when creating/editing a list (emerald, gold and calm companions). */
val LIST_COLORS = listOf("#1E8A70", "#0B5D4B", "#D4AF37", "#3A7BD5", "#8E5BD0", "#D0645B", "#E39B3B", "#5F7A8A")

object Ids {
    fun uuid(): String = UUID.randomUUID().toString()

    fun checklistRepairChild(parentItemId: String, index: Int): String =
        UUID.nameUUIDFromBytes("sahl-tasks:checklist-repair:$parentItemId:$index".toByteArray(Charsets.UTF_8)).toString()
}

object Tags {
    fun split(csv: String): List<String> =
        csv.split(',').map { it.trim().removePrefix("#").trim() }.filter { it.isNotEmpty() }.distinct()

    fun join(tags: List<String>): String = split(tags.joinToString(",")).joinToString(",")
}

/** Pure filtering/sorting rules for the smart views (unit-testable, used by the repository). */
object TaskRules {
    fun isVisibleIn(t: Task, view: SmartView, listId: String?, today: Long): Boolean {
        if (t.deletedAt > 0) return false
        if (view == SmartView.TRASH) return t.trashedAt > 0
        if (t.trashedAt > 0) return false
        return when (view) {
            SmartView.COMPLETED -> t.isCompleted
            SmartView.INBOX -> !t.isCompleted && t.listId == null
            SmartView.TODAY -> !t.isCompleted && t.dueDateEpochDay != null && t.dueDateEpochDay <= today
            SmartView.NEXT7 -> !t.isCompleted && t.dueDateEpochDay != null && t.dueDateEpochDay <= today + 6
            SmartView.ALL -> !t.isCompleted
            SmartView.OVERDUE -> !t.isCompleted && t.dueDateEpochDay != null && t.dueDateEpochDay < today
            SmartView.HIGH_PRIORITY -> !t.isCompleted && t.priority == 3
            SmartView.LIST -> !t.isCompleted && t.listId == listId
            SmartView.TAG -> !t.isCompleted && listId != null && t.tags.any { it.equals(listId, ignoreCase = true) }
            SmartView.TRASH -> false
        }
    }

    /** Returns (tag, activeTaskCount) pairs sorted by count descending, then name. */
    fun allTags(tasks: List<Task>): List<Pair<String, Int>> {
        val counts = linkedMapOf<String, Int>()
        val display = linkedMapOf<String, String>()
        for (t in tasks) {
            if (t.deletedAt > 0 || t.trashedAt > 0 || t.isCompleted) continue
            for (tag in t.tags) {
                val key = tag.lowercase()
                display.putIfAbsent(key, tag)
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { (key, count) -> display.getValue(key) to count }
    }

    fun matches(t: Task, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return t.title.contains(q, true) || t.notes.contains(q, true) || t.tagsCsv.contains(q.removePrefix("#"), true)
    }

    fun sort(tasks: List<Task>, mode: SortMode, view: SmartView): List<Task> {
        if (view == SmartView.COMPLETED) return tasks.sortedByDescending { it.completedAt }
        if (view == SmartView.TRASH) return tasks.sortedByDescending { it.trashedAt }
        val due = compareBy<Task>({ it.dueDateEpochDay ?: Long.MAX_VALUE }, { it.dueTimeMin ?: Int.MAX_VALUE })
        val cmp = when (mode) {
            SortMode.DUE -> due.thenByDescending { it.priority }.thenBy { it.sortOrder }
            SortMode.PRIORITY -> compareByDescending<Task> { it.priority }.then(due).thenBy { it.sortOrder }
            SortMode.MANUAL -> compareBy<Task> { it.sortOrder }.thenBy { it.createdAt }
        }
        return tasks.sortedWith(compareByDescending<Task> { it.isPinnedToTop }.then(cmp))
    }
}

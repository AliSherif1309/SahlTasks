package com.sahl.tasks

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Pure, unit-testable helpers for Sahl Tasks power workflows:
 * - Smart section bucketing for grouped task lists
 * - Multiline checklist paste splitting (strips bullets, numbers, checkboxes)
 * - Share-to-Task text/URL splitting
 * - Task + checklist export formatting for Share
 */
object TaskPowerFeatures {

    enum class Section {
        PINNED,
        OVERDUE,
        TODAY,
        TOMORROW,
        THIS_WEEK,
        LATER,
        NO_DATE,
        PRIORITY_HIGH,
        PRIORITY_MEDIUM,
        PRIORITY_LOW,
        PRIORITY_NONE,
    }

    /** Returns the visual section for [task] in the current view/sort, or null when ungrouped. */
    fun sectionFor(task: Task, view: SmartView, sortMode: SortMode, today: Long): Section? {
        if (view == SmartView.COMPLETED || view == SmartView.TRASH || sortMode == SortMode.MANUAL) return null
        if (task.isPinnedToTop && !task.isCompleted) return Section.PINNED
        return when (sortMode) {
            SortMode.PRIORITY -> when (task.priority) {
                3 -> Section.PRIORITY_HIGH
                2 -> Section.PRIORITY_MEDIUM
                1 -> Section.PRIORITY_LOW
                else -> Section.PRIORITY_NONE
            }
            SortMode.DUE -> {
                val due = task.dueDateEpochDay ?: return Section.NO_DATE
                when {
                    due < today -> Section.OVERDUE
                    due == today -> Section.TODAY
                    due == today + 1 -> Section.TOMORROW
                    due <= today + 6 -> Section.THIS_WEEK
                    else -> Section.LATER
                }
            }
            SortMode.MANUAL -> null
        }
    }

    /**
     * Splits multiline pasted text into individual checklist items, stripping common bullet,
     * checkbox, and numbered-list prefixes (`- `, `* `, `• `, `1. `, `- [ ] `, `▪ `).
     */
    fun splitPastedChecklist(raw: String): List<String> {
        val bulletPrefix = Regex("""^\s*(?:[-*]\s*\[\s*[xX✓✔]?\s*\]\s+|\[\s*[xX✓✔]?\s*\]\s+|\d+[.)]\s+|[-*•▫▪✓✔☐☑]\s+)""")
        return raw.lineSequence()
            .map { it.replace(bulletPrefix, "").trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    /**
     * Intelligently turns an Android `ACTION_SEND` payload (`EXTRA_SUBJECT` + `EXTRA_TEXT`)
     * into a concise task title and optional notes.
     */
    fun parseSharedText(subject: String?, sharedText: String?): Pair<String, String> {
        val cleanSubject = subject?.trim().orEmpty()
        val cleanText = sharedText?.trim().orEmpty()
        if (cleanSubject.isNotEmpty()) {
            val notes = if (cleanText.equals(cleanSubject, ignoreCase = true)) "" else cleanText
            return cleanSubject.take(200) to notes
        }
        val lines = cleanText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return "" to ""
        if (lines.size == 1) {
            val single = lines.first()
            return if (single.length <= 120) single to ""
            else single.take(117).trimEnd() + "…" to single
        }
        return lines.first().take(200) to lines.drop(1).joinToString("\n")
    }

    /** Formats a task and its checklist as clean plain/Markdown text for sharing. */
    fun formatTaskForShare(
        task: Task,
        items: List<ChecklistItem>,
        dueLabel: String?,
    ): String = buildString {
        append(task.title.trim())
        if (!dueLabel.isNullOrBlank()) {
            append("\n")
            append(dueLabel)
        }
        if (task.notes.isNotBlank()) {
            append("\n\n")
            append(task.notes.trim())
        }
        if (items.isNotEmpty()) {
            append("\n\n")
            items.forEachIndexed { idx, item ->
                if (idx > 0) append("\n")
                append(if (item.isDone) "☑ " else "☐ ")
                append(item.text.trim())
            }
        }
    }.trim()

    /** Computes percentage change from [previous] to [current]; null when both are zero. */
    fun weekTrendDelta(current: Int, previous: Int): Int? {
        if (current == 0 && previous == 0) return null
        return current - previous
    }

    /** Finds the day of week with the highest total completions in [points], or null if all zero. */
    internal fun bestDayOfWeek(points: List<StatsEngine.DayPoint>): DayOfWeek? {
        val totals = mutableMapOf<DayOfWeek, Int>()
        for (pt in points) {
            if (pt.completedTasks > 0) {
                val dow = LocalDate.ofEpochDay(pt.epochDay).dayOfWeek
                totals[dow] = (totals[dow] ?: 0) + pt.completedTasks
            }
        }
        return totals.maxByOrNull { it.value }?.key
    }
}

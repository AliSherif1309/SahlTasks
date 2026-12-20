package com.sahl.tasks

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure-JVM tests for shared overdue sorting rules (runs without Robolectric SDK download). */
class OverdueSortRulesTest {

    private fun sampleOverdue(today: Long): List<Task> = listOf(
        Task("late-475", title = "475d late", dueDateEpochDay = today - 475),
        Task("late-44", title = "44d late", dueDateEpochDay = today - 44),
        Task("late-23", title = "23d late", dueDateEpochDay = today - 23),
        Task("late-2", title = "2d late", dueDateEpochDay = today - 2),
    )

    @Test
    fun defaultOverdueSortOrderIsClosestFirst() {
        val today = LocalDate.of(2026, 12, 20).toEpochDay()
        val overdue = sampleOverdue(today)
        val expected = listOf("2d late", "23d late", "44d late", "475d late")

        assertEquals(expected, overdue.sortedWith(TaskRules.overdueComparator()).map { it.title })
        assertEquals(expected, TaskRules.sort(overdue, SortMode.DUE, SmartView.OVERDUE, today).map { it.title })
        assertEquals(expected, NotificationHelper.prioritizeTodayDigestTasks(overdue, today).map { it.title })
    }

    @Test
    fun closestFirstKeepsDueTodayAboveOverdueAndOrdersRecentlyMissedFirst() {
        val today = LocalDate.of(2026, 12, 20).toEpochDay()
        val dueToday = Task("today-1", title = "Due today", dueDateEpochDay = today)
        val all = sampleOverdue(today) + dueToday
        val expected = listOf("Due today", "2d late", "23d late", "44d late", "475d late")

        assertEquals(
            expected,
            NotificationHelper.prioritizeTodayDigestTasks(all, today, OverdueSortOrder.CLOSEST_FIRST).map { it.title },
        )
        assertEquals(
            expected,
            TaskRules.sort(all, SortMode.DUE, SmartView.TODAY, today, OverdueSortOrder.CLOSEST_FIRST).map { it.title },
        )
    }

    @Test
    fun oldestFirstKeepsDueTodayAboveOverdueAndOrdersBacklogFirst() {
        val today = LocalDate.of(2026, 12, 20).toEpochDay()
        val dueToday = Task("today-1", title = "Due today", dueDateEpochDay = today)
        val all = sampleOverdue(today) + dueToday
        val expected = listOf("Due today", "475d late", "44d late", "23d late", "2d late")

        assertEquals(
            expected,
            NotificationHelper.prioritizeTodayDigestTasks(all, today, OverdueSortOrder.OLDEST_FIRST).map { it.title },
        )
        assertEquals(
            expected,
            TaskRules.sort(all, SortMode.DUE, SmartView.TODAY, today, OverdueSortOrder.OLDEST_FIRST).map { it.title },
        )
        assertEquals(
            listOf("475d late", "44d late", "23d late", "2d late"),
            TaskRules.sort(sampleOverdue(today), SortMode.DUE, SmartView.OVERDUE, today, OverdueSortOrder.OLDEST_FIRST).map { it.title },
        )
    }
}

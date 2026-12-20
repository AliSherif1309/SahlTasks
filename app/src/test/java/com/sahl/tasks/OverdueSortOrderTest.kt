package com.sahl.tasks

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OverdueSortOrderTest {

    private fun sampleOverdue(today: Long): List<Task> = listOf(
        Task("late-475", title = "475d late", dueDateEpochDay = today - 475),
        Task("late-44", title = "44d late", dueDateEpochDay = today - 44),
        Task("late-23", title = "23d late", dueDateEpochDay = today - 23),
        Task("late-2", title = "2d late", dueDateEpochDay = today - 2),
    )

    @Test
    fun defaultPreferenceIsClosestFirstAndPersistsChanges() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(OverdueSortOrder.CLOSEST_FIRST, SahlUi.overdueSortOrderPref(app))

        SahlUi.setOverdueSortOrderPref(app, OverdueSortOrder.OLDEST_FIRST)
        assertEquals(OverdueSortOrder.OLDEST_FIRST, SahlUi.overdueSortOrderPref(app))

        SahlUi.setOverdueSortOrderPref(app, OverdueSortOrder.CLOSEST_FIRST)
        assertEquals(OverdueSortOrder.CLOSEST_FIRST, SahlUi.overdueSortOrderPref(app))
    }

    @Test
    fun closestFirstOrdersRecentlyMissedFirstWhileKeepingTodayAboveOverdue() {
        val today = LocalDate.of(2026, 12, 20).toEpochDay()
        val dueToday = Task("today-1", title = "Due today", dueDateEpochDay = today)
        val overdue = sampleOverdue(today)
        val all = overdue + dueToday

        val expectedWithToday = listOf("Due today", "2d late", "23d late", "44d late", "475d late")
        val expectedOverdueOnly = listOf("2d late", "23d late", "44d late", "475d late")

        assertEquals(
            expectedWithToday,
            NotificationHelper.prioritizeTodayDigestTasks(all, today, OverdueSortOrder.CLOSEST_FIRST).map { it.title },
        )
        assertEquals(
            expectedWithToday,
            TaskRules.sort(all, SortMode.DUE, SmartView.TODAY, today, OverdueSortOrder.CLOSEST_FIRST).map { it.title },
        )
        assertEquals(
            expectedOverdueOnly,
            TaskRules.sort(overdue, SortMode.DUE, SmartView.OVERDUE, today, OverdueSortOrder.CLOSEST_FIRST).map { it.title },
        )
    }

    @Test
    fun oldestFirstOrdersBacklogFirstWhileKeepingTodayAboveOverdue() {
        val today = LocalDate.of(2026, 12, 20).toEpochDay()
        val dueToday = Task("today-1", title = "Due today", dueDateEpochDay = today)
        val overdue = sampleOverdue(today)
        val all = overdue + dueToday

        val expectedWithToday = listOf("Due today", "475d late", "44d late", "23d late", "2d late")
        val expectedOverdueOnly = listOf("475d late", "44d late", "23d late", "2d late")

        assertEquals(
            expectedWithToday,
            NotificationHelper.prioritizeTodayDigestTasks(all, today, OverdueSortOrder.OLDEST_FIRST).map { it.title },
        )
        assertEquals(
            expectedWithToday,
            TaskRules.sort(all, SortMode.DUE, SmartView.TODAY, today, OverdueSortOrder.OLDEST_FIRST).map { it.title },
        )
        assertEquals(
            expectedOverdueOnly,
            TaskRules.sort(overdue, SortMode.DUE, SmartView.OVERDUE, today, OverdueSortOrder.OLDEST_FIRST).map { it.title },
        )
    }

    @Test
    fun persistentStatusBarNotificationUpdatesImmediatelyWhenPreferenceChanges() {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)
        NotificationHelper.setStatusBarEnabled(app, true)

        val today = LocalDate.of(2026, 12, 20).toEpochDay()
        val overdue = sampleOverdue(today)

        // Default is CLOSEST_FIRST -> 2d late is first
        NotificationHelper.refreshStatusBar(app, overdue, today, force = false)
        val firstNotif = Shadows.shadowOf(nm).getNotification(NotificationHelper.STATUS_BAR_ID)
        assertNotNull(firstNotif)
        assertEquals("2d late", firstNotif.extras.getCharSequence(Notification.EXTRA_TEXT))

        // Switch to OLDEST_FIRST -> immediately refreshes without force=true
        SahlUi.setOverdueSortOrderPref(app, OverdueSortOrder.OLDEST_FIRST)
        NotificationHelper.refreshStatusBar(app, overdue, today, force = false)
        val secondNotif = Shadows.shadowOf(nm).getNotification(NotificationHelper.STATUS_BAR_ID)
        assertNotNull(secondNotif)
        assertEquals("475d late", secondNotif.extras.getCharSequence(Notification.EXTRA_TEXT))
    }
}

package com.sahl.tasks

import org.json.JSONObject
import android.app.Notification
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class FocusTimerTest {
    private val minute = FocusTimer.MINUTE_MS

    @Test fun focusCountsActiveTimeAcrossPauseResumeAndReboot() {
        val start = FocusTimer.Clock(elapsed = minute, wall = minute * 10, boot = 1)
        val session = FocusTimer.Session("focus", "task", false, 25 * minute, 25 * minute, start)
        val pauseAt = start.copy(elapsed = 9 * minute, wall = 19 * minute)
        val paused = session.pause(pauseAt)
        val resumeAt = start.copy(elapsed = 20 * minute, wall = 30 * minute)
        assertEquals(17 * minute, paused.remaining(resumeAt))
        assertEquals(8, paused.earnedMinutes(resumeAt))
        val resumed = paused.resume(resumeAt)
        val during = resumeAt.copy(elapsed = 22 * minute + 1)
        assertEquals(10, resumed.earnedMinutes(during))
        val afterReboot = FocusTimer.Clock(elapsed = 100, wall = 49 * minute, boot = 2)
        assertEquals(0L, resumed.remaining(afterReboot))
        assertEquals(25, resumed.earnedMinutes(afterReboot))
        assertEquals(0, resumed.copy(isBreak = true).earnedMinutes(afterReboot))
    }

    @Test fun focusNotificationsUseSignatureCardsAndKeepActions() {
        val app = RuntimeEnvironment.getApplication()
        val localized = SahlUi.localize(app)
        val manager = app.getSystemService(NotificationManager::class.java)
        val session = FocusTimer.Session("signature", null, false, 25 * minute, 25 * minute, FocusTimer.clock(app))
        NotificationHelper.showOngoingFocus(app, session, 25 * minute, "Write")
        val running = manager.activeNotifications.single { it.id == 3 }.notification
        assertEquals(R.drawable.ic_sahl_notif, running.smallIcon.resId)
        assertEquals(NotificationHelper.GOLD, running.color)
        assertEquals(R.layout.sahl_notif_collapsed, running.contentView.layoutId)
        assertEquals(R.layout.sahl_notif_expanded_live, running.bigContentView.layoutId)
        assertEquals(listOf(localized.getString(R.string.focus_pause), localized.getString(R.string.focus_stop)),
            running.actions.map { it.title.toString() })
        assertTrue(running.flags and Notification.FLAG_ONGOING_EVENT != 0)
        NotificationHelper.clearOngoingFocus(app)
        assertFalse(manager.activeNotifications.any { it.id == 3 })
        NotificationHelper.showFocusCompletion(app, false)
        val complete = manager.activeNotifications.single { it.id == 4 }.notification
        assertEquals(R.drawable.ic_sahl_notif, complete.smallIcon.resId)
        assertEquals(NotificationHelper.GOLD, complete.color)
        assertEquals(R.layout.sahl_notif_expanded_alert, complete.bigContentView.layoutId)
        assertTrue(complete.flags and Notification.FLAG_AUTO_CANCEL != 0)
    }

    @Test fun databaseAndBackupKeepDailyAndTaskTotalsAndReadLegacyBackups() {
        val app = RuntimeEnvironment.getApplication()
        TaskDb(app).use { db ->
            val task = Task("linked", title = "Write")
            db.upsert(task)
            val linked = FocusSessionLog("session", 100, 25)
            val unlinked = FocusSessionLog("unlinked", 100, 3)
            val nextDay = FocusSessionLog("next-day", 101, 5)
            db.recordFocus(linked, task.id)
            db.recordFocus(linked, task.id)
            db.recordFocus(unlinked, null)
            db.recordFocus(nextDay, task.id)
            db.applyAll(emptyList(), listOf(task.copy(title = "Write more")), emptyList())
            assertEquals(30, db.task(task.id)?.focusMinutes)
            assertEquals(28, db.focusMinutes(100))
            assertEquals(5, db.focusMinutes(101))

            val backup = TasksBackup.export(db.snapshot("device", 42, includeTemplates = true))
            val restored = TasksBackup.parse(backup)
            assertEquals(listOf(linked, unlinked, nextDay), restored.focusSessions)
            assertEquals(30, restored.tasks.single().focusMinutes)
            val legacy = JSONObject(backup).apply {
                put("schemaVersion", 1)
                remove("focusSessions")
                getJSONArray("tasks").getJSONObject(0).remove("focusMinutes")
            }
            val oldBackup = TasksBackup.parse(legacy.toString())
            assertEquals(0, oldBackup.tasks.single().focusMinutes)
            assertEquals(emptyList<FocusSessionLog>(), oldBackup.focusSessions)
            fun restore(snapshot: Snapshot) {
                val plan = TasksBackup.restorePlan(snapshot, db.snapshot("device", 42), 43)
                db.applyAll(plan.lists, plan.tasks, plan.checklistItems,
                    replaceFocusSessions = plan.focusSessions)
            }
            restore(oldBackup)
            assertEquals(0, db.focusMinutes(100))
            assertEquals(0, db.task(task.id)?.focusMinutes)
            restore(restored)
            assertEquals(28, db.focusMinutes(100))
            assertEquals(30, db.task(task.id)?.focusMinutes)
        }
    }
}

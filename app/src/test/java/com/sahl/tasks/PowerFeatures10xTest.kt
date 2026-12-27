package com.sahl.tasks

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PowerFeatures10xTest {
    private val now = LocalDateTime.of(2026, 12, 9, 12, 0) // Wednesday
    private val today = now.toLocalDate()

    @Test
    fun quickAddParsesRelativeDatesRecurrencePrayersListsAndPriorities() {
        val r1 = QuickAddParser.parse("Read Surah Al-Kahf every friday after fajr @Worship #quran p1", now)
        assertEquals("Read Surah Al-Kahf", r1.cleanTitle)
        assertEquals("WEEKLY:1:FRI", r1.recurrenceRule)
        assertEquals("FAJR:+15", r1.prayerAnchor)
        assertEquals("Worship", r1.listName)
        assertEquals(listOf("quran"), r1.tags)
        assertEquals(3, r1.priority)
        assertEquals(today.plusDays(2), r1.dueDate) // Friday

        val r2 = QuickAddParser.parse("مراجعة الخطة بعد ٣ أيام @العمل #ربع_سنوي !2", now)
        assertEquals("مراجعة الخطة", r2.cleanTitle)
        assertEquals(today.plusDays(3), r2.dueDate)
        assertEquals("العمل", r2.listName)
        assertEquals(listOf("ربع_سنوي"), r2.tags)
        assertEquals(2, r2.priority)

        val r3 = QuickAddParser.parse("سداد الفاتورة كل شهر بعد العصر", now)
        assertEquals("سداد الفاتورة", r3.cleanTitle)
        assertEquals("MONTHLY:1", r3.recurrenceRule)
        assertEquals("ASR:+15", r3.prayerAnchor)
        assertEquals(today, r3.dueDate)

        assertEquals(today.plusDays(2), QuickAddParser.parse("Call dentist after tomorrow", now).dueDate)
        assertEquals(today.plusDays(2), QuickAddParser.parse("شراء المستلزمات بعد بكرة", now).dueDate)
        assertEquals(today.plusWeeks(1), QuickAddParser.parse("Sync team next week", now).dueDate)
        assertEquals(today.plusWeeks(2), QuickAddParser.parse("متابعة الطبيب بعد أسبوعين", now).dueDate)
        assertEquals("DAILY:1", QuickAddParser.parse("Morning journal daily", now).recurrenceRule)
        assertEquals("WEEKLY:1:MON,TUE,WED,THU,FRI", QuickAddParser.parse("Standup every weekday 9am", now).recurrenceRule)
        assertEquals(LocalTime.of(9, 0), QuickAddParser.parse("Standup every weekday 9am", now).dueTime)

        // Email addresses must NOT trigger @list parsing
        val email = QuickAddParser.parse("Email ali@example.com about launch", now)
        assertNull(email.listName)
        assertEquals("Email ali@example.com about launch", email.cleanTitle)
    }

    @Test
    fun sectionBucketingCoversDueAndPriorityModes() {
        val d = 20_000L
        assertEquals(TaskPowerFeatures.Section.PINNED,
            TaskPowerFeatures.sectionFor(Task("1", title = "A", isPinnedToTop = true, dueDateEpochDay = d + 10), SmartView.ALL, SortMode.DUE, d))
        assertEquals(TaskPowerFeatures.Section.OVERDUE,
            TaskPowerFeatures.sectionFor(Task("2", title = "B", dueDateEpochDay = d - 2), SmartView.TODAY, SortMode.DUE, d))
        assertEquals(TaskPowerFeatures.Section.TODAY,
            TaskPowerFeatures.sectionFor(Task("3", title = "C", dueDateEpochDay = d), SmartView.TODAY, SortMode.DUE, d))
        assertEquals(TaskPowerFeatures.Section.TOMORROW,
            TaskPowerFeatures.sectionFor(Task("4", title = "D", dueDateEpochDay = d + 1), SmartView.NEXT7, SortMode.DUE, d))
        assertEquals(TaskPowerFeatures.Section.THIS_WEEK,
            TaskPowerFeatures.sectionFor(Task("5", title = "E", dueDateEpochDay = d + 4), SmartView.NEXT7, SortMode.DUE, d))
        assertEquals(TaskPowerFeatures.Section.LATER,
            TaskPowerFeatures.sectionFor(Task("6", title = "F", dueDateEpochDay = d + 20), SmartView.ALL, SortMode.DUE, d))
        assertEquals(TaskPowerFeatures.Section.NO_DATE,
            TaskPowerFeatures.sectionFor(Task("7", title = "G"), SmartView.INBOX, SortMode.DUE, d))
        assertEquals(TaskPowerFeatures.Section.PRIORITY_HIGH,
            TaskPowerFeatures.sectionFor(Task("8", title = "H", priority = 3), SmartView.ALL, SortMode.PRIORITY, d))
        assertNull(TaskPowerFeatures.sectionFor(Task("9", title = "I"), SmartView.COMPLETED, SortMode.DUE, d))
        assertNull(TaskPowerFeatures.sectionFor(Task("10", title = "J"), SmartView.ALL, SortMode.MANUAL, d))
    }

    @Test
    fun pastedChecklistSplittingAndShareFormattingWorkCleanly() {
        val pasted = """
            - [ ] Milk
            * Bread
            1. Eggs
            • Coffee
            ▪ Tea
        """.trimIndent()
        assertEquals(listOf("Milk", "Bread", "Eggs", "Coffee", "Tea"), TaskPowerFeatures.splitPastedChecklist(pasted))

        val (t1, n1) = TaskPowerFeatures.parseSharedText("Article", "https://example.com/post")
        assertEquals("Article", t1)
        assertEquals("https://example.com/post", n1)

        val (t2, n2) = TaskPowerFeatures.parseSharedText(null, "Buy groceries\nMilk\nBread")
        assertEquals("Buy groceries", t2)
        assertEquals("Milk\nBread", n2)

        val formatted = TaskPowerFeatures.formatTaskForShare(
            Task("id", title = "Trip", notes = "Pack light"),
            listOf(ChecklistItem("c1", "id", "Passport", isDone = true), ChecklistItem("c2", "id", "Charger", isDone = false)),
            "Tomorrow",
        )
        assertTrue(formatted.contains("Trip"))
        assertTrue(formatted.contains("Tomorrow"))
        assertTrue(formatted.contains("☑ Passport"))
        assertTrue(formatted.contains("☐ Charger"))
    }

    @Test
    fun duplicateTaskAndRestoreDueDatesPersistCorrectly() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val srcId = Ids.uuid()
        val oldDay = Fmt.today() - 5
        repo.db.upsert(Task(srcId, title = "Release", notes = "Ship it", dueDateEpochDay = oldDay, priority = 3, isPinnedToTop = true))
        repo.db.upsert(ChecklistItem(Ids.uuid(), srcId, "Build APK", isDone = true, sortOrder = 0))
        repo.db.upsert(ChecklistItem(Ids.uuid(), srcId, "Tag release", isDone = false, sortOrder = 1))

        var duplicated: Task? = null
        repo.duplicateTask(srcId, "copy") { duplicated = it }
        drainRepository()

        val copy = requireNotNull(duplicated)
        assertNotEquals(srcId, copy.id)
        assertEquals("Release (copy)", copy.title)
        assertFalse(copy.isPinnedToTop)
        assertFalse(copy.isCompleted)
        val copyItems = repo.db.checklist(copy.id)
        assertEquals(listOf("Build APK", "Tag release"), copyItems.map { it.text })
        assertTrue(copyItems.none { it.isDone })

        // Reschedule to today and undo via restoreDueDates
        val prev = mapOf(srcId to oldDay)
        repo.editTasks(setOf(srcId), TaskRepo.BatchEdit.Reschedule(Fmt.today())) {}
        drainRepository()
        assertEquals(Fmt.today(), repo.db.task(srcId)?.dueDateEpochDay)

        repo.restoreDueDates(prev) {}
        drainRepository()
        assertEquals(oldDay, repo.db.task(srcId)?.dueDateEpochDay)
    }

    @Test
    fun focusTimerExtendAddsMinutesAndRespectsLimits() {
        val app = RuntimeEnvironment.getApplication()
        TaskDb(app).use { db ->
            FocusTimer.start(app, db, 25, isBreak = false, taskId = null)
            val s0 = requireNotNull(FocusTimer.current(app))
            assertEquals(25 * FocusTimer.MINUTE_MS, s0.duration)

            assertTrue(FocusTimer.extend(app, db, s0.id, 5))
            val s1 = requireNotNull(FocusTimer.current(app))
            assertEquals(30 * FocusTimer.MINUTE_MS, s1.duration)
            FocusTimer.stop(app, s1.id)

            // Stopwatch cannot be extended
            FocusTimer.startStopwatch(app, db, null)
            val sw = requireNotNull(FocusTimer.current(app))
            assertFalse(FocusTimer.extend(app, db, sw.id, 5))
            FocusTimer.stop(app, sw.id)
        }
    }

    @Test
    fun statsEngineComputes30DayHeatmapAndWeeklyTrends() {
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 20)
        fun ms(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli() + 3600_000L
        val tasks = listOf(
            Task("t1", title = "A", isCompleted = true, completedAt = ms(day)),
            Task("t2", title = "B", isCompleted = true, completedAt = ms(day)),
            Task("t3", title = "C", isCompleted = true, completedAt = ms(day.minusDays(8))),
        )
        val focus = listOf(
            FocusSessionLog("f1", day.toEpochDay(), 30),
            FocusSessionLog("f2", day.minusDays(9).toEpochDay(), 15),
        )
        val report = StatsEngine.compute(tasks, emptyList(), emptyList(), focus, day, zone)
        assertEquals(2, report.completedWeek)
        assertEquals(1, report.previousWeekCompleted)
        assertEquals(30, report.focusWeekMin)
        assertEquals(15, report.previousWeekFocusMin)
        assertEquals(30, report.last30Days.size)
        assertEquals(30, report.last30ActivityScores.size)
        assertEquals(day.dayOfWeek, report.bestDayOfWeek)
        assertTrue(report.last30ActivityScores.last() >= 4) // 2 tasks + 30/15 focus
    }

    @Test
    fun mainActivityRendersTodayMomentumOverdueTriageInlineChecklistAndShareCapture() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        val todayEpoch = Fmt.today()
        val overdueId = Ids.uuid()
        val todayId = Ids.uuid()
        repo.db.upsert(Task(overdueId, title = "Late bill", dueDateEpochDay = todayEpoch - 2))
        repo.db.upsert(Task(todayId, title = "Project plan", dueDateEpochDay = todayEpoch))
        repo.db.upsert(ChecklistItem(Ids.uuid(), todayId, "Draft outline", isDone = false, sortOrder = 0))

        val intent = Intent(app, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_TODAY)
        val ctrl = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        drainRepository(); drainRepository()
        val activity = ctrl.get()
        val root = activity.window.decorView

        assertEquals(View.VISIBLE, descendants(root).single { it.tag == "today_momentum_hero" }.visibility)
        val triage = descendants(root).single { it.tag == "overdue_triage_bar" }
        assertEquals(View.VISIBLE, triage.visibility)

        // Expand inline checklist directly in list row
        val list = descendants(root).filterIsInstance<ListView>().single()
        val adapter = list.adapter
        val pos = (0 until adapter.count).single { (adapter.getItem(it) as Task).id == todayId }
        val card = adapter.getView(pos, null, list)
        val toggle = descendants(card).single { it.tag == "checklist_toggle:$todayId" }
        assertTrue(toggle.performClick())
        drainRepository()
        val expandedCard = adapter.getView(pos, null, list)
        assertNotNull(descendants(expandedCard).firstOrNull { it.tag == "inline_checklist:$todayId" })

        // Share-to-task opens capture bottom sheet
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Shared note")
            putExtra(Intent.EXTRA_TEXT, "Details from WhatsApp")
        }
        ctrl.newIntent(share)
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog != null && dialog.isShowing)
        assertTrue(descendants(requireNotNull(dialog.window).decorView).filterIsInstance<TextView>()
            .any { it.text.toString() == activity.getString(R.string.share_capture_title) })
        dialog.dismiss()

        // ACTION_OPEN_HABITS switches to Habits tab
        ctrl.newIntent(Intent(app, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_HABITS))
        drainRepository()
        assertEquals(View.VISIBLE, descendants(root).filterIsInstance<HabitsView>().single().visibility)

        ctrl.pause().stop().destroy()
    }

    @Test
    fun focusAndStatsRenderNewVisualComponents() {
        val app = RuntimeEnvironment.getApplication()
        val taskId = Ids.uuid()
        TaskRepo.get(app).db.upsert(Task(taskId, title = "Deep work"))
        TaskRepo.get(app).db.upsert(ChecklistItem(Ids.uuid(), taskId, "Step 1"))

        val focusCtrl = Robolectric.buildActivity(
            FocusActivity::class.java,
            Intent(app, FocusActivity::class.java).putExtra(FocusActivity.EXTRA_TASK_ID, taskId),
        ).setup()
        drainRepository(); drainRepository()
        val focusRoot = focusCtrl.get().window.decorView
        assertNotNull(descendants(focusRoot).firstOrNull { it.tag == "focus_progress_ring" })
        assertTrue(descendants(focusRoot).filterIsInstance<TextView>().any { it.text.toString() == "Step 1" })
        focusCtrl.pause().stop().destroy()

        for (lang in listOf("en", "ar")) {
            SahlUi.prefs(app).edit().putString("lang", lang).commit()
            val statsCtrl = Robolectric.buildActivity(StatsActivity::class.java).setup()
            drainRepository()
            assertNotNull(descendants(statsCtrl.get().window.decorView).firstOrNull { it.tag == "stats_heatmap_30d" })
            statsCtrl.pause().stop().destroy()
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun drainRepository() {
        val latch = CountDownLatch(1)
        TaskRepo.get(RuntimeEnvironment.getApplication()).io({ latch.countDown() })
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
    }
}

package com.sahl.tasks

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class LaunchSmokeTest {

    private fun bootMain(lang: String, theme: String) {
        val app = RuntimeEnvironment.getApplication()
        SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", theme).commit()
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertNotNull(ctrl.get().window.decorView)
        drainRepository()
        clickLabel(ctrl.get().window.decorView, ctrl.get().getString(R.string.habit_tab))
        drainRepository()
        val habits = descendants(ctrl.get().window.decorView).filterIsInstance<HabitsView>().single()
        assertEquals(View.VISIBLE, habits.visibility)
        val selectedDay = Fmt.today() - 3
        val locale = ctrl.get().resources.configuration.locales[0]
        val strip = descendants(habits).filterIsInstance<android.widget.LinearLayout>().single { it.tag == "habit_week" }
        assertEquals(7, strip.childCount)
        val width = SahlUi.dp(ctrl.get(), 320)
        habits.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(SahlUi.dp(ctrl.get(), 640), View.MeasureSpec.EXACTLY))
        habits.layout(0, 0, width, habits.measuredHeight)
        for (i in 0 until 7) {
            val day = strip.getChildAt(i)
            val params = day.layoutParams as android.widget.LinearLayout.LayoutParams
            assertEquals(0, params.width)
            assertEquals(1f, params.weight, 0f)
            assertTrue(day.width > 0)
            assertTrue(day.left >= 0 && day.right <= strip.width)
        }
        assertEquals(if (lang == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR, habits.layoutDirection)
        val dayLabel = java.time.LocalDate.ofEpochDay(selectedDay).format(
            java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", locale)
                .withDecimalStyle(java.time.format.DecimalStyle.of(locale)))
        assertTrue(descendants(habits).single { it.contentDescription?.toString() == dayLabel }.performClick())
        drainRepository()
        assertEquals(selectedDay, habits.selectedEpochDay)
        clickLabel(habits, ctrl.get().getString(R.string.habit_archived))
        drainRepository()
        assertTrue(habits.showArchived)
        // Exercise rotation persistence
        val state = Bundle()
        ctrl.saveInstanceState(state).pause().stop().destroy()
        val rotated = Robolectric.buildActivity(MainActivity::class.java)
            .create(state).start().resume().visible()
        assertNotNull(rotated.get().window.decorView)
        drainRepository()
        val restored = descendants(rotated.get().window.decorView).filterIsInstance<HabitsView>().single()
        assertEquals(View.VISIBLE, restored.visibility)
        assertEquals(selectedDay, restored.selectedEpochDay)
        assertTrue(restored.showArchived)
        assertTrue(descendants(restored).filterIsInstance<TextView>().any {
            it.text.toString() == rotated.get().getString(R.string.habit_archived_empty)
        })
        rotated.pause().stop().destroy()
    }

    @Test @Config(sdk = [30])
    fun mainActivityBootsEnArLightDarkAndRotatesApi30() {
        bootMain("en", "light")
        bootMain("en", "dark")
        bootMain("ar", "light")
        bootMain("ar", "dark")
    }

    @Test @Config(sdk = [34])
    fun mainActivityBootsEnArLightDarkAndRotatesApi34() {
        bootMain("en", "light")
        bootMain("en", "dark")
        bootMain("ar", "light")
        bootMain("ar", "dark")
    }

    @Test @Config(sdk = [30, 34])
    fun habitDetailRendersAndPreservesMonthAndUnsavedFieldsAcrossRotation() {
        val app = RuntimeEnvironment.getApplication()
        for (lang in listOf("en", "ar")) for (theme in listOf("light", "dark")) {
            SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", theme).commit()
            val repo = TaskRepo.get(app)
            val id = Ids.uuid()
            repo.db.upsert(Habit(id, "Reading", notes = "Original notes", goalType = HabitGoal.COUNT,
                targetCount = 3, colorHex = "#123456", prayerAnchor = "fajr")
                .withReminderTimes(listOf(480, 600)))
            repo.db.upsert(HabitLog(id, Fmt.today(), 1, updatedAt = 1))
            val intent = Intent(app, HabitDetailActivity::class.java).putExtra(HabitDetailActivity.EXTRA_HABIT_ID, id)
            val ctrl = Robolectric.buildActivity(HabitDetailActivity::class.java, intent).setup()
            drainRepository(); drainRepository()
            val activity = ctrl.get()
            assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any {
                it.text.toString() == activity.getString(R.string.hd_current)
            })
            val root = activity.window.decorView
            assertTrue(descendants(root).filterIsInstance<TextView>().any { it.text.toString() == "Reading" })
            assertTrue(descendants(root).filterIsInstance<TextView>().any { it.text.toString() == activity.getString(R.string.habit_badge_catchup) })
            assertTrue(descendants(root).filterIsInstance<TextView>().any { it.text.toString() == activity.getString(R.string.hd_scheduled) })
            val cell = descendants(root).filterIsInstance<TextView>().first {
                it.contentDescription?.toString()?.endsWith(activity.getString(R.string.hd_partial)) == true
            }
            assertEquals(android.view.Gravity.CENTER, cell.gravity)
            assertEquals(0, cell.paddingLeft)
            assertEquals(0, cell.paddingRight)

            fun tagged(tag: String) = descendants(root).single { it.tag == tag }
            fun tapDescription(id: Int) {
                assertTrue(descendants(root).single { it.contentDescription?.toString() == activity.getString(id) }.performClick())
            }
            val name = descendants(root).filterIsInstance<EditText>()
                .single { it.hint.toString() == activity.getString(R.string.habit_name) }
            assertTrue(!name.isShown)
            tapDescription(R.string.hd_edit)
            assertTrue(name.isShown)
            assertEquals(View.GONE, tagged("habit_weekday_picker").visibility)
            assertEquals(View.GONE, tagged("habit_weekly_picker").visibility)
            assertEquals(View.VISIBLE, tagged("habit_count_picker").visibility)
            assertTrue(descendants(root).single {
                it.contentDescription?.toString() == activity.getString(R.string.hd_custom_color)
            }.isSelected)

            clickLabel(root, activity.getString(R.string.hd_weekly))
            assertEquals(View.VISIBLE, tagged("habit_weekly_picker").visibility)
            clickLabel(root, activity.getString(R.string.hd_custom_weekdays))
            assertEquals(View.VISIBLE, tagged("habit_weekday_picker").visibility)
            assertEquals(View.GONE, tagged("habit_weekly_picker").visibility)
            val monday = java.time.DayOfWeek.MONDAY.getDisplayName(java.time.format.TextStyle.FULL, activity.resources.configuration.locales[0])
            assertTrue(descendants(tagged("habit_weekday_picker")).single { it.contentDescription?.toString() == monday }.performClick())

            clickLabel(root, activity.getString(R.string.hd_check_off))
            assertEquals(View.GONE, tagged("habit_count_picker").visibility)
            val reminderChips = descendants(root).filter { it.tag == "habit_reminder_chip" }.toList()
            assertEquals(2, reminderChips.size)
            assertTrue(descendants(reminderChips.first()).single { it.isClickable }.performClick())
            assertEquals(1, descendants(root).count { it.tag == "habit_reminder_chip" })
            name.setText("Unsaved reading")
            val next = descendants(activity.window.decorView).first { it.contentDescription?.toString() == activity.getString(R.string.hd_next) }
            assertTrue(next.performClick())
            drainRepository()
            val state = Bundle()
            ctrl.saveInstanceState(state).pause().stop().destroy()
            val expected = java.time.YearMonth.now().plusMonths(1)
            assertEquals(expected.year, state.getInt("year"))
            assertEquals(expected.monthValue, state.getInt("month"))
            val rotated = Robolectric.buildActivity(HabitDetailActivity::class.java, intent).create(state).start().resume().visible()
            drainRepository(); drainRepository()
            val editor = descendants(rotated.get().window.decorView).filterIsInstance<EditText>()
                .single { it.hint.toString() == rotated.get().getString(R.string.habit_name) }
            assertEquals("Unsaved reading", editor.text.toString())
            assertTrue(editor.isShown)
            val rotatedRoot = rotated.get().window.decorView
            val days = descendants(rotatedRoot).single { it.tag == "habit_weekday_picker" }
            assertEquals(View.VISIBLE, days.visibility)
            assertTrue(descendants(days).single { it.contentDescription?.toString() == monday }.isSelected)
            assertEquals(View.GONE, descendants(rotatedRoot).single { it.tag == "habit_count_picker" }.visibility)
            val restored = Bundle()
            rotated.saveInstanceState(restored)
            assertEquals(state.getInt("year"), restored.getInt("year"))
            assertEquals(state.getInt("month"), restored.getInt("month"))
            assertArrayEquals(intArrayOf(600), restored.getBundle("editor")?.getIntArray("reminders"))
            assertEquals("fajr", restored.getBundle("editor")?.getString("prayer"))
            assertEquals("Reading", repo.db.habits().single { it.id == id }.name)
            rotated.pause().stop().destroy()
        }
    }

    @Test @Config(sdk = [30, 34])
    fun habitCardsLogCheckAndCountAndOpenDetailInBothLanguagesAndThemes() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        for (lang in listOf("en", "ar")) for (theme in listOf("light", "dark")) {
            SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", theme).commit()
            val check = Habit(Ids.uuid(), "Morning walk")
            val count = Habit(Ids.uuid(), "Read chapters", goalType = HabitGoal.COUNT, targetCount = 3)
            repo.db.upsert(check); repo.db.upsert(count)
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            drainRepository()
            val activity = ctrl.get()
            clickLabel(activity.window.decorView, activity.getString(R.string.habit_tab))
            drainRepository()
            val habits = descendants(activity.window.decorView).filterIsInstance<HabitsView>().single()
            assertNotNull(descendants(habits).single { it.tag == "habit_summary" })
            fun action(id: Int) {
                assertTrue(descendants(habits).first { it.contentDescription?.toString() == activity.getString(id) }.performClick())
                drainRepository(); drainRepository()
            }
            action(R.string.habit_done)
            assertEquals(1, repo.db.habitLogs().single { it.habitId == check.id && it.epochDay == Fmt.today() }.value)
            action(R.string.habit_increase)
            assertEquals(1, repo.db.habitLogs().single { it.habitId == count.id && it.epochDay == Fmt.today() }.value)
            action(R.string.habit_decrease)
            assertTrue(repo.db.habitLogs().none { it.habitId == count.id && it.value > 0 && it.deletedAt == 0L })
            clickLabel(habits, check.name)
            val opened = shadowOf(activity).nextStartedActivity
            assertEquals(HabitDetailActivity::class.java.name, opened.component?.className)
            assertEquals(check.id, opened.getStringExtra(HabitDetailActivity.EXTRA_HABIT_ID))
            val fab = descendants(activity.window.decorView).single { it.contentDescription?.toString() == activity.getString(R.string.habit_create) }
            assertEquals(View.VISIBLE, fab.visibility)
            assertTrue(fab.performClick())
            val sheet = ShadowDialog.getLatestDialog()
            assertTrue(sheet.isShowing)
            val sheetRoot = requireNotNull(sheet.window).decorView
            assertEquals(View.GONE, descendants(sheetRoot).single { it.tag == "habit_count_picker" }.visibility)
            clickLabel(sheetRoot, activity.getString(R.string.habit_count))
            assertEquals(View.VISIBLE, descendants(sheetRoot).single { it.tag == "habit_count_picker" }.visibility)
            clickLabel(sheetRoot, activity.getString(R.string.add_task_reminder))
            val timePicker = ShadowDialog.getLatestDialog()
            assertTrue(timePicker is android.app.TimePickerDialog)
            (timePicker as android.app.TimePickerDialog).updateTime(10, 30)
            assertTrue(timePicker.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, descendants(sheetRoot).count { it.tag == "habit_reminder_chip" })
            sheet.dismiss()
            ctrl.pause().stop().destroy()
            repo.db.upsert(check.copy(deletedAt = 1)); repo.db.upsert(count.copy(deletedAt = 1))
        }
    }

    private fun bootDetailWithUnlimitedChecklist() {
        val app = RuntimeEnvironment.getApplication()
        val db = TaskRepo.get(app).db
        val taskId = Ids.uuid()
        db.upsert(Task(id = taskId, title = "Launch checklist", notes = "Notes", priority = 2, createdAt = 1, updatedAt = 1))
        // Verify strictly unlimited checklist items (30 items)
        repeat(30) { idx ->
            db.upsert(ChecklistItem(Ids.uuid(), taskId, "Item #$idx", isDone = idx % 2 == 0, sortOrder = idx.toLong(), updatedAt = 2))
        }
        assertEquals(30, db.checklist(taskId).size)

        val intent = Intent(app, TaskDetailActivity::class.java).putExtra(TaskDetailActivity.EXTRA_TASK_ID, taskId)
        val ctrl = Robolectric.buildActivity(TaskDetailActivity::class.java, intent).setup()
        assertNotNull(ctrl.get().window.decorView)
        val state = Bundle()
        ctrl.saveInstanceState(state).pause().stop().destroy()
        val rotated = Robolectric.buildActivity(TaskDetailActivity::class.java, intent)
            .create(state).start().resume().visible()
        assertNotNull(rotated.get().window.decorView)
        rotated.pause().stop().destroy()
    }

    @Test @Config(sdk = [30])
    fun taskDetailActivityBootsApi30() = bootDetailWithUnlimitedChecklist()

    @Test @Config(sdk = [34])
    fun taskDetailActivityBootsApi34() = bootDetailWithUnlimitedChecklist()

    @Test @Config(sdk = [34])
    fun checklistEditorWrapsMixedDirectionTextAndSavesOnFocusLoss() {
        val app = RuntimeEnvironment.getApplication()
        SahlUi.prefs(app).edit().putString("lang", "ar").commit()
        val repo = TaskRepo.get(app)
        val taskId = Ids.uuid()
        val itemId = Ids.uuid()
        val original = "الرحلة نفسها 3600 مع خط eSim وحجز الفندق ورقم الرحلة قبل المغادرة"
        repo.db.upsert(Task(taskId, title = "السفر"))
        repo.db.upsert(ChecklistItem(itemId, taskId, original))

        val intent = Intent(app, TaskDetailActivity::class.java).putExtra(TaskDetailActivity.EXTRA_TASK_ID, taskId)
        val ctrl = Robolectric.buildActivity(TaskDetailActivity::class.java, intent).setup()
        drainRepository()
        val editor = descendants(ctrl.get().window.decorView).filterIsInstance<EditText>()
            .single { it.text.toString() == original }
        assertEquals(6, editor.maxLines)
        assertEquals(InputType.TYPE_TEXT_FLAG_MULTI_LINE, editor.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        assertTrue(!editor.isHorizontallyScrollable)
        assertEquals(View.TEXT_DIRECTION_FIRST_STRONG, editor.textDirection)
        assertTrue(editor.requestFocus())
        editor.append(" tomorrow")
        editor.clearFocus()
        drainRepository()
        assertEquals("$original tomorrow", repo.db.checklist(taskId).single().text)
        ctrl.pause().stop().destroy()
    }

    @Test @Config(sdk = [30, 34])
    fun settingsAndCrashActivitiesBootCleanly() {
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        assertNotNull(settings.get().window.decorView)
        settings.pause().stop().destroy()

        val crashIntent = Intent(RuntimeEnvironment.getApplication(), SahlCrashActivity::class.java)
            .putExtra(SahlCrashActivity.EXTRA_LOG, "java.lang.RuntimeException: test crash")
        val crash = Robolectric.buildActivity(SahlCrashActivity::class.java, crashIntent).setup()
        assertNotNull(crash.get().window.decorView)
        crash.pause().stop().destroy()
    }

    @Test @Config(sdk = [30, 34])
    fun settingsShowsUpdatesInBothLanguagesAndThemes() {
        val app = RuntimeEnvironment.getApplication()
        for (lang in listOf("en", "ar")) for (theme in listOf("light", "dark")) {
            SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", theme).commit()
            val ctrl = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            val activity = ctrl.get()
            val labels = descendants(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(labels.contains(activity.getString(R.string.update_section)))
            assertTrue(labels.contains(activity.getString(R.string.update_check)))
            assertTrue(labels.contains(activity.getString(R.string.update_auto)))
            ctrl.pause().stop().destroy()
        }
    }

    @Test @Config(sdk = [34])
    fun focusOpensWithTheSelectedTaskAndLocalizedControls() {
        val app = RuntimeEnvironment.getApplication()
        TaskRepo.get(app).db.upsert(Task("focus-task", title = "Linked focus task"))
        for (lang in listOf("en", "ar")) {
            SahlUi.prefs(app).edit().putString("lang", lang).commit()
            val intent = Intent(app, FocusActivity::class.java).putExtra(FocusActivity.EXTRA_TASK_ID, "focus-task")
            val ctrl = Robolectric.buildActivity(FocusActivity::class.java, intent).setup()
            drainRepository()
            val activity = ctrl.get()
            val labels = descendants(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(labels.contains(activity.getString(R.string.start_focus)))
            assertTrue(labels.contains(activity.getString(R.string.focus_keep_awake)))
            assertTrue(labels.contains("Linked focus task"))
            ctrl.pause().stop().destroy()
        }
    }

    @Test @Config(sdk = [34])
    fun widgetQuickAddFocusesTheTaskField() {
        val app = RuntimeEnvironment.getApplication()
        val intent = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_QUICK_ADD, true)
        val ctrl = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        drainRepository()
        val activity = ctrl.get()
        val input = descendants(activity.window.decorView).filterIsInstance<EditText>()
            .single { it.hint.toString() == activity.getString(R.string.quick_add_hint) }
        assertTrue(input.hasFocus())
        ctrl.pause().stop().destroy()
    }

    @Test @Config(sdk = [34])
    fun morningBriefingOpensTodayFromHabits() {
        val app = RuntimeEnvironment.getApplication()
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        drainRepository()
        val activity = ctrl.get()
        val root = activity.window.decorView
        clickLabel(root, activity.getString(R.string.habit_tab))
        drainRepository()
        val habits = descendants(root).filterIsInstance<HabitsView>().single()
        assertEquals(View.VISIBLE, habits.visibility)
        ctrl.newIntent(Intent(app, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_TODAY))
        assertEquals(View.GONE, habits.visibility)
        assertEquals(SmartView.TODAY.name, Bundle().also { ctrl.saveInstanceState(it) }.getString("view"))
        ctrl.pause().stop().destroy()
    }

    @Test @Config(sdk = [34])
    fun opensTaskReminderAndRecurrencePickers() {
        val app = RuntimeEnvironment.getApplication()
        val id = Ids.uuid()
        TaskRepo.get(app).db.upsert(Task(id, title = "Schedule", dueDateEpochDay = Fmt.today() + 1))
        val intent = Intent(app, TaskDetailActivity::class.java).putExtra(TaskDetailActivity.EXTRA_TASK_ID, id)
        val ctrl = Robolectric.buildActivity(TaskDetailActivity::class.java, intent).setup()
        drainRepository()
        val activity = ctrl.get()
        for ((chip, item) in listOf(R.string.add_task_reminder to R.string.reminder_at_due, R.string.recurrence to R.string.repeat_hijri_monthly)) {
            clickLabel(activity.window.decorView, activity.getString(chip))
            val dialog = ShadowDialog.getLatestDialog()
            assertTrue(dialog.isShowing)
            assertTrue(descendants(requireNotNull(dialog.window).decorView).filterIsInstance<TextView>()
                .any { it.text.toString() == activity.getString(item) })
            dialog.dismiss()
        }
        ctrl.pause().stop().destroy()
    }

    @Test @Config(sdk = [34])
    fun opensSetupSheetWithSingleLineStatusPillsInBothLanguages() {
        val app = RuntimeEnvironment.getApplication()
        for (lang in listOf("en", "ar")) {
            SahlUi.prefs(app).edit().putString("lang", lang).commit()
            val ctrl = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            val activity = ctrl.get()
            clickLabel(activity.window.decorView, activity.getString(R.string.health_title))
            drainRepository()
            val dialog = ShadowDialog.getLatestDialog()
            assertTrue(dialog.isShowing)
            val pills = descendants(requireNotNull(dialog.window).decorView).filterIsInstance<TextView>()
                .filter { it.text.toString() == activity.getString(R.string.health_optional) }.toList()
            assertEquals(2, pills.size)
            pills.forEach { pill ->
                assertEquals(1, pill.maxLines)
                assertEquals(null, pill.ellipsize)
                assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, pill.layoutParams.width)
            }
            dialog.dismiss()
            ctrl.pause().stop().destroy()
        }
    }

    @Test @Config(sdk = [34])
    fun updatesTheWidgetAndSuppliesTodayAndOverdueRows() {
        val app = RuntimeEnvironment.getApplication()
        val db = TaskRepo.get(app).db
        db.upsert(Task("today", title = "Today task", dueDateEpochDay = Fmt.today(), dueTimeMin = 570))
        db.upsert(Task("overdue", title = "Overdue task", dueDateEpochDay = Fmt.today() - 1))
        db.upsert(Task("future", title = "Future task", dueDateEpochDay = Fmt.today() + 1))
        db.upsert(Task("done", title = "Completed task", dueDateEpochDay = Fmt.today(), isCompleted = true))
        val manager = AppWidgetManager.getInstance(app)
        val shadow = shadowOf(manager)
        val id = shadow.createWidget(TasksWidgetProvider::class.java, R.layout.widget_tasks)
        TasksWidgetProvider().onUpdate(app, manager, intArrayOf(id))
        drainRepository()
        val widget = shadow.getViewFor(id)
        assertEquals(app.getString(R.string.widget_pending, "2"), widget.findViewById<TextView>(R.id.widget_count).text.toString())
        val service = Robolectric.buildService(TasksWidgetService::class.java).create()
        val factory = service.get().onGetViewFactory(Intent())
        factory.onDataSetChanged()
        assertEquals(2, factory.getCount())
        assertNotNull(factory.getViewAt(0))
        factory.onDestroy()
        service.destroy()
    }

    @Test @Config(sdk = [34])
    fun habitsWidgetLogsScheduledHabitsAndRefreshesItsBadge() {
        val app = RuntimeEnvironment.getApplication()
        val db = TaskRepo.get(app).db
        val date = java.time.LocalDate.now()
        db.upsert(Habit("check", "Read"))
        db.upsert(Habit("count", "Water", goalType = HabitGoal.COUNT, targetCount = 2))
        db.upsert(Habit("archived", "Archived", isArchived = true))
        db.upsert(Habit("off", "Off today", frequencyType = HabitFrequency.WEEKDAYS,
            weekdaysCsv = date.minusDays(1).dayOfWeek.value.toString()))
        assertEquals(listOf("check", "count"), HabitsWidgetProvider.rows(db, date).map { it.habit.id })

        val manager = AppWidgetManager.getInstance(app)
        val shadow = shadowOf(manager)
        val id = shadow.createWidget(HabitsWidgetProvider::class.java, R.layout.widget_tasks)
        val provider = HabitsWidgetProvider()
        provider.onUpdate(app, manager, intArrayOf(id))
        drainRepository()

        fun log(idToLog: String) {
            val row = HabitsWidgetProvider.rows(db, date).single { it.habit.id == idToLog }
            val intent = HabitsWidgetProvider.fill(row).setAction("com.sahl.tasks.HABITS_WIDGET_LOG")
            provider.onReceive(app, intent)
            drainRepository()
        }
        log("check")
        log("count")
        assertEquals(listOf(1, 1), HabitsWidgetProvider.rows(db, date).map { it.value })
        log("count")
        log("count")
        assertEquals(listOf(1, 2), HabitsWidgetProvider.rows(db, date).map { it.value })
        val widget = shadow.getViewFor(id)
        assertEquals(app.getString(R.string.widget_checklist, "2", "2"),
            widget.findViewById<TextView>(R.id.widget_count).text.toString())
    }

    @Test @Config(sdk = [30, 34])
    fun recurringCardsShowVectorEvenWithoutDueDateOrRemainingOccurrences() {
        val app = RuntimeEnvironment.getApplication()
        val db = TaskRepo.get(app).db
        for (lang in listOf("en", "ar")) for (theme in listOf("light", "dark")) {
            SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", theme).commit()
            val tasks = listOf(
                Task(Ids.uuid(), title = "Daily", dueDateEpochDay = Fmt.today(), recurrenceRule = "DAILY:1"),
                Task(Ids.uuid(), title = "Undated repeat", recurrenceRule = "MONTHLY:1"),
                Task(Ids.uuid(), title = "Final occurrence", dueDateEpochDay = Fmt.today(), recurrenceRule = "RRULE:FREQ=DAILY;COUNT=1;INTERVAL=1"))
            tasks.forEach { db.upsert(it) }
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            drainRepository(); drainRepository()
            val list = descendants(ctrl.get().window.decorView).filterIsInstance<android.widget.ListView>().single()
            val adapter = list.adapter
            for (task in tasks) {
                val position = (0 until adapter.count).single { (adapter.getItem(it) as Task).id == task.id }
                val card = adapter.getView(position, null, list)
                val icon = descendants(card).single { it.tag == "task_repeat:${task.id}" }
                assertTrue(icon is android.widget.ImageView)
                assertNotNull((icon as android.widget.ImageView).drawable)
                assertEquals(ctrl.get().getString(R.string.recurrence), icon.contentDescription)
            }
            ctrl.pause().stop().destroy()
            tasks.forEach { db.upsert(it.copy(deletedAt = 1)) }
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun clickLabel(root: View, label: String) {
        val text = descendants(root).filterIsInstance<TextView>().first { it.text.toString() == label }
        val click = generateSequence<View>(text) { it.parent as? View }.first { it.isClickable }
        assertTrue(click.performClick())
    }

    private fun drainRepository() {
        val latch = CountDownLatch(1)
        TaskRepo.get(RuntimeEnvironment.getApplication()).io({ latch.countDown() })
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
    }
}

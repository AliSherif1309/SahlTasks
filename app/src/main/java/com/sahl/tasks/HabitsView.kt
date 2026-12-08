package com.sahl.tasks

import android.app.Activity
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale

/** Small platform-only habit screen. Repository work stays on its existing serial executor. */
class HabitsView(private val activity: Activity, private val db: TaskDb,
    private val onMutated: () -> Unit) : LinearLayout(activity) {
    private val p = SahlUi.palette(activity)
    private val repo = TaskRepo.get(activity)
    var selectedEpochDay: Long = LocalDate.now().toEpochDay()
    private val body = LinearLayout(activity).apply { orientation = VERTICAL }
    private var generation = 0
    var showArchived = false
    init {
        orientation = VERTICAL
        setPadding(16, 8, 16, 8)
        addView(ScrollView(activity).apply { addView(body) }, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
    private fun text(id: Int) = activity.getString(id)
    private fun button(label: String, action: () -> Unit) = SahlUi.chip(activity, label,
        R.drawable.ic_habit_streak, p, false, onClick = action)
    fun reload() {
        val request = ++generation
        val archived = showArchived
        val today = LocalDate.now()
        selectedEpochDay = selectedEpochDay.coerceIn(today.toEpochDay() - 6, today.toEpochDay())
        repo.io({ Pair(db.habits().filter { it.isArchived == archived }, db.habitLogs()) }, { (habits, logs) ->
            if (request != generation || activity.isDestroyed) return@io
            body.removeAllViews()
            body.addView(button(text(R.string.habit_create)) { createHabit() })
            val filters = LinearLayout(activity)
            listOf(false to R.string.habit_active, true to R.string.habit_archived).forEach { (value, label) ->
                filters.addView(SahlUi.chip(activity, text(label), R.drawable.ic_list, p, archived == value) {
                    showArchived = value; reload()
                })
            }
            body.addView(filters)
            val strip = LinearLayout(activity).apply { orientation = HORIZONTAL }
            val locale = activity.resources.configuration.locales[0] ?: Locale.getDefault()
            val format = DateTimeFormatter.ofPattern("EEE d", locale).withDecimalStyle(DecimalStyle.of(locale))
            for (offset in 6 downTo 0) {
                val date = today.minusDays(offset.toLong())
                strip.addView(SahlUi.chip(activity, date.format(format), R.drawable.ic_calendar, p,
                    selectedEpochDay == date.toEpochDay()) { selectedEpochDay = date.toEpochDay(); reload() })
            }
            body.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
            if (habits.isEmpty()) body.addView(SahlUi.label(activity, text(if (archived) R.string.habit_archived_empty else R.string.habit_empty), p))
            habits.forEach { h ->
                val value = logs.firstOrNull { it.habitId == h.id && it.epochDay == selectedEpochDay }?.value ?: 0
                val target = if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
                val card = LinearLayout(activity).apply {
                    orientation = VERTICAL
                    setPadding(16, 16, 16, 16)
                    background = SahlUi.shape(p.surface, 16, 1, p.ring)
                }
                card.setOnClickListener {
                    activity.startActivity(android.content.Intent(activity, HabitDetailActivity::class.java)
                        .putExtra(HabitDetailActivity.EXTRA_HABIT_ID, h.id))
                }
                card.setOnLongClickListener { showActions(h); true }
                card.addView(SahlUi.iconButton(activity, R.drawable.ic_more, text(R.string.habit_actions), p) { showActions(h) })
                card.addView(SahlUi.label(activity, h.name, p, 18f, bold = true))
                val streak = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                streak.addView(SahlUi.icon(activity, R.drawable.ic_habit_streak, p.gold, 24))
                streak.addView(SahlUi.label(activity, activity.getString(R.string.habit_streak,
                    HabitEngine.stats(h, logs, today).currentStreak), p))
                card.addView(streak)
                card.addView(SahlUi.label(activity, activity.getString(R.string.habit_progress, value, target), p))
                card.addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = target; progress = value.coerceAtMost(target)
                    progressTintList = android.content.res.ColorStateList.valueOf(p.green)
                }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                val controls = LinearLayout(activity)
                fun save(next: Int) {
                    val day = selectedEpochDay
                    repo.setHabitLog(h.id, day, next) { onMutated(); reload() }
                }
                if (h.goalType == HabitGoal.CHECK) controls.addView(button(text(if (value >= target) R.string.habit_reset else R.string.habit_done)) { save(if (value >= target) 0 else target) })
                else {
                    controls.addView(button(text(R.string.habit_decrease)) { save((value - 1).coerceAtLeast(0)) })
                    controls.addView(button(text(R.string.habit_increase)) { save((value.toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) })
                }
                if (!archived) card.addView(controls)
                body.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = 12 })
            }
            SahlUi.applyFont(body)
        })
    }
    private fun showActions(h: Habit) {
        SahlUi.optionsSheet(activity, h.name, listOf(
            SahlUi.Option(text(if (h.isArchived) R.string.habit_unarchive else R.string.habit_archive), R.drawable.ic_restore) {
                repo.archiveHabit(h.id, !h.isArchived) { onMutated(); reload() }
            },
            SahlUi.Option(text(R.string.delete), R.drawable.ic_delete, tint = p.red) {
                SahlUi.confirm(activity, text(R.string.habit_delete), activity.getString(R.string.habit_delete_message, h.name),
                    text(R.string.delete), danger = true) {
                    repo.deleteHabit(h.id) { onMutated(); reload() }
                }
            }
        ))
    }
    private fun createHabit() {
        val box = LinearLayout(activity).apply { orientation = VERTICAL }
        val name = SahlUi.field(activity, text(R.string.habit_name), p)
        val target = SahlUi.field(activity, text(R.string.habit_target), p).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText("1")
        }
        var frequency = HabitFrequency.DAILY
        var goal = HabitGoal.CHECK
        val frequencyRow = LinearLayout(activity).apply { orientation = VERTICAL }
        val goalRow = LinearLayout(activity).apply { orientation = VERTICAL }
        fun choices() {
            frequencyRow.removeAllViews(); goalRow.removeAllViews()
            listOf(HabitFrequency.DAILY to R.string.habit_daily, HabitFrequency.WEEKDAYS to R.string.habit_weekdays,
                HabitFrequency.WEEKLY_TARGET to R.string.habit_weekly).forEach { (f, label) ->
                frequencyRow.addView(SahlUi.chip(activity, text(label), R.drawable.ic_calendar, p, frequency == f) { frequency = f; choices() })
            }
            listOf(HabitGoal.CHECK to R.string.habit_check, HabitGoal.COUNT to R.string.habit_count).forEach { (g, label) ->
                goalRow.addView(SahlUi.chip(activity, text(label), R.drawable.ic_check, p, goal == g) { goal = g; choices() })
            }
            SahlUi.applyFont(box)
        }
        box.addView(name); box.addView(frequencyRow); box.addView(goalRow); box.addView(target)
        box.addView(SahlUi.label(activity, text(R.string.habit_frequency_note), p))
        choices()
        SahlUi.bottomSheet(activity, text(R.string.habit_create), ScrollView(activity).apply { addView(box) }, listOf(
            SahlUi.Action(text(R.string.cancel)),
            SahlUi.Action(text(R.string.save), primary = true) {
                val title = name.text.toString().trim()
                if (title.isNotEmpty()) {
                    val stamp = repo.stamp()
                    val habit = Habit(Ids.uuid(), title, frequencyType = frequency, weekdaysCsv = "1,2,3,4,5",
                        goalType = goal, targetCount = target.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1,
                        createdAt = stamp, updatedAt = stamp)
                    repo.saveHabit(habit) { showArchived = false; onMutated(); reload() }
                }
            }
        ))
    }
}

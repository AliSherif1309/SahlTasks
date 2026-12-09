package com.sahl.tasks

import android.app.Activity
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.View
import android.graphics.Color
import android.widget.TextView
import android.widget.LinearLayout
import android.content.res.ColorStateList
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
    private fun dp(v: Int) = SahlUi.dp(activity, v)
    private val locale get() = activity.resources.configuration.locales[0] ?: Locale.getDefault()
    private fun dateText(date: LocalDate, pattern: String) = date.format(
        DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(DecimalStyle.of(locale)))
    init {
        orientation = VERTICAL
        setPadding(dp(16), dp(8), dp(16), 0)
        addView(ScrollView(activity).apply {
            isFillViewport = true; clipToPadding = false
            setPadding(0, 0, 0, dp(88))
            addView(body, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
    private fun text(id: Int) = activity.getString(id)
    private fun label(value: String, size: Float = 14f, bold: Boolean = false, color: Int = p.ink) =
        SahlUi.label(activity, value, p, size, bold, color)
    private fun progress(value: Int, target: Int) = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = target.coerceAtLeast(1); setProgress(value.coerceIn(0, max), true)
        progressTintList = ColorStateList.valueOf(p.green)
        progressBackgroundTintList = ColorStateList.valueOf(p.greenSoft)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun streak(count: Int) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = SahlUi.shape(p.goldSoft, dp(12))
        addView(SahlUi.icon(activity, R.drawable.ic_habit_streak, p.gold, 24))
        addView(label(activity.getString(R.string.habit_streak, count), 12f, true))
    }
    fun reload() {
        val request = ++generation
        val archived = showArchived
        val today = LocalDate.now()
        selectedEpochDay = selectedEpochDay.coerceIn(today.toEpochDay() - 6, today.toEpochDay())
        repo.io({ Pair(db.habits(), db.habitLogs()) }, { (allHabits, rawLogs) ->
            if (request != generation || activity.isDestroyed) return@io
            val logs = rawLogs.filter { it.deletedAt == 0L }
            val active = allHabits.filter { !it.isArchived }
            val habits = allHabits.filter { it.isArchived == archived }
            val selected = LocalDate.ofEpochDay(selectedEpochDay)
            body.removeAllViews()
            val strip = LinearLayout(activity).apply { tag = "habit_week" }
            for (offset in 6 downTo 0) {
                val date = today.minusDays(offset.toLong())
                val chosen = selected == date
                val column = LinearLayout(activity).apply {
                    orientation = VERTICAL; gravity = Gravity.CENTER
                    minimumHeight = dp(96)
                    contentDescription = dateText(date, "EEEE d MMMM")
                    isSelected = chosen; isClickable = true; isFocusable = true
                    setOnClickListener { selectedEpochDay = date.toEpochDay(); reload() }
                }
                column.addView(label(dateText(date, "EEE"), 12f, color = p.muted).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP) })
                column.addView(label(dateText(date, "d"), 18f, true,
                    if (chosen) Color.WHITE else p.ink).apply {
                    gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                    background = SahlUi.shape(if (chosen) SahlUi.EMERALD else Color.TRANSPARENT,
                        dp(22), dp(1), if (!chosen && date == today) p.gold else Color.TRANSPARENT)
                }, LayoutParams(MATCH_PARENT, dp(44)).apply { setMargins(dp(2), dp(4), dp(2), dp(4)) })
                column.addView(View(activity).apply {
                    background = SahlUi.oval(p.green)
                    visibility = if (logs.any { log -> log.epochDay == date.toEpochDay() && log.value > 0 && active.any { it.id == log.habitId } }) View.VISIBLE else View.INVISIBLE
                }, LayoutParams(dp(5), dp(5)))
                strip.addView(column, LayoutParams(0, WRAP_CONTENT, 1f))
            }
            body.addView(strip)
            if (active.isNotEmpty()) {
                val scheduled = active.filter { h -> HabitEngine.calendar(h, logs, selected.year, selected.monthValue, today)
                    .flatten().filterNotNull().any { it.date == selected && it.status != HabitDayStatus.NOT_SCHEDULED } }
                val completed = scheduled.count { h -> (logs.firstOrNull { it.habitId == h.id && it.epochDay == selectedEpochDay }?.value ?: 0) >= if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1) }
                val summary = SahlUi.card(activity, p, 16).apply { tag = "habit_summary" }
                summary.addView(label(dateText(selected, "EEEE, d MMMM"), 14f, true))
                summary.addView(label(activity.getString(R.string.habit_momentum, completed, scheduled.size), 24f, true), SahlUi.lp(top = dp(8)))
                summary.addView(progress(completed, scheduled.size), LayoutParams(MATCH_PARENT, dp(8)).apply { topMargin = dp(10); bottomMargin = dp(12) })
                summary.addView(streak(active.maxOf { HabitEngine.stats(it, logs, today).currentStreak }), LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                body.addView(summary, SahlUi.lp(top = dp(12), bottom = dp(16)))
            }
            val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            header.addView(label(text(if (archived) R.string.habit_archived_title else R.string.habit_today_title), 18f, true), LayoutParams(0, WRAP_CONTENT, 1f))
            header.addView(SahlUi.chip(activity, text(if (archived) R.string.habit_active else R.string.habit_archived), 0, p) { showArchived = !archived; reload() })
            body.addView(header, SahlUi.lp(top = dp(8), bottom = dp(8)))
            if (habits.isEmpty()) {
                val empty = LinearLayout(activity).apply {
                    orientation = VERTICAL; gravity = Gravity.CENTER
                    setPadding(dp(16), dp(24), dp(16), dp(24)); tag = "habit_empty_state"
                }
                val emblem = android.widget.FrameLayout(activity).apply {
                    background = SahlUi.oval(p.greenSoft)
                    addView(SahlUi.icon(activity, R.drawable.ic_habit_streak, p.green, 24),
                        android.widget.FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                }
                empty.addView(emblem, LayoutParams(dp(64), dp(64)))
                empty.addView(label(text(if (archived) R.string.habit_archived_empty else R.string.habit_empty_title), 22f, true).apply {
                    gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                }, SahlUi.lp(top = dp(16)))
                if (!archived) {
                    empty.addView(label(text(R.string.habit_empty_sub), color = p.muted).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, SahlUi.lp(top = dp(8), bottom = dp(20)))
                    empty.addView(SahlUi.pillButton(activity, text(R.string.habit_first), true, p) { createHabit() }.apply {
                        setCompoundDrawablesRelativeWithIntrinsicBounds(activity.getDrawable(R.drawable.ic_add)?.apply { setTint(Color.WHITE) }, null, null, null)
                        compoundDrawablePadding = dp(8)
                    }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                }
                body.addView(empty, LayoutParams(MATCH_PARENT, 0, 1f))
            }
            habits.forEach { h ->
                val value = logs.firstOrNull { it.habitId == h.id && it.epochDay == selectedEpochDay }?.value ?: 0
                val target = if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
                fun save(next: Int) { val day = selectedEpochDay; repo.setHabitLog(h.id, day, next) { onMutated(); reload() } }
                val card = LinearLayout(activity).apply {
                    orientation = VERTICAL; setPadding(dp(12), dp(16), dp(12), dp(16))
                    background = SahlUi.shape(p.surface, dp(16), dp(1), p.ring); elevation = dp(1).toFloat()
                    setOnClickListener { activity.startActivity(android.content.Intent(activity, HabitDetailActivity::class.java).putExtra(HabitDetailActivity.EXTRA_HABIT_ID, h.id)) }
                    setOnLongClickListener { showActions(h); true }
                }
                val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(View(activity).apply { background = SahlUi.shape(SahlUi.parseColor(h.colorHex, p.green), dp(2)) }, LayoutParams(dp(3), dp(56)).apply { marginEnd = dp(12) })
                val info = LinearLayout(activity).apply { orientation = VERTICAL }
                info.addView(label(h.name, 18f, true))
                val frequency = text(when (h.frequencyType) { HabitFrequency.DAILY -> R.string.habit_daily; HabitFrequency.WEEKDAYS -> R.string.hd_custom_weekdays; else -> R.string.hd_weekly })
                info.addView(label(frequency + " / " + activity.getString(R.string.habit_progress, value, target), 12f, color = p.muted))
                info.addView(streak(HabitEngine.stats(h, logs, today).currentStreak), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
                row.addView(info, LayoutParams(0, WRAP_CONTENT, 1f))
                if (!archived && h.goalType == HabitGoal.CHECK) {
                    row.addView(SahlUi.iconButton(activity, R.drawable.ic_check, text(if (value >= target) R.string.habit_reset else R.string.habit_done), p,
                        if (value >= target) Color.WHITE else p.green) { save(if (value >= target) 0 else target) }.apply {
                        background = SahlUi.ripple(SahlUi.oval(if (value >= target) SahlUi.EMERALD else p.greenSoft), p.green, dp(26))
                        isSelected = value >= target
                    }, LayoutParams(dp(52), dp(52)).apply { marginStart = dp(8) })
                }
                card.addView(row)
                if (!archived && h.goalType == HabitGoal.COUNT) {
                    val controls = LinearLayout(activity).apply { gravity = Gravity.CENTER; background = SahlUi.shape(p.surfaceAlt, dp(24)) }
                    controls.addView(SahlUi.iconButton(activity, R.drawable.ic_minus, text(R.string.habit_decrease), p) { save((value - 1).coerceAtLeast(0)) })
                    controls.addView(label(activity.getString(R.string.habit_progress, value, target), 16f, true).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }, LayoutParams(0, WRAP_CONTENT, 1f))
                    controls.addView(SahlUi.iconButton(activity, R.drawable.ic_add, text(R.string.habit_increase), p) { save((value.toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) })
                    card.addView(controls, SahlUi.lp(top = dp(12)))
                    card.addView(progress(value, target), LayoutParams(MATCH_PARENT, dp(6)).apply { topMargin = dp(12) })
                }
                // The menu remains a separate accessible target without dominating the card.
                row.addView(SahlUi.iconButton(activity, R.drawable.ic_more, text(R.string.habit_actions), p, p.muted) { showActions(h) })
                body.addView(card, SahlUi.lp(top = dp(12)))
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
    fun createHabit() {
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

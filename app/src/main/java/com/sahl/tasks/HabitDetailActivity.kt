package com.sahl.tasks

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale

/** Platform calendar and explicit-save habit editor; unsaved fields survive recreation. */
class HabitDetailActivity : SahlActivity() {
    companion object { const val EXTRA_HABIT_ID = "habit_id" }
    private lateinit var repo: TaskRepo
    private lateinit var body: LinearLayout
    private lateinit var history: LinearLayout
    private lateinit var form: LinearLayout
    private val fields = linkedMapOf<String, EditText>()
    private var habit: Habit? = null
    private var month = YearMonth.now()
    private var frequency = HabitFrequency.DAILY
    private var goal = HabitGoal.CHECK
    private var saved: Bundle? = null
    private val locale: Locale get() = resources.configuration.locales[0]
    private fun number(value: Int) = java.text.NumberFormat.getIntegerInstance(locale).format(value)
    private fun label(id: Int) = getString(id)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun action(parent: LinearLayout, text: String, run: () -> Unit) {
        parent.addView(SahlUi.chip(this, text, R.drawable.ic_edit, p, onClick = run))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepo.get(this)
        saved = savedInstanceState
        month = runCatching { YearMonth.of(savedInstanceState!!.getInt("year"), savedInstanceState.getInt("month")) }.getOrDefault(YearMonth.now())
        body = column().apply { setBackgroundColor(p.bg); setPadding(dp(14), dp(8), dp(14), dp(24)) }
        body.addView(SahlUi.iconButton(this, R.drawable.ic_back, label(R.string.back), p) { finish() })
        body.addView(SahlUi.label(this, label(R.string.hd_title), p, 20f, bold = true))
        history = column(); form = column()
        body.addView(history); body.addView(form)
        // Shared SahlActivity follows the task editor's edge-to-edge, IME and isolated back handling.
        setRoot(ScrollView(this).apply { addView(body) })
        val id = intent.getStringExtra(EXTRA_HABIT_ID) ?: return finish()
        repo.io({ it.habits().firstOrNull { h -> h.id == id } }, { loaded ->
            if (isDestroyed) return@io
            if (loaded == null) { finish(); return@io }
            habit = loaded
            buildForm(loaded)
            reloadHistory()
        })
    }
    private fun field(key: String, title: Int, value: String, numeric: Boolean = false, multiline: Boolean = false) {
        form.addView(SahlUi.label(this, label(title), p, 13f, color = p.muted))
        val edit = SahlUi.field(this, label(title), p, multiline = multiline).apply {
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
            setText(saved?.getString(key) ?: value)
        }
        fields[key] = edit
        form.addView(edit, SahlUi.lp(bottom = dp(8)))
    }
    private fun buildForm(h: Habit) {
        frequency = saved?.getString("frequency")?.let { runCatching { HabitFrequency.valueOf(it) }.getOrNull() } ?: h.frequencyType
        goal = saved?.getString("goal")?.let { runCatching { HabitGoal.valueOf(it) }.getOrNull() } ?: h.goalType
        field("name", R.string.habit_name, h.name)
        field("notes", R.string.hd_notes, h.notes, multiline = true)
        val selectors = column()
        fun renderSelectors() {
            selectors.removeAllViews()
            action(selectors, label(R.string.hd_frequency) + ": " + frequencyLabel(frequency)) {
                SahlUi.optionsSheet(this, label(R.string.hd_frequency), HabitFrequency.values().map { f ->
                    SahlUi.Option(frequencyLabel(f), R.drawable.ic_calendar, frequency == f) { frequency = f; renderSelectors() }
                })
            }
            action(selectors, label(R.string.hd_goal) + ": " + label(if (goal == HabitGoal.CHECK) R.string.habit_check else R.string.habit_count)) {
                SahlUi.optionsSheet(this, label(R.string.hd_goal), HabitGoal.values().map { g ->
                    SahlUi.Option(label(if (g == HabitGoal.CHECK) R.string.habit_check else R.string.habit_count), R.drawable.ic_check, goal == g) { goal = g; renderSelectors() }
                })
            }
            SahlUi.applyFont(selectors)
        }
        form.addView(selectors); renderSelectors()
        field("weekdays", R.string.hd_weekdays, h.weekdaysCsv)
        field("weekly", R.string.hd_weekly_target, h.weeklyTarget.toString(), numeric = true)
        field("target", R.string.habit_target, h.targetCount.toString(), numeric = true)
        field("unit", R.string.hd_unit, h.unitLabel)
        field("color", R.string.hd_color, h.colorHex)
        field("reminder", R.string.hd_reminder, h.reminderTimeMin?.let { String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60) }.orEmpty())
        field("prayer", R.string.hd_prayer, h.prayerAnchor)
        action(form, label(R.string.save)) { save() }
        action(form, label(if (h.isArchived) R.string.habit_unarchive else R.string.habit_archive)) {
            repo.archiveHabit(h.id, !h.isArchived) { finish() }
        }
        action(form, label(R.string.habit_delete)) {
            SahlUi.confirm(this, label(R.string.habit_delete), getString(R.string.habit_delete_message, h.name), label(R.string.delete), danger = true) {
                repo.deleteHabit(h.id) { finish() }
            }
        }
        SahlUi.applyFont(body)
        saved = null
    }
    private fun frequencyLabel(f: HabitFrequency) = label(when (f) {
        HabitFrequency.DAILY -> R.string.habit_daily
        HabitFrequency.WEEKDAYS -> R.string.hd_custom_weekdays
        HabitFrequency.WEEKLY_TARGET -> R.string.hd_weekly
    })
    private fun value(key: String) = fields.getValue(key).text.toString().trim()
    private fun save() {
        val h = habit ?: return
        fun invalid(key: String): Boolean { fields.getValue(key).error = label(R.string.hd_invalid); return false }
        if (value("name").isBlank()) { invalid("name"); return }
        val weekdays = value("weekdays").split(',').filter { it.isNotBlank() }.map { it.trim().toIntOrNull() }
        if (frequency == HabitFrequency.WEEKDAYS && (weekdays.isEmpty() || weekdays.any { it == null || it !in 1..7 })) { invalid("weekdays"); return }
        val weekly = value("weekly").toIntOrNull()
        val target = value("target").toIntOrNull()
        if (weekly == null || weekly !in 1..7) { invalid("weekly"); return }
        if (target == null || target < 1) { invalid("target"); return }
        if (!Regex("#[0-9a-fA-F]{6}").matches(value("color"))) { invalid("color"); return }
        val clock = value("reminder")
        val parts = clock.split(':').map { it.toIntOrNull() }
        val minutes = if (clock.isEmpty()) null else if (parts.size == 2 && parts[0] != null && parts[1] != null && parts[0]!! in 0..23 && parts[1]!! in 0..59) parts[0]!! * 60 + parts[1]!! else { invalid("reminder"); return }
        val prayer = value("prayer").lowercase(Locale.ROOT)
        if (prayer !in listOf("", "fajr", "dhuhr", "asr", "maghrib", "isha")) { invalid("prayer"); return }
        val updated = h.copy(name = value("name"), notes = value("notes"), frequencyType = frequency,
            weekdaysCsv = weekdays.filterNotNull().distinct().sorted().joinToString(","), weeklyTarget = weekly,
            goalType = goal, targetCount = target, unitLabel = value("unit"), colorHex = value("color"), reminderTimeMin = minutes, prayerAnchor = prayer)
        repo.saveHabit(updated) { habit = updated; reloadHistory() }
    }
    private fun reloadHistory() {
        val h = habit ?: return
        repo.io({ it.habitLogs(h.id) }, { logs ->
            if (isDestroyed) return@io
            history.removeAllViews()
            val stats = HabitEngine.stats(h, logs, LocalDate.now())
            val values = listOf(R.string.hd_current to number(stats.currentStreak), R.string.hd_best to number(stats.bestStreak),
                R.string.hd_total to number(stats.totalCompletions), R.string.hd_rate to java.text.NumberFormat.getPercentInstance(locale).format(stats.completionRate30d))
            values.chunked(2).forEach { pair ->
                val row = LinearLayout(this)
                pair.forEach { (title, value) ->
                    val card = SahlUi.card(this, p)
                    card.addView(SahlUi.label(this, label(title), p, 12f))
                    card.addView(SahlUi.label(this, value, p, 20f, bold = true))
                    row.addView(card, SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(4), bottom = dp(4)))
                }
                history.addView(row)
            }
            val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            header.addView(SahlUi.iconButton(this, R.drawable.ic_back, label(R.string.hd_previous), p) { month = month.minusMonths(1); reloadHistory() })
            header.addView(SahlUi.label(this, month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale).withDecimalStyle(DecimalStyle.of(locale))), p, 18f, bold = true), SahlUi.lp(0, WRAP_CONTENT, 1f))
            header.addView(SahlUi.iconButton(this, R.drawable.ic_chevron_right, label(R.string.hd_next), p) { month = month.plusMonths(1); reloadHistory() })
            history.addView(header)
            val weekdays = LinearLayout(this)
            for (day in java.time.DayOfWeek.values()) weekdays.addView(SahlUi.label(this, day.getDisplayName(java.time.format.TextStyle.NARROW, locale), p).apply { gravity = Gravity.CENTER }, SahlUi.lp(0, dp(32), 1f))
            history.addView(weekdays)
            HabitEngine.calendar(h, logs, month.year, month.monthValue, LocalDate.now()).forEach { week ->
                val row = LinearLayout(this)
                week.forEach { cell ->
                    val view = SahlUi.label(this, cell?.let { number(it.date.dayOfMonth) }.orEmpty(), p, 15f).apply {
                        gravity = Gravity.CENTER
                        if (cell != null) {
                            val color = statusColor(cell.status)
                            setTextColor(color)
                            background = SahlUi.shape(p.surface, dp(8), dp(if (cell.status == HabitDayStatus.DONE) 3 else 1), color)
                            alpha = if (cell.status == HabitDayStatus.FUTURE) 0.45f else 1f
                            contentDescription = Fmt.date(this@HabitDetailActivity, cell.date.toEpochDay()) + ", " + label(statusLabel(cell.status))
                            if (cell.date <= LocalDate.now()) setOnClickListener { checkIn(h, logs, cell.date) }
                        }
                    }
                    row.addView(view, SahlUi.lp(0, dp(44), 1f, end = dp(2), bottom = dp(2)))
                }
                history.addView(row)
            }
            HabitDayStatus.values().forEach { state -> history.addView(SahlUi.label(this, label(statusLabel(state)), p, 12f, color = statusColor(state))) }
            SahlUi.applyFont(history)
        })
    }
    private fun statusColor(s: HabitDayStatus): Int = when (s) {
        HabitDayStatus.DONE -> p.green
        HabitDayStatus.PARTIAL -> p.gold
        HabitDayStatus.MISSED -> p.red
        HabitDayStatus.NOT_SCHEDULED -> p.muted
        HabitDayStatus.FUTURE -> p.ink
    }
    private fun statusLabel(s: HabitDayStatus) = when (s) {
        HabitDayStatus.DONE -> R.string.hd_done
        HabitDayStatus.PARTIAL -> R.string.hd_partial
        HabitDayStatus.MISSED -> R.string.hd_missed
        HabitDayStatus.NOT_SCHEDULED -> R.string.hd_not_scheduled
        HabitDayStatus.FUTURE -> R.string.hd_future
    }
    private fun checkIn(h: Habit, logs: List<HabitLog>, date: LocalDate) {
        val log = logs.firstOrNull { it.epochDay == date.toEpochDay() }
        val value = log?.value ?: 0
        if (h.goalType == HabitGoal.CHECK) repo.setHabitLog(h.id, date.toEpochDay(), if (value > 0) 0 else 1, log?.note.orEmpty()) { reloadHistory() }
        else {
            val count = SahlUi.field(this, label(R.string.hd_count), p).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(value.toString()) }
            SahlUi.bottomSheet(this, Fmt.date(this, date.toEpochDay()), count, listOf(SahlUi.Action(label(R.string.cancel)), SahlUi.Action(label(R.string.save), primary = true) {
                count.text.toString().toIntOrNull()?.takeIf { it >= 0 }?.let { n -> repo.setHabitLog(h.id, date.toEpochDay(), n, log?.note.orEmpty()) { reloadHistory() } }
            }))
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("year", month.year); outState.putInt("month", month.monthValue)
        outState.putString("frequency", frequency.name); outState.putString("goal", goal.name)
        fields.forEach { (key, edit) -> outState.putString(key, edit.text.toString()) }
    }
}

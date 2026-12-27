package com.sahl.tasks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.TextStyle
import java.util.Locale

internal object StatsEngine {
    data class DayPoint(val epochDay: Long, val completedTasks: Int, val focusMinutes: Int)

    data class Report(
        val completedToday: Int,
        val completedWeek: Int,
        val completedTotal: Int,
        val activeTasks: Int,
        val overdueTasks: Int,
        val focusTodayMin: Int,
        val focusWeekMin: Int,
        val focusTotalMin: Int,
        val completionStreakDays: Int,
        val habitsDoneToday: Int,
        val habitsScheduledToday: Int,
        val bestHabitStreak: Int,
        val last7Days: List<DayPoint>,
        val previousWeekCompleted: Int = 0,
        val previousWeekFocusMin: Int = 0,
        val last30Days: List<DayPoint> = emptyList(),
        val last30ActivityScores: List<Int> = emptyList(),
        val bestDayOfWeek: DayOfWeek? = null,
    )

    fun compute(
        tasks: List<Task>,
        habits: List<Habit>,
        habitLogs: List<HabitLog>,
        focusSessions: List<FocusSessionLog>,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Report {
        val todayEpoch = today.toEpochDay()
        val weekStart = todayEpoch - 6
        val liveTasks = tasks.filter { it.deletedAt == 0L && it.trashedAt == 0L }
        val activeTasks = liveTasks.count { !it.isCompleted }
        val overdueTasks = liveTasks.count { !it.isCompleted && it.dueDateEpochDay != null && it.dueDateEpochDay < todayEpoch }
        val completedTasks = liveTasks.filter { it.isCompleted }

        val completedByDay = mutableMapOf<Long, Int>()
        for (t in completedTasks) {
            if (t.completedAt > 0L) {
                val day = Instant.ofEpochMilli(t.completedAt).atZone(zone).toLocalDate().toEpochDay()
                completedByDay[day] = (completedByDay[day] ?: 0) + 1
            }
        }

        val focusByDay = mutableMapOf<Long, Int>()
        for (s in focusSessions) {
            if (s.minutes > 0) focusByDay[s.epochDay] = (focusByDay[s.epochDay] ?: 0) + s.minutes
        }

        val last7 = (0..6).map { offset ->
            val d = weekStart + offset
            DayPoint(d, completedByDay[d] ?: 0, focusByDay[d] ?: 0)
        }
        val prevWeekStart = weekStart - 7
        val prevWeekCompleted = (0..6).sumOf { completedByDay[prevWeekStart + it] ?: 0 }
        val prevWeekFocusMin = (0..6).sumOf { focusByDay[prevWeekStart + it] ?: 0 }

        val habitDoneByDay = mutableMapOf<Long, Int>()
        val activeHabits = habits.filter { !it.isArchived && it.deletedAt == 0L }
        val habitTargets = activeHabits.associate { h ->
            h.id to if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
        }
        val liveLogs = habitLogs.filter { it.deletedAt == 0L }
        for (log in liveLogs) {
            val target = habitTargets[log.habitId] ?: continue
            if (log.value >= target) {
                habitDoneByDay[log.epochDay] = (habitDoneByDay[log.epochDay] ?: 0) + 1
            }
        }
        val start30 = todayEpoch - 29
        val last30 = (0..29).map { offset ->
            val d = start30 + offset
            DayPoint(d, completedByDay[d] ?: 0, focusByDay[d] ?: 0)
        }
        val last30Scores = last30.map { pt ->
            pt.completedTasks + (habitDoneByDay[pt.epochDay] ?: 0) + (pt.focusMinutes / 15)
        }
        val bestDow = TaskPowerFeatures.bestDayOfWeek(last30)

        // Consecutive days ending today (or yesterday if nothing completed yet today) with >= 1 completed task.
        var streak = 0
        var cursor = if ((completedByDay[todayEpoch] ?: 0) > 0) todayEpoch else todayEpoch - 1
        while ((completedByDay[cursor] ?: 0) > 0) {
            streak++
            cursor--
        }

        val scheduledToday = activeHabits.filter { h ->
            HabitEngine.calendar(h, liveLogs, today.year, today.monthValue, today)
                .flatten().filterNotNull().any { it.date == today && it.status != HabitDayStatus.NOT_SCHEDULED }
        }
        val habitsDoneToday = scheduledToday.count { h ->
            val target = if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
            (liveLogs.firstOrNull { it.habitId == h.id && it.epochDay == todayEpoch }?.value ?: 0) >= target
        }
        val bestHabitStreak = activeHabits.maxOfOrNull { HabitEngine.stats(it, liveLogs, today).bestStreak } ?: 0

        return Report(
            completedToday = completedByDay[todayEpoch] ?: 0,
            completedWeek = last7.sumOf { it.completedTasks },
            completedTotal = completedTasks.size,
            activeTasks = activeTasks,
            overdueTasks = overdueTasks,
            focusTodayMin = focusByDay[todayEpoch] ?: 0,
            focusWeekMin = last7.sumOf { it.focusMinutes },
            focusTotalMin = focusSessions.sumOf { it.minutes.coerceAtLeast(0) },
            completionStreakDays = streak,
            habitsDoneToday = habitsDoneToday,
            habitsScheduledToday = scheduledToday.size,
            bestHabitStreak = bestHabitStreak,
            last7Days = last7,
            previousWeekCompleted = prevWeekCompleted,
            previousWeekFocusMin = prevWeekFocusMin,
            last30Days = last30,
            last30ActivityScores = last30Scores,
            bestDayOfWeek = bestDow,
        )
    }
}

class StatsActivity : SahlActivity() {
    private lateinit var repo: TaskRepo
    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepo.get(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(6))
        }
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_back, getString(R.string.back), p) { finish() })
        topBar.addView(SahlUi.label(this, getString(R.string.stats_title), p, 20f, bold = true),
            SahlUi.lp(start = dp(6)))
        root.addView(topBar, SahlUi.lp())

        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(28))
        }
        root.addView(ScrollView(this).apply { isFillViewport = true; addView(body) }, SahlUi.lp(MATCH_PARENT, 0, 1f))
        setRoot(root)
    }

    override fun onResume() {
        super.onResume()
        repo.io({ db ->
            StatsEngine.compute(
                db.tasks(), db.habits(), db.habitLogs(), db.focusSessions(), LocalDate.now(),
            )
        }, { report ->
            if (!isDestroyed) render(report)
        })
    }

    private fun render(r: StatsEngine.Report) {
        body.removeAllViews()

        // ---- Top KPI row 1: Completed today & Week ----
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(kpiCard(getString(R.string.stats_completed_today), Fmt.number(this, r.completedToday), p.green),
            SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(6)))
        row1.addView(kpiCard(
            getString(R.string.stats_completed_week),
            Fmt.number(this, r.completedWeek),
            p.green,
            trendText(r.completedWeek, r.previousWeekCompleted),
        ), SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(6)))
        body.addView(row1, SahlUi.lp(bottom = dp(10)))

        // ---- Top KPI row 2: Streak & Focus this week ----
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(kpiCard(getString(R.string.stats_streak), getString(R.string.stats_days_fmt, Fmt.number(this, r.completionStreakDays)), p.gold),
            SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(6)))
        row2.addView(kpiCard(
            getString(R.string.stats_focus_week),
            getString(R.string.stats_min_fmt, Fmt.number(this, r.focusWeekMin)),
            p.gold,
            trendText(r.focusWeekMin, r.previousWeekFocusMin),
        ), SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(6)))
        body.addView(row2, SahlUi.lp(bottom = dp(14)))

        // ---- 30-day Emerald & Gold Activity Heatmap ----
        if (r.last30ActivityScores.isNotEmpty()) {
            val heatCard = SahlUi.card(this, p)
            val heatHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            heatHeader.addView(SahlUi.label(this, getString(R.string.stats_heatmap_title), p, 16f, bold = true),
                SahlUi.lp(0, WRAP_CONTENT, 1f))
            heatHeader.addView(SahlUi.label(this, getString(R.string.stats_heatmap_less), p, 11f, color = p.muted),
                SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(4)))
            listOf(p.surfaceAlt, 0x441E8A70, 0x991E8A70.toInt(), p.green, p.gold).forEach { c ->
                heatHeader.addView(View(this).apply { background = SahlUi.shape(c, dp(3)) },
                    SahlUi.lp(dp(10), dp(10), end = dp(3)))
            }
            heatHeader.addView(SahlUi.label(this, getString(R.string.stats_heatmap_more), p, 11f, color = p.muted))
            heatCard.addView(heatHeader, SahlUi.lp(bottom = dp(10)))
            heatCard.addView(HeatmapView(this, p, r.last30ActivityScores).apply { tag = "stats_heatmap_30d" },
                SahlUi.lp(MATCH_PARENT, dp(96)))
            body.addView(heatCard, SahlUi.lp(bottom = dp(12)))
        }

        // ---- 7-day completion bar chart ----
        val chartCard = SahlUi.card(this, p)
        chartCard.addView(SahlUi.label(this, getString(R.string.stats_last_7_tasks), p, 16f, bold = true),
            SahlUi.lp(bottom = dp(10)))
        val locale = resources.configuration.locales[0] ?: Locale.getDefault()
        val dowFmt = DateTimeFormatter.ofPattern("EEE", locale).withDecimalStyle(DecimalStyle.of(locale))
        val labels = r.last7Days.map { LocalDate.ofEpochDay(it.epochDay).format(dowFmt) }
        chartCard.addView(BarChartView(this, p, r.last7Days.map { it.completedTasks }, labels, p.green),
            SahlUi.lp(MATCH_PARENT, dp(140)))
        body.addView(chartCard, SahlUi.lp(bottom = dp(12)))

        // ---- 7-day focus bar chart ----
        val focusChartCard = SahlUi.card(this, p)
        focusChartCard.addView(SahlUi.label(this, getString(R.string.stats_last_7_focus), p, 16f, bold = true),
            SahlUi.lp(bottom = dp(10)))
        focusChartCard.addView(BarChartView(this, p, r.last7Days.map { it.focusMinutes }, labels, p.gold),
            SahlUi.lp(MATCH_PARENT, dp(130)))
        body.addView(focusChartCard, SahlUi.lp(bottom = dp(12)))

        // ---- Overview breakdown ----
        val summaryCard = SahlUi.card(this, p)
        summaryCard.addView(SahlUi.label(this, getString(R.string.stats_overview), p, 16f, bold = true),
            SahlUi.lp(bottom = dp(8)))
        fun statRow(label: String, value: String, tint: Int = p.ink) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(SahlUi.label(this, label, p, 14f, color = p.muted), SahlUi.lp(0, WRAP_CONTENT, 1f))
            row.addView(SahlUi.label(this, value, p, 15f, bold = true, color = tint))
            summaryCard.addView(row, SahlUi.lp())
        }
        statRow(getString(R.string.stats_active_tasks), Fmt.number(this, r.activeTasks))
        statRow(getString(R.string.stats_overdue_tasks), Fmt.number(this, r.overdueTasks), if (r.overdueTasks > 0) p.red else p.green)
        statRow(getString(R.string.stats_total_completed), Fmt.number(this, r.completedTotal), p.green)
        statRow(getString(R.string.stats_total_focus), getString(R.string.stats_min_fmt, Fmt.number(this, r.focusTotalMin)), p.gold)
        statRow(getString(R.string.stats_habits_today), "${Fmt.number(this, r.habitsDoneToday)} / ${Fmt.number(this, r.habitsScheduledToday)}", p.green)
        statRow(getString(R.string.stats_best_habit_streak), getString(R.string.stats_days_fmt, Fmt.number(this, r.bestHabitStreak)), p.gold)
        r.bestDayOfWeek?.let { dow ->
            statRow(getString(R.string.stats_best_day), dow.getDisplayName(TextStyle.FULL, locale), p.green)
        }
        body.addView(summaryCard, SahlUi.lp())

        SahlUi.applyFont(body)
    }

    private fun trendText(current: Int, previous: Int): Pair<String, Int>? {
        val delta = TaskPowerFeatures.weekTrendDelta(current, previous) ?: return null
        return when {
            delta > 0 -> getString(R.string.stats_vs_last_week_up, Fmt.number(this, delta)) to p.green
            delta < 0 -> getString(R.string.stats_vs_last_week_down, Fmt.number(this, delta)) to p.muted
            else -> getString(R.string.stats_vs_last_week_same) to p.muted
        }
    }

    private fun kpiCard(title: String, value: String, accent: Int, trend: Pair<String, Int>? = null): LinearLayout =
        SahlUi.card(this, p, padDp = 14).apply {
            addView(SahlUi.label(this@StatsActivity, value, p, 24f, bold = true, color = accent))
            addView(SahlUi.label(this@StatsActivity, title, p, 12.5f, color = p.muted), SahlUi.lp(top = dp(4)))
            if (trend != null) {
                addView(SahlUi.label(this@StatsActivity, trend.first, p, 11.5f, bold = true, color = trend.second),
                    SahlUi.lp(top = dp(4)))
            }
        }

    /** 30-day (3 rows × 10 days) Emerald & Gold activity heatmap. */
    private class HeatmapView(
        context: Context,
        private val p: SahlUi.Palette,
        private val scores: List<Int>,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val gap = SahlUi.dp(context, 5).toFloat()
        private val corner = SahlUi.dp(context, 5).toFloat()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (scores.isEmpty()) return
            val cols = 10
            val rows = (scores.size + cols - 1) / cols
            val cellW = ((width - gap * (cols - 1)) / cols).coerceAtLeast(1f)
            val cellH = ((height - gap * (rows - 1)) / rows).coerceAtLeast(1f)
            val maxScore = (scores.maxOrNull() ?: 0).coerceAtLeast(1)
            scores.forEachIndexed { idx, score ->
                val row = idx / cols
                val col = if (layoutDirection == LAYOUT_DIRECTION_RTL) (cols - 1 - (idx % cols)) else (idx % cols)
                val left = col * (cellW + gap)
                val top = row * (cellH + gap)
                val ratio = score.toFloat() / maxScore.toFloat()
                paint.color = when {
                    score <= 0 -> p.surfaceAlt
                    ratio >= 0.85f -> p.gold
                    ratio >= 0.55f -> p.green
                    ratio >= 0.25f -> 0x991E8A70.toInt()
                    else -> 0x441E8A70
                }
                rect.set(left, top, left + cellW, top + cellH)
                canvas.drawRoundRect(rect, corner, corner, paint)
            }
        }
    }

    private class BarChartView(
        context: Context,
        private val p: SahlUi.Palette,
        private val values: List<Int>,
        private val labels: List<String>,
        private val barColor: Int,
    ) : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColor }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.surfaceAlt }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.muted
            textSize = SahlUi.dp(context, 11).toFloat()
            textAlign = Paint.Align.CENTER
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.ink
            textSize = SahlUi.dp(context, 11).toFloat()
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        private val rect = RectF()
        private val radius = SahlUi.dp(context, 6).toFloat()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (values.isEmpty()) return
            val maxVal = (values.maxOrNull() ?: 0).coerceAtLeast(1)
            val topPad = SahlUi.dp(context, 18).toFloat()
            val bottomPad = SahlUi.dp(context, 22).toFloat()
            val chartHeight = (height - topPad - bottomPad).coerceAtLeast(1f)
            val slotW = width.toFloat() / values.size
            val barW = (slotW * 0.48f).coerceAtLeast(SahlUi.dp(context, 8).toFloat())

            values.forEachIndexed { i, v ->
                val cx = slotW * i + slotW / 2f
                val left = cx - barW / 2f
                val right = cx + barW / 2f
                val bottom = height - bottomPad
                rect.set(left, topPad, right, bottom)
                canvas.drawRoundRect(rect, radius, radius, trackPaint)
                if (v > 0) {
                    val h = (chartHeight * (v.toFloat() / maxVal)).coerceAtLeast(radius * 2f)
                    rect.set(left, bottom - h, right, bottom)
                    canvas.drawRoundRect(rect, radius, radius, barPaint)
                    canvas.drawText(Fmt.number(context, v), cx, bottom - h - SahlUi.dp(context, 4), valuePaint)
                }
                canvas.drawText(labels.getOrElse(i) { "" }, cx, height - SahlUi.dp(context, 5).toFloat(), textPaint)
            }
        }
    }
}

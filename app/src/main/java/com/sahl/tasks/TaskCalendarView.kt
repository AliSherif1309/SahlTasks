package com.sahl.tasks

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.chrono.HijrahDate
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

internal object CalendarEngine {
    /** Returns a 6-row or 5-row grid of dates (null for leading/trailing padding cells). */
    fun monthCells(month: YearMonth, firstDayOfWeek: DayOfWeek): List<LocalDate?> {
        val first = month.atDay(1)
        val lead = (first.dayOfWeek.value - firstDayOfWeek.value + 7) % 7
        val total = lead + month.lengthOfMonth()
        val rows = (total + 6) / 7
        return List(rows * 7) { idx ->
            val day = idx - lead + 1
            if (day in 1..month.lengthOfMonth()) month.atDay(day) else null
        }
    }

    fun tasksByDay(tasks: List<Task>): Map<Long, List<Task>> =
        tasks.asSequence()
            .filter { it.deletedAt == 0L && it.trashedAt == 0L && !it.isCompleted && it.dueDateEpochDay != null }
            .groupBy { requireNotNull(it.dueDateEpochDay) }
            .mapValues { (_, list) -> TaskRules.sort(list, SortMode.DUE, SmartView.ALL) }

    fun hijriLabel(date: LocalDate, locale: Locale): String = runCatching {
        val hijri = HijrahDate.from(date)
        DateTimeFormatter.ofPattern("d MMMM yyyy", locale)
            .withDecimalStyle(DecimalStyle.of(locale))
            .format(hijri)
    }.getOrDefault("")

    fun hijriMonthSpan(month: YearMonth, locale: Locale): String = runCatching {
        val fmt = DateTimeFormatter.ofPattern("MMMM yyyy", locale).withDecimalStyle(DecimalStyle.of(locale))
        val start = fmt.format(HijrahDate.from(month.atDay(1)))
        val end = fmt.format(HijrahDate.from(month.atEndOfMonth()))
        if (start == end) start else "$start – $end"
    }.getOrDefault("")
}

internal class TaskCalendarView(
    context: Context,
    private val p: SahlUi.Palette,
    private val onAddForDay: (Long) -> Unit,
    private val onOpen: (Task) -> Unit,
    private val onComplete: (Task) -> Unit,
) : LinearLayout(context) {

    var displayedMonth: YearMonth = YearMonth.now()
    var selectedEpochDay: Long = Fmt.today()

    private val body = LinearLayout(context).apply { orientation = VERTICAL }
    private var lastTasks: List<Task> = emptyList()
    private var lastToday: Long = Fmt.today()

    private fun dp(v: Int) = SahlUi.dp(context, v)
    private val locale: Locale get() = context.resources.configuration.locales[0] ?: Locale.getDefault()

    init {
        orientation = VERTICAL
        addView(ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(dp(14), dp(4), dp(14), dp(16))
            addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun render(tasks: List<Task>, today: Long) {
        lastTasks = tasks
        lastToday = today
        val todayDate = LocalDate.ofEpochDay(today)
        val selectedDate = LocalDate.ofEpochDay(selectedEpochDay)
        val byDay = CalendarEngine.tasksByDay(tasks)
        val loc = locale
        val firstDow = WeekFields.of(loc).firstDayOfWeek

        body.removeAllViews()

        // ---- Month navigation card ----
        val calCard = SahlUi.card(context, p, padDp = 12)
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(SahlUi.iconButton(context, R.drawable.ic_chevron_left, context.getString(R.string.cal_prev_month), p) {
            displayedMonth = displayedMonth.minusMonths(1)
            render(lastTasks, lastToday)
        })
        val titleCol = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", loc).withDecimalStyle(DecimalStyle.of(loc))
        titleCol.addView(SahlUi.label(context, displayedMonth.atDay(1).format(monthFmt), p, 17f, bold = true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        })
        val hijriMonth = CalendarEngine.hijriMonthSpan(displayedMonth, loc)
        if (hijriMonth.isNotEmpty()) {
            titleCol.addView(SahlUi.label(context, hijriMonth, p, 12f, color = p.gold).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            }, SahlUi.lp(top = dp(1)))
        }
        header.addView(titleCol, SahlUi.lp(0, WRAP_CONTENT, 1f))
        if (displayedMonth != YearMonth.from(todayDate) || selectedEpochDay != today) {
            header.addView(SahlUi.chip(context, context.getString(R.string.today), 0, p, selected = false) {
                displayedMonth = YearMonth.from(todayDate)
                selectedEpochDay = today
                render(lastTasks, lastToday)
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(2)))
        }
        header.addView(SahlUi.iconButton(context, R.drawable.ic_chevron_right, context.getString(R.string.cal_next_month), p) {
            displayedMonth = displayedMonth.plusMonths(1)
            render(lastTasks, lastToday)
        })
        calCard.addView(header, SahlUi.lp(bottom = dp(8)))

        // ---- Weekday header row ----
        val dowRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        for (i in 0 until 7) {
            val dow = DayOfWeek.of((firstDow.value - 1 + i) % 7 + 1)
            dowRow.addView(SahlUi.label(context, dow.getDisplayName(TextStyle.SHORT, loc), p, 12f, bold = true, color = p.muted).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setSingleLine(true)
            }, LayoutParams(0, WRAP_CONTENT, 1f))
        }
        calCard.addView(dowRow, SahlUi.lp(bottom = dp(6)))

        // ---- Month grid ----
        val cells = CalendarEngine.monthCells(displayedMonth, firstDow)
        val dayFmt = DateTimeFormatter.ofPattern("d", loc).withDecimalStyle(DecimalStyle.of(loc))
        cells.chunked(7).forEach { week ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            week.forEach { date ->
                if (date == null) {
                    row.addView(View(context), LayoutParams(0, dp(46), 1f))
                } else {
                    val epoch = date.toEpochDay()
                    val isToday = date == todayDate
                    val isSelected = epoch == selectedEpochDay
                    val dayTasks = byDay[epoch].orEmpty()
                    val cell = LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        minimumHeight = dp(46)
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        background = SahlUi.ripple(
                            when {
                                isSelected -> SahlUi.shape(SahlUi.EMERALD, dp(12))
                                isToday -> SahlUi.shape(p.goldSoft, dp(12), dp(1), p.gold)
                                else -> null
                            },
                            p.green, dp(12),
                        )
                        isClickable = true
                        isFocusable = true
                        isSelected = isSelected
                        setOnClickListener {
                            selectedEpochDay = epoch
                            render(lastTasks, lastToday)
                        }
                    }
                    cell.addView(SahlUi.label(
                        context, date.format(dayFmt), p, 14f,
                        bold = isSelected || isToday,
                        color = when {
                            isSelected -> Color.WHITE
                            isToday -> p.green
                            else -> p.ink
                        },
                    ).apply {
                        gravity = Gravity.CENTER
                        textAlignment = View.TEXT_ALIGNMENT_CENTER
                    })
                    val dots = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER
                    }
                    val dotColors = dayTasks.take(3).map { t ->
                        when {
                            isSelected -> SahlUi.GOLD
                            epoch < today -> p.red
                            t.priority > 0 -> p.priorityColor(t.priority)
                            else -> p.green
                        }
                    }
                    dotColors.forEachIndexed { i, c ->
                        dots.addView(View(context).apply { background = SahlUi.oval(c) },
                            LayoutParams(dp(5), dp(5)).apply { if (i > 0) marginStart = dp(2) })
                    }
                    cell.addView(dots, LayoutParams(WRAP_CONTENT, dp(6)).apply { topMargin = dp(2) })
                    row.addView(cell, LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) })
                }
            }
            calCard.addView(row, SahlUi.lp())
        }
        body.addView(calCard, SahlUi.lp(bottom = dp(12)))

        // ---- Selected day agenda ----
        val dayTasks = byDay[selectedEpochDay].orEmpty()
        val agendaHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dateCol = LinearLayout(context).apply { orientation = VERTICAL }
        val fullDate = DateTimeFormatter.ofPattern("EEEE, d MMMM", loc).withDecimalStyle(DecimalStyle.of(loc)).format(selectedDate)
        dateCol.addView(SahlUi.label(context, fullDate, p, 16f, bold = true))
        val hijriDay = CalendarEngine.hijriLabel(selectedDate, loc)
        if (hijriDay.isNotEmpty()) {
            dateCol.addView(SahlUi.label(context, hijriDay, p, 12.5f, color = p.muted), SahlUi.lp(top = dp(1)))
        }
        agendaHeader.addView(dateCol, SahlUi.lp(0, WRAP_CONTENT, 1f))
        agendaHeader.addView(SahlUi.chip(context, context.getString(R.string.add_task), R.drawable.ic_add, p, selected = true) {
            onAddForDay(selectedEpochDay)
        })
        body.addView(agendaHeader, SahlUi.lp(bottom = dp(8)))

        if (dayTasks.isEmpty()) {
            val emptyCard = SahlUi.card(context, p)
            emptyCard.addView(SahlUi.label(context, context.getString(R.string.cal_empty_day), p, 14f, color = p.muted).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            })
            body.addView(emptyCard, SahlUi.lp())
        } else {
            dayTasks.forEach { task ->
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = SahlUi.ripple(SahlUi.shape(p.surface, dp(14), dp(1), p.ring), p.green, dp(14))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onOpen(task) }
                }
                val checkHit = FrameLayout(context).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = context.getString(R.string.mark_complete)
                    setOnClickListener { onComplete(task) }
                    addView(View(context).apply {
                        background = SahlUi.oval(Color.TRANSPARENT, dp(2), p.priorityColor(task.priority))
                    }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                }
                row.addView(checkHit, SahlUi.lp(dp(38), dp(38), end = dp(8)))
                val info = LinearLayout(context).apply { orientation = VERTICAL }
                info.addView(SahlUi.label(context, task.title, p, 15f, bold = true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                task.dueTimeMin?.let { mins ->
                    info.addView(SahlUi.label(context, Fmt.time(context, mins), p, 12.5f, color = p.green), SahlUi.lp(top = dp(2)))
                }
                row.addView(info, SahlUi.lp(0, WRAP_CONTENT, 1f))
                body.addView(row, SahlUi.lp(bottom = dp(6)))
            }
        }
        SahlUi.applyFont(body)
    }
}

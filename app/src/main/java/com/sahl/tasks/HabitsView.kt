package com.sahl.tasks

import android.app.Activity
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.View
import android.graphics.Color
import android.graphics.drawable.LayerDrawable
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.LinearLayout
import android.content.res.ColorStateList
import android.widget.ProgressBar
import android.widget.ScrollView
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/** Small platform-only habit screen. Repository work stays on its existing serial executor. */
class HabitsView(private val activity: Activity, private val db: TaskDb,
    private val onMutated: () -> Unit) : LinearLayout(activity) {
    private val p = SahlUi.palette(activity)
    private val repo = TaskRepo.get(activity)
    var selectedEpochDay: Long = LocalDate.now().toEpochDay()
    var windowEndEpochDay: Long = LocalDate.now().toEpochDay()
    private val body = LinearLayout(activity).apply { orientation = VERTICAL }
    private val bannerHost = HabitNoteUi.BannerHost(activity, p, bottomMarginDp = 84)
    private var generation = 0
    var showArchived = false
    private val emeraldAccent = 0xFF0D9488.toInt()
    private val goldAccent = 0xFFD4A359.toInt()
    private fun dp(v: Int) = SahlUi.dp(activity, v)
    private val locale get() = activity.resources.configuration.locales[0] ?: Locale.getDefault()
    private fun dateText(date: LocalDate, pattern: String) = date.format(
        DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(DecimalStyle.of(locale)))
    private fun tint(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)
    private fun formatNumber(value: Int): String =
        NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = false }.format(value)
    private fun dayColors(status: HabitDayStatus, scheduledIndicator: Boolean = false): Pair<Int, Int> = when (status) {
        HabitDayStatus.DONE -> tint(emeraldAccent, 56) to emeraldAccent
        HabitDayStatus.PARTIAL -> tint(goldAccent, 51) to goldAccent
        HabitDayStatus.MISSED -> tint(p.red, 36) to tint(p.red, 155)
        HabitDayStatus.FUTURE, HabitDayStatus.NOT_SCHEDULED ->
            if (scheduledIndicator) p.surfaceAlt to tint(emeraldAccent, 128)
            else p.surfaceAlt to Color.TRANSPARENT
    }
    private fun statusLabel(status: HabitDayStatus): Int = when (status) {
        HabitDayStatus.DONE -> R.string.hd_done
        HabitDayStatus.PARTIAL -> R.string.hd_partial
        HabitDayStatus.MISSED -> R.string.hd_missed
        HabitDayStatus.NOT_SCHEDULED -> R.string.hd_not_scheduled
        HabitDayStatus.FUTURE -> R.string.hd_future
    }
    private fun rangeTitle(start: LocalDate, end: LocalDate): String = when {
        start.year == end.year && start.monthValue == end.monthValue -> dateText(end, "LLLL yyyy")
        start.year == end.year -> "${dateText(start, "MMM")} \u2013 ${dateText(end, "MMM yyyy")}"
        else -> "${dateText(start, "MMM yyyy")} \u2013 ${dateText(end, "MMM yyyy")}"
    }
    init {
        orientation = VERTICAL
        val overlay = FrameLayout(activity)
        overlay.addView(ScrollView(activity).apply {
            isFillViewport = true; clipToPadding = false
            setPadding(dp(16), dp(8), dp(16), dp(88))
            addView(body, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        overlay.addView(bannerHost.view, bannerHost.layoutParams())
        addView(overlay, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
    private fun openNoteSheet(h: Habit, day: Long, existingNote: String, isAutoPrompt: Boolean = false) {
        HabitNoteUi.showNoteSheet(
            activity = activity,
            p = p,
            habit = h,
            epochDay = day,
            existingNote = existingNote,
            isAutoPrompt = isAutoPrompt,
            onSave = { noteText ->
                repo.setHabitLogNote(h.id, day, noteText) {
                    onMutated()
                    reload()
                    if (noteText.isNotBlank()) bannerHost.show(text(R.string.habit_note_saved))
                    else if (existingNote.isNotBlank()) bannerHost.show(text(R.string.habit_note_cleared))
                }
            },
            onClear = {
                repo.setHabitLogNote(h.id, day, "") {
                    onMutated()
                    reload()
                    bannerHost.show(text(R.string.habit_note_cleared))
                }
            },
        )
    }
    private fun onHabitCompleted(h: Habit, day: Long, existingNote: String) {
        if (h.promptNoteOnCheckIn) {
            openNoteSheet(h, day, existingNote, isAutoPrompt = true)
        } else {
            val actionLabel = text(if (existingNote.isBlank()) R.string.habit_note_add else R.string.habit_note_edit)
            bannerHost.show(activity.getString(R.string.habit_checked_in_msg, h.name), actionLabel) {
                openNoteSheet(h, day, existingNote, isAutoPrompt = false)
            }
        }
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
    private fun missedLabel(daysAgo: Int): String = when (daysAgo) {
        1 -> text(R.string.habit_missed_yesterday)
        2 -> text(R.string.habit_missed_two_days)
        else -> activity.getString(R.string.habit_missed_days_ago, daysAgo)
    }
    private fun dayStatusBadge(bucket: HabitDayBucket, isToday: Boolean): TextView {
        val isCatchUp = bucket == HabitDayBucket.CATCH_UP
        val labelRes = when {
            isCatchUp -> R.string.habit_badge_catchup
            isToday -> R.string.habit_not_scheduled_today
            else -> R.string.habit_badge_not_scheduled
        }
        return label(text(labelRes), 11f, true, if (isCatchUp) p.gold else p.muted).apply {
            tag = "habit_day_status_badge"
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = if (isCatchUp) {
                SahlUi.shape(p.goldSoft, dp(10), dp(1), p.gold)
            } else {
                SahlUi.shape(p.surface, dp(10), dp(1), p.ring)
            }
        }
    }
    private fun missedBadge(h: Habit, missed: HabitMissedCatchup, today: LocalDate, target: Int, logs: List<HabitLog>): LinearLayout {
        val badgeText = missedLabel(missed.daysAgo)
        return LinearLayout(activity).apply {
            tag = "habit_missed_badge"
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = SahlUi.ripple(SahlUi.shape(p.goldSoft, dp(12), dp(1), p.gold), p.gold, dp(12))
            isClickable = true
            isFocusable = true
            contentDescription = activity.getString(R.string.habit_catchup_action_desc, badgeText)
            addView(SahlUi.icon(activity, R.drawable.ic_time, p.gold, 16), LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
            addView(label(badgeText, 12f, true, p.ink))
            addView(label(text(R.string.habit_catchup_action), 12f, true, p.gold), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
            setOnClickListener { showCatchupSheet(h, missed, today, target, logs) }
        }
    }
    private fun showCatchupSheet(h: Habit, missed: HabitMissedCatchup, today: LocalDate, target: Int, logs: List<HabitLog>) {
        val missedOptionLabel = if (missed.daysAgo == 1) {
            text(R.string.habit_catchup_log_yesterday)
        } else {
            activity.getString(R.string.habit_catchup_log_date, dateText(missed.missedDate, "EEE, d MMM"))
        }
        fun logComplete(date: LocalDate) {
            val day = date.toEpochDay()
            val existing = logs.firstOrNull { it.habitId == h.id && it.epochDay == day }
            val existingNote = existing?.note.orEmpty()
            val wasDone = (existing?.value ?: 0) >= target
            val next = if (h.goalType == HabitGoal.CHECK) 1 else maxOf(existing?.value ?: 0, target)
            SahlSound.playComplete(activity)
            repo.setHabitLog(h.id, day, next, existingNote) {
                onMutated()
                reload()
                if (!wasDone && next >= target) onHabitCompleted(h, day, existingNote)
            }
        }
        SahlUi.optionsSheet(activity, h.name, listOf(
            SahlUi.Option(missedOptionLabel, R.drawable.ic_check, tint = p.gold) { logComplete(missed.missedDate) },
            SahlUi.Option(text(R.string.habit_catchup_log_today), R.drawable.ic_today, tint = p.green) { logComplete(today) },
        ))
    }
    fun reload() {
        val request = ++generation
        val archived = showArchived
        val today = LocalDate.now()
        val window = HabitEngine.dayWindow(
            LocalDate.ofEpochDay(selectedEpochDay),
            LocalDate.ofEpochDay(windowEndEpochDay),
            today,
        )
        selectedEpochDay = window.selectedDate.toEpochDay()
        windowEndEpochDay = window.windowEndDate.toEpochDay()
        repo.io({ Pair(db.habits(), db.habitLogs()) }, { (allHabits, rawLogs) ->
            if (request != generation || activity.isDestroyed) return@io
            val logs = rawLogs.filter { it.deletedAt == 0L }
            val active = allHabits.filter { !it.isArchived }
            val habits = allHabits.filter { it.isArchived == archived }
            val selected = window.selectedDate
            body.removeAllViews()
            val navBar = LinearLayout(activity).apply {
                tag = "habit_week_nav"
                gravity = Gravity.CENTER_VERTICAL
            }
            val canPrev = HabitEngine.canShiftWindow(window, -1, today)
            val canNext = HabitEngine.canShiftWindow(window, 1, today)
            fun shiftWeek(deltaWeeks: Long) {
                val next = HabitEngine.shiftWindowByWeeks(window, deltaWeeks, today)
                selectedEpochDay = next.selectedDate.toEpochDay()
                windowEndEpochDay = next.windowEndDate.toEpochDay()
                reload()
            }
            navBar.addView(SahlUi.iconButton(activity, R.drawable.ic_chevron_left, text(R.string.habit_prev_week), p,
                if (canPrev) p.ink else p.muted) {
                if (canPrev) shiftWeek(-1)
            }.apply {
                isEnabled = canPrev
                alpha = if (canPrev) 1f else 0.35f
            })
            navBar.addView(label(rangeTitle(window.startDate, window.windowEndDate), 15f, true).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener { showGlobalCalendarSheet(active, logs, today) }
            }, LayoutParams(0, WRAP_CONTENT, 1f))
            navBar.addView(SahlUi.iconButton(activity, R.drawable.ic_calendar, text(R.string.habit_calendar_open), p, p.green) {
                showGlobalCalendarSheet(active, logs, today)
            }.apply {
                tag = "habit_calendar_btn"
                background = SahlUi.ripple(SahlUi.oval(p.greenSoft), p.green, dp(22))
            }, LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) })
            navBar.addView(SahlUi.iconButton(activity, R.drawable.ic_chevron_right, text(R.string.habit_next_week), p,
                if (canNext) p.ink else p.muted) {
                if (canNext) shiftWeek(1)
            }.apply {
                isEnabled = canNext
                alpha = if (canNext) 1f else 0.35f
            })
            body.addView(navBar, SahlUi.lp(bottom = dp(4)))

            val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop * 2
            val strip = object : LinearLayout(activity) {
                private var downX = 0f
                private var downY = 0f
                private var swiping = false
                override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.x
                            downY = ev.y
                            swiping = false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = abs(ev.x - downX)
                            val dy = abs(ev.y - downY)
                            if (dx > touchSlop && dx > dy * 1.2f) {
                                swiping = true
                                parent?.requestDisallowInterceptTouchEvent(true)
                                return true
                            }
                        }
                    }
                    return super.onInterceptTouchEvent(ev)
                }
                override fun onTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        if (swiping && event.actionMasked == MotionEvent.ACTION_UP) {
                            val dx = event.x - downX
                            if (abs(dx) > touchSlop) {
                                val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL || SahlUi.isArabic(activity)
                                val swipeDeltaWeeks = if (dx > 0f) (if (isRtl) 1L else -1L) else (if (isRtl) -1L else 1L)
                                if (HabitEngine.canShiftWindow(window, swipeDeltaWeeks, today)) {
                                    shiftWeek(swipeDeltaWeeks)
                                }
                            }
                        }
                        swiping = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    return super.onTouchEvent(event)
                }
            }.apply { tag = "habit_week" }
            for (date in window.days) {
                val chosen = selected == date
                val daySummary = HabitEngine.globalDaySummary(active, logs, date, today)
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
                    val dotColor = when (daySummary.status) {
                        HabitDayStatus.DONE -> p.green
                        HabitDayStatus.PARTIAL -> p.gold
                        else -> p.green
                    }
                    background = SahlUi.oval(dotColor)
                    visibility = if (daySummary.status == HabitDayStatus.DONE || daySummary.status == HabitDayStatus.PARTIAL) View.VISIBLE else View.INVISIBLE
                }, LayoutParams(dp(5), dp(5)))
                strip.addView(column, LayoutParams(0, WRAP_CONTENT, 1f))
            }
            body.addView(strip)
            if (selected != today || window.windowEndDate != today) {
                val jumpRow = LinearLayout(activity).apply { gravity = Gravity.CENTER }
                jumpRow.addView(SahlUi.chip(activity, text(R.string.habit_jump_today), R.drawable.ic_today, p, selected = true) {
                    selectedEpochDay = today.toEpochDay()
                    windowEndEpochDay = today.toEpochDay()
                    reload()
                }.apply { tag = "habit_today_btn" })
                body.addView(jumpRow, SahlUi.lp(top = dp(4), bottom = dp(4)))
            }
            if (active.isNotEmpty()) {
                val selectedSummary = HabitEngine.globalDaySummary(active, logs, selected, today)
                val summary = SahlUi.card(activity, p, 16).apply { tag = "habit_summary" }
                summary.addView(label(dateText(selected, "EEEE, d MMMM"), 14f, true))
                summary.addView(label(activity.getString(R.string.habit_momentum, selectedSummary.completedCount, selectedSummary.scheduledCount), 24f, true), SahlUi.lp(top = dp(8)))
                summary.addView(progress(selectedSummary.completedCount, selectedSummary.scheduledCount), LayoutParams(MATCH_PARENT, dp(8)).apply { topMargin = dp(10); bottomMargin = dp(12) })
                summary.addView(streak(active.maxOf { HabitEngine.stats(it, logs, today).currentStreak }), LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                body.addView(summary, SahlUi.lp(top = dp(12), bottom = dp(16)))
            }
            val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            val sectionTitle = when {
                archived -> text(R.string.habit_archived_title)
                selected == today -> text(R.string.habit_today_title)
                else -> activity.getString(R.string.habit_day_title, dateText(selected, "EEE, d MMM"))
            }
            header.addView(label(sectionTitle, 18f, true), LayoutParams(0, WRAP_CONTENT, 1f))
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
            if (habits.isNotEmpty()) {
                if (archived) {
                    habits.forEach { h -> addHabitCard(HabitDayEntry(h, HabitDayBucket.SCHEDULED), true, selected, today, logs) }
                } else {
                    val isToday = selected == today
                    val partition = HabitEngine.partitionForDay(habits, logs, selected, today)
                    if (partition.scheduled.isEmpty()) {
                        body.addView(label(text(if (isToday) R.string.habit_none_scheduled_today else R.string.habit_none_scheduled_day),
                            14f, color = p.muted).apply { tag = "habit_no_scheduled_today" }, SahlUi.lp(top = dp(4), bottom = dp(8)))
                    } else {
                        partition.scheduled.forEach { addHabitCard(it, false, selected, today, logs) }
                    }
                    if (partition.other.isNotEmpty()) {
                        body.addView(label(text(if (isToday) R.string.habit_not_scheduled_today else R.string.habit_not_scheduled_day),
                            14f, true, p.muted).apply { tag = "habit_not_scheduled_header" }, SahlUi.lp(top = dp(20), bottom = dp(4)))
                        partition.other.forEach { addHabitCard(it, false, selected, today, logs) }
                    }
                }
            }
            SahlUi.applyFont(body)
        })
    }
    private fun addHabitCard(entry: HabitDayEntry, archived: Boolean, selected: LocalDate, today: LocalDate, logs: List<HabitLog>) {
        val h = entry.habit
        val isNonScheduled = !archived && entry.bucket != HabitDayBucket.SCHEDULED
        val log = logs.firstOrNull { it.habitId == h.id && it.epochDay == selectedEpochDay }
        val value = log?.value ?: 0
        val existingNote = log?.note?.trim().orEmpty()
        val target = if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
        fun save(next: Int) {
            val newlyCompleted = value < target && next >= target
            if (newlyCompleted) SahlSound.playComplete(activity)
            val day = selectedEpochDay
            repo.setHabitLog(h.id, day, next, existingNote) {
                onMutated()
                reload()
                if (newlyCompleted) onHabitCompleted(h, day, existingNote)
            }
        }
        val card = LinearLayout(activity).apply {
            orientation = VERTICAL; setPadding(dp(12), dp(16), dp(12), dp(16))
            background = SahlUi.shape(if (isNonScheduled) p.surfaceAlt else p.surface, dp(16), dp(1), p.ring)
            elevation = if (isNonScheduled) 0f else dp(1).toFloat()
            setOnClickListener { activity.startActivity(android.content.Intent(activity, HabitDetailActivity::class.java).putExtra(HabitDetailActivity.EXTRA_HABIT_ID, h.id)) }
            setOnLongClickListener { showActions(h, log); true }
        }
        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(View(activity).apply {
            background = SahlUi.shape(SahlUi.parseColor(h.colorHex, p.green), dp(2))
            alpha = if (!archived && entry.bucket == HabitDayBucket.NOT_SCHEDULED) 0.55f else 1f
        }, LayoutParams(dp(3), dp(56)).apply { marginEnd = dp(12) })
        val info = LinearLayout(activity).apply { orientation = VERTICAL }
        info.addView(label(h.name, 18f, true))
        if (isNonScheduled) {
            info.addView(dayStatusBadge(entry.bucket, selected == today), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(4); bottomMargin = dp(2)
            })
        }
        val frequency = text(when (h.frequencyType) { HabitFrequency.DAILY -> R.string.habit_daily; HabitFrequency.WEEKDAYS -> R.string.hd_custom_weekdays; else -> R.string.hd_weekly })
        info.addView(label(frequency + " / " + activity.getString(R.string.habit_progress, value, target), 12f, color = p.muted))
        info.addView(streak(HabitEngine.stats(h, logs, today).currentStreak), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        if (existingNote.isNotEmpty()) {
            val noteRow = LinearLayout(activity).apply {
                tag = "habit_note_indicator"
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = SahlUi.ripple(SahlUi.shape(p.surfaceAlt, dp(10), dp(1), p.ring), p.green, dp(10))
                isClickable = true
                isFocusable = true
                contentDescription = text(R.string.habit_note_indicator_desc)
                addView(SahlUi.icon(activity, R.drawable.ic_notes, p.green, 14), LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
                addView(label(existingNote.lineSequence().first(), 12f, color = p.muted).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LayoutParams(0, WRAP_CONTENT, 1f))
                setOnClickListener { openNoteSheet(h, selectedEpochDay, existingNote) }
            }
            info.addView(noteRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        if (!archived) {
            entry.recentMissed?.let { missed ->
                info.addView(missedBadge(h, missed, today, target, logs), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            }
            val companion = WorshipHabitTemplates.companionFor(activity, h)
            if (companion != null && SahlPrayerStateClient.isPackageInstalled(activity, companion.first)) {
                val (pkg, actionRes) = companion
                val goldAccent = 0xFFE5BC54.toInt()
                val actionChip = LinearLayout(activity).apply {
                    tag = "habit_companion_action"
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = SahlUi.ripple(
                        SahlUi.shape(if (p.dark) 0xFF0E2A22.toInt() else p.greenSoft, dp(14), dp(1), if (p.dark) goldAccent else p.green),
                        p.green,
                        dp(14),
                    )
                    addView(SahlUi.icon(activity, R.drawable.ic_send, if (p.dark) goldAccent else p.green, 13),
                        LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(5) })
                    addView(label(text(actionRes), 12f, bold = true, color = if (p.dark) goldAccent else p.green))
                    setOnClickListener { SahlPrayerStateClient.launchCompanionApp(activity, pkg) }
                }
                info.addView(actionChip, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            }
        }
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
        row.addView(SahlUi.iconButton(activity, R.drawable.ic_more, text(R.string.habit_actions), p, p.muted) { showActions(h, log) })
        body.addView(card, SahlUi.lp(top = dp(12)))
    }
    private fun showActions(h: Habit, log: HabitLog? = null) {
        val options = mutableListOf<SahlUi.Option>()
        if (!h.isArchived && log != null && (log.value > 0 || log.note.isNotBlank())) {
            options += SahlUi.Option(
                text(if (log.note.isBlank()) R.string.habit_note_add else R.string.habit_note_edit),
                R.drawable.ic_notes,
                tint = p.green,
            ) {
                openNoteSheet(h, selectedEpochDay, log.note)
            }
        }
        options += SahlUi.Option(text(if (h.isArchived) R.string.habit_unarchive else R.string.habit_archive), R.drawable.ic_restore) {
            repo.archiveHabit(h.id, !h.isArchived) { onMutated(); reload() }
        }
        options += SahlUi.Option(text(R.string.delete), R.drawable.ic_delete, tint = p.red) {
            SahlUi.confirm(activity, text(R.string.habit_delete), activity.getString(R.string.habit_delete_message, h.name),
                text(R.string.delete), danger = true) {
                repo.deleteHabit(h.id) { onMutated(); reload() }
            }
        }
        SahlUi.optionsSheet(activity, h.name, options)
    }
    private fun showGlobalCalendarSheet(active: List<Habit>, logs: List<HabitLog>, today: LocalDate) {
        val selected = LocalDate.ofEpochDay(selectedEpochDay)
        var month = YearMonth.from(selected)
        val minDate = HabitEngine.minNavigableDate(today)
        val titleView = label("", 18f, true).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }
        val grid = LinearLayout(activity).apply { orientation = VERTICAL }
        val selectedSummary = HabitEngine.globalDaySummary(active, logs, selected, today)
        val selectedDateText = Fmt.date(activity, selected.toEpochDay())
        val summaryLineText = if (selectedSummary.scheduledCount == 0) {
            activity.getString(R.string.habit_calendar_day_none, selectedDateText)
        } else {
            activity.getString(
                R.string.habit_calendar_day_summary,
                selectedDateText,
                selectedSummary.completedCount,
                selectedSummary.scheduledCount,
            )
        }
        lateinit var sheet: android.app.Dialog
        fun selectDay(date: LocalDate) {
            val updated = HabitEngine.dayWindow(date, LocalDate.ofEpochDay(windowEndEpochDay), today)
            selectedEpochDay = updated.selectedDate.toEpochDay()
            windowEndEpochDay = updated.windowEndDate.toEpochDay()
            sheet.dismiss()
            reload()
        }
        val activeIds = active.map { it.id }.toSet()
        val notedDays = logs.filter { it.deletedAt == 0L && it.note.isNotBlank() && it.habitId in activeIds }.map { it.epochDay }.toSet()
        fun render() {
            titleView.text = month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale).withDecimalStyle(DecimalStyle.of(locale)))
            grid.removeAllViews()
            HabitEngine.globalCalendar(active, logs, month.year, month.monthValue, today).forEach { week ->
                val weekRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                week.forEach { cell ->
                    val tile = cell?.let { day ->
                        val isToday = day.date == today
                        val isSelected = day.date == selected
                        val hasNote = day.date.toEpochDay() in notedDays
                        val (fill, border) = dayColors(day.status, day.scheduledIndicator)
                        val dayLabel = label(formatNumber(day.date.dayOfMonth), 15f,
                            isToday || isSelected || day.status == HabitDayStatus.DONE,
                            if (border == Color.TRANSPARENT && !isToday && !isSelected) p.muted else p.ink).apply {
                            gravity = Gravity.CENTER
                            textAlignment = View.TEXT_ALIGNMENT_CENTER
                            setPadding(0, 0, 0, 0)
                            setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                            val tileBackground = SahlUi.shape(fill, dp(10), dp(1), border)
                            background = when {
                                isSelected -> LayerDrawable(arrayOf(
                                    SahlUi.shape(p.surface, dp(12), dp(2), SahlUi.EMERALD), tileBackground
                                )).apply { setLayerInset(1, dp(3), dp(3), dp(3), dp(3)) }
                                isToday -> LayerDrawable(arrayOf(
                                    SahlUi.shape(p.surface, dp(12), dp(1), p.ink), tileBackground
                                )).apply { setLayerInset(1, dp(3), dp(3), dp(3), dp(3)) }
                                else -> tileBackground
                            }
                            val labelRes = if (day.scheduledIndicator) R.string.hd_scheduled else statusLabel(day.status)
                            val formattedDate = Fmt.date(activity, day.date.toEpochDay())
                            contentDescription = if (day.scheduledCount > 0 && day.date <= today) {
                                activity.getString(R.string.habit_calendar_day_summary, formattedDate, day.completedCount, day.scheduledCount)
                            } else {
                                activity.getString(R.string.hd_day_status, formattedDate, text(labelRes))
                            }
                        }
                        HabitNoteUi.wrapCalendarTile(activity, dayLabel, hasNote, goldAccent).apply {
                            if (day.date <= today && day.date >= minDate) {
                                isClickable = true
                                isFocusable = true
                                setOnClickListener { selectDay(day.date) }
                            }
                        }
                    }
                    val slot = object : FrameLayout(activity) {
                        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                            val side = (MeasureSpec.getSize(widthMeasureSpec) - dp(4)).coerceIn(0, dp(48))
                            tile?.layoutParams?.apply { width = side; height = side }
                            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(side + dp(4), MeasureSpec.EXACTLY))
                        }
                    }
                    if (tile != null) slot.addView(tile, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
                    weekRow.addView(slot, LayoutParams(0, WRAP_CONTENT, 1f))
                }
                grid.addView(weekRow)
            }
            SahlUi.applyFont(grid)
        }
        val card = SahlUi.card(activity, p, 10)
        card.addView(label(summaryLineText, 13f, true, p.green).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, SahlUi.lp(bottom = dp(6)))
        card.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(SahlUi.iconButton(activity, R.drawable.ic_chevron_left, text(R.string.hd_previous), p) {
                month = month.minusMonths(1); render()
            })
            addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(SahlUi.iconButton(activity, R.drawable.ic_chevron_right, text(R.string.hd_next), p) {
                month = month.plusMonths(1); render()
            })
        })
        card.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            DayOfWeek.values().forEach { day ->
                addView(label(day.getDisplayName(TextStyle.NARROW, locale), 12f, color = p.muted).apply {
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                }, LayoutParams(0, dp(32), 1f))
            }
        })
        card.addView(grid)
        card.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            listOf(HabitDayStatus.DONE, HabitDayStatus.PARTIAL, HabitDayStatus.MISSED).forEachIndexed { index, status ->
                addView(View(activity).apply { background = SahlUi.oval(dayColors(status).second) },
                    SahlUi.lp(dp(8), dp(8), start = if (index == 0) 0 else dp(8), end = dp(4)))
                addView(label(text(statusLabel(status)), 11f, color = p.muted))
            }
            addView(View(activity).apply {
                background = SahlUi.oval(Color.TRANSPARENT, dp(1), tint(emeraldAccent, 165))
            }, SahlUi.lp(dp(8), dp(8), start = dp(8), end = dp(4)))
            addView(label(text(R.string.hd_scheduled), 11f, color = p.muted))
        }, SahlUi.lp(top = dp(10), bottom = dp(4)))
        render()
        sheet = SahlUi.bottomSheet(activity, text(R.string.habit_calendar_title), card, listOf(
            SahlUi.Action(text(R.string.today)) {
                selectedEpochDay = today.toEpochDay()
                windowEndEpochDay = today.toEpochDay()
                reload()
            },
            SahlUi.Action(text(R.string.close), primary = true),
        ))
    }
    fun createHabit() {
        val initial = Habit(Ids.uuid(), "", weekdaysCsv = "1,2,3,4,5", colorHex = "#0D9488")
        val editor = HabitEditor(activity, p, initial, showTemplates = true)
        lateinit var sheet: android.app.Dialog
        sheet = SahlUi.bottomSheet(activity, text(R.string.habit_create), editor, listOf(
            SahlUi.Action(text(R.string.cancel)),
            SahlUi.Action(text(R.string.save), primary = true, dismiss = false) {
                editor.read(initial)?.let { habit ->
                    sheet.dismiss()
                    editor.selectedCompanionPackage()?.let { pkg ->
                        WorshipHabitTemplates.bindCompanion(activity, habit.id, pkg)
                    }
                    val stamp = repo.stamp()
                    repo.saveHabit(habit.copy(createdAt = stamp, updatedAt = stamp)) {
                        showArchived = false
                        onMutated()
                        reload()
                    }
                }
            }
        ))
        repo.io({ AdhanUnionBridge.query(activity.applicationContext) }, { entries ->
            if (!activity.isFinishing && !activity.isDestroyed && sheet.isShowing && entries.isNotEmpty()) {
                editor.updatePrayerEntries(entries)
            }
        })
    }
}

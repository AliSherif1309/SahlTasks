package com.sahl.tasks

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.TextStyle

private const val HABIT_EMERALD = 0xFF0D9488.toInt()
private const val HABIT_GOLD = 0xFFD4A359.toInt()

private fun Context.habitColumn() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
private fun Context.habitRow() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
private fun Context.habitDp(value: Int) = SahlUi.dp(this, value)
private fun Context.habitNumber(value: Int) =
    NumberFormat.getIntegerInstance(resources.configuration.locales[0]).apply { isGroupingUsed = false }.format(value)

private fun tint(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

class HabitDetailActivity : SahlActivity() {
    companion object { const val EXTRA_HABIT_ID = "habit_id" }

    private lateinit var repo: TaskRepo
    private lateinit var body: LinearLayout
    private lateinit var title: TextView
    private lateinit var accent: View
    private lateinit var editButton: View
    private lateinit var history: LinearLayout
    private lateinit var form: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var bannerHost: HabitNoteUi.BannerHost
    private var editor: HabitEditor? = null
    private var habit: Habit? = null
    private var month = YearMonth.now()
    private var editing = false
    private val locale get() = resources.configuration.locales[0]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepo.get(this)
        savedInstanceState?.let { month = YearMonth.of(it.getInt("year"), it.getInt("month")) }
        editing = savedInstanceState?.getBoolean("editing") == true
        title = SahlUi.label(this, "", p, 21f, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        }
        accent = View(this)
        editButton = SahlUi.iconButton(this, R.drawable.ic_edit, getString(R.string.hd_edit), p) {
            setEditing(!editing)
        }.apply { visibility = View.INVISIBLE }
        val header = habitRow().apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(SahlUi.iconButton(this@HabitDetailActivity, R.drawable.ic_arrow_back, getString(R.string.back), p) { finish() })
            addView(accent, SahlUi.lp(dp(8), dp(8), start = dp(6), end = dp(8)))
            addView(title, SahlUi.lp(0, WRAP_CONTENT, 1f))
            addView(editButton)
        }
        history = habitColumn()
        form = habitColumn().apply { visibility = View.GONE }
        body = habitColumn().apply {
            setPadding(dp(14), dp(6), dp(14), dp(24))
            addView(history)
            addView(form, SahlUi.lp(top = dp(16)))
        }
        scroll = ScrollView(this).apply { addView(body) }
        bannerHost = HabitNoteUi.BannerHost(this, p, bottomMarginDp = 16)
        val content = habitColumn().apply {
            setBackgroundColor(p.bg)
            isFocusableInTouchMode = true
            addView(header)
            addView(scroll, SahlUi.lp(MATCH_PARENT, 0, 1f))
        }
        setRoot(FrameLayout(this).apply {
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(bannerHost.view, bannerHost.layoutParams())
        })
        val id = intent.getStringExtra(EXTRA_HABIT_ID) ?: return finish()
        repo.io({ it.habits().firstOrNull { h -> h.id == id } }, { loaded ->
            if (isDestroyed || isFinishing) return@io
            if (loaded == null) { finish(); return@io }
            habit = loaded
            updateHeader(loaded)
            buildForm(loaded, savedInstanceState?.getBundle("editor"))
            setEditing(editing, moveScroll = false)
            reloadHistory()
        })
    }

    private fun updateHeader(h: Habit) {
        title.text = h.name
        accent.background = SahlUi.oval(SahlUi.parseColor(h.colorHex, HABIT_EMERALD))
        editButton.visibility = View.VISIBLE
    }

    private fun setEditing(open: Boolean, moveScroll: Boolean = true) {
        editing = open
        editButton.isSelected = open
        editButton.contentDescription = getString(if (open) R.string.hd_close_editor else R.string.hd_edit)
        form.visibility = if (open) View.VISIBLE else View.GONE
        if (moveScroll) scroll.post { scroll.smoothScrollTo(0, if (open) form.top else 0) }
    }

    private fun buildForm(h: Habit, saved: Bundle?) {
        val inputs = HabitEditor(this, p, h, saved, includeNotes = true)
        editor = inputs
        form.addView(SahlUi.card(this, p).apply {
            addView(SahlUi.label(this@HabitDetailActivity, getString(R.string.hd_edit), p, 18f, bold = true))
            addView(inputs, SahlUi.lp(top = dp(12)))
        })
        val save = action(R.string.hd_save, R.drawable.ic_check, color = 0xFF071F1C.toInt(), fill = HABIT_EMERALD) {
            val current = habit ?: return@action
            val updated = inputs.read(current) ?: return@action
            repo.saveHabit(updated) {
                if (isDestroyed || isFinishing) return@saveHabit
                habit = updated
                updateHeader(updated)
                setEditing(false)
                reloadHistory()
            }
        }
        form.addView(save, SahlUi.lp(top = dp(14)))
        form.addView(habitRow().apply {
            addView(action(if (h.isArchived) R.string.hd_unarchive else R.string.hd_archive,
                if (h.isArchived) R.drawable.ic_restore else R.drawable.ic_archive) {
                repo.archiveHabit(h.id, !h.isArchived) { finish() }
            }, SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(4)))
            addView(action(R.string.delete, R.drawable.ic_delete, color = p.red, border = p.red) {
                val name = habit?.name ?: h.name
                SahlUi.bottomSheet(this@HabitDetailActivity, getString(R.string.habit_delete),
                    SahlUi.label(this@HabitDetailActivity, getString(R.string.habit_delete_message, name), p), listOf(
                        SahlUi.Action(getString(R.string.cancel)),
                        SahlUi.Action(getString(R.string.delete), primary = true, danger = true) {
                            repo.deleteHabit(h.id) { finish() }
                        }
                    )
                )
            }, SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(4)))
        }, SahlUi.lp(top = dp(8)))
        SahlUi.applyFont(form)
    }

    private fun action(label: Int, icon: Int, color: Int = p.ink, fill: Int = p.surface,
        border: Int = p.ring, onClick: () -> Unit) = TextView(this).apply {
        text = getString(label)
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(color)
        gravity = Gravity.CENTER
        minHeight = dp(50)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        val vector = requireNotNull(getDrawable(icon)).mutate().apply { setTint(color) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(vector, null, null, null)
        compoundDrawablePadding = dp(6)
        background = SahlUi.ripple(SahlUi.shape(fill, dp(16), dp(1), border), color, dp(16))
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun reloadHistory() {
        val h = habit ?: return
        repo.io({ it.habitLogs(h.id) }, { logs ->
            if (isDestroyed || isFinishing || habit !== h) return@io
            val today = LocalDate.now()
            val stats = HabitEngine.stats(h, logs, today)
            history.removeAllViews()
            history.addView(habitRow().apply {
                addStat(R.string.hd_current, habitNumber(stats.currentStreak), R.drawable.ic_habit_streak, HABIT_GOLD)
                addStat(R.string.hd_best, habitNumber(stats.bestStreak), R.drawable.ic_star, HABIT_GOLD)
            })
            history.addView(habitRow().apply {
                addStat(R.string.hd_total, habitNumber(stats.totalCompletions), R.drawable.ic_done_all, HABIT_EMERALD)
                addStat(R.string.hd_rate, NumberFormat.getPercentInstance(locale).format(stats.completionRate30d),
                    R.drawable.ic_calendar, HABIT_EMERALD)
            }, SahlUi.lp(top = dp(8)))
            history.addView(calendar(h, logs, today), SahlUi.lp(top = dp(14)))
            SahlUi.applyFont(history)
        })
    }

    private fun LinearLayout.addStat(label: Int, value: String, icon: Int, accentColor: Int) {
        val card = SahlUi.card(this@HabitDetailActivity, p, 12).apply {
            background = SahlUi.shape(p.surface, dp(16), dp(1), p.ring)
            val badge = FrameLayout(this@HabitDetailActivity).apply {
                background = SahlUi.shape(tint(accentColor, 38), dp(10))
                addView(SahlUi.icon(this@HabitDetailActivity, icon, accentColor),
                    FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            }
            addView(badge, SahlUi.lp(dp(34), dp(34)))
            addView(SahlUi.label(this@HabitDetailActivity, value, p, 24f, bold = true), SahlUi.lp(top = dp(3)))
            addView(SahlUi.label(this@HabitDetailActivity, getString(label), p, 12f, color = p.muted))
        }
        addView(card, SahlUi.lp(0, MATCH_PARENT, 1f, start = if (childCount == 0) 0 else dp(8)))
    }

    private fun calendar(h: Habit, logs: List<HabitLog>, today: LocalDate): LinearLayout {
        val title = SahlUi.label(this, "", p, 18f, bold = true).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }
        val grid = habitColumn()
        val notesSection = habitColumn()
        val logsByDay = logs.filter { it.deletedAt == 0L }.associateBy { it.epochDay }
        fun render() {
            title.text = month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale).withDecimalStyle(DecimalStyle.of(locale)))
            grid.removeAllViews()
            HabitEngine.calendar(h, logs, month.year, month.monthValue, today).forEach { week ->
                grid.addView(habitRow().apply {
                    week.forEach { cell ->
                        val tile = cell?.let { day ->
                            val highlight = day.date == today
                            val log = logsByDay[day.date.toEpochDay()]
                            val hasNote = log?.note?.isNotBlank() == true
                            val (fill, border) = dayColors(day.status, day.scheduledIndicator)
                            val dayLabel = SahlUi.label(this@HabitDetailActivity, habitNumber(day.date.dayOfMonth), p, 15f,
                                bold = highlight || day.status == HabitDayStatus.DONE,
                                color = if (border == Color.TRANSPARENT && !highlight) p.muted else p.ink).apply {
                                gravity = Gravity.CENTER
                                textAlignment = View.TEXT_ALIGNMENT_CENTER
                                setPadding(0, 0, 0, 0)
                                setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                                val tileBackground = SahlUi.shape(fill, dp(10), dp(1), border)
                                background = if (highlight) android.graphics.drawable.LayerDrawable(arrayOf(
                                    SahlUi.shape(p.surface, dp(12), dp(1), p.ink), tileBackground
                                )).apply { setLayerInset(1, dp(3), dp(3), dp(3), dp(3)) } else tileBackground
                                val labelRes = if (day.scheduledIndicator) R.string.hd_scheduled else statusLabel(day.status)
                                val formattedDate = Fmt.date(this@HabitDetailActivity, day.date.toEpochDay())
                                contentDescription = getString(
                                    if (hasNote) R.string.hd_day_has_note else R.string.hd_day_status,
                                    formattedDate,
                                    getString(labelRes),
                                )
                            }
                            HabitNoteUi.wrapCalendarTile(this@HabitDetailActivity, dayLabel, hasNote, HABIT_GOLD).apply {
                                if (day.date <= today) {
                                    isFocusable = true
                                    setOnClickListener { checkIn(h, logs, day.date) }
                                    if (log != null && (log.value > 0 || hasNote)) {
                                        setOnLongClickListener {
                                            openNoteSheet(h, day.date.toEpochDay(), log.note)
                                            true
                                        }
                                    }
                                }
                            }
                        }
                        // The weight supplies the available column width before the child is measured.
                        val slot = object : FrameLayout(this@HabitDetailActivity) {
                            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                                val side = (MeasureSpec.getSize(widthMeasureSpec) - dp(4)).coerceIn(0, dp(52))
                                tile?.layoutParams?.apply { width = side; height = side }
                                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(side + dp(4), MeasureSpec.EXACTLY))
                            }
                        }
                        if (tile != null) slot.addView(tile, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
                        addView(slot, SahlUi.lp(0, WRAP_CONTENT, 1f))
                    }
                })
            }
            notesSection.removeAllViews()
            val monthStart = month.atDay(1).toEpochDay()
            val monthEnd = month.atEndOfMonth().toEpochDay()
            val notedLogs = logs
                .filter { it.deletedAt == 0L && it.epochDay in monthStart..monthEnd && it.note.isNotBlank() }
                .sortedByDescending { it.epochDay }
            if (notedLogs.isNotEmpty()) {
                val notesCard = SahlUi.card(this@HabitDetailActivity, p, 12).apply { tag = "hd_notes_history_card" }
                notesCard.addView(SahlUi.label(this@HabitDetailActivity, getString(R.string.hd_notes_history), p, 14f, bold = true))
                notedLogs.forEach { log ->
                    val itemRow = habitRow().apply {
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        background = SahlUi.ripple(SahlUi.shape(p.surfaceAlt, dp(12), dp(1), p.ring), p.green, dp(12))
                        isClickable = true
                        isFocusable = true
                        addView(SahlUi.icon(this@HabitDetailActivity, R.drawable.ic_notes, HABIT_EMERALD, 16),
                            SahlUi.lp(dp(16), dp(16), end = dp(10)))
                        val textCol = habitColumn().apply {
                            addView(SahlUi.label(this@HabitDetailActivity, Fmt.date(this@HabitDetailActivity, log.epochDay), p, 13f, bold = true))
                            addView(SahlUi.label(this@HabitDetailActivity, log.note.trim(), p, 13f, color = p.muted).apply {
                                maxLines = 3
                                ellipsize = TextUtils.TruncateAt.END
                            }, SahlUi.lp(top = dp(2)))
                        }
                        addView(textCol, SahlUi.lp(0, WRAP_CONTENT, 1f))
                        addView(SahlUi.icon(this@HabitDetailActivity, R.drawable.ic_edit, p.muted, 18),
                            SahlUi.lp(dp(18), dp(18), start = dp(8)))
                        setOnClickListener { openNoteSheet(h, log.epochDay, log.note) }
                    }
                    notesCard.addView(itemRow, SahlUi.lp(top = dp(8)))
                }
                notesSection.addView(notesCard, SahlUi.lp(top = dp(12)))
            }
            SahlUi.applyFont(grid)
            SahlUi.applyFont(notesSection)
        }
        val card = SahlUi.card(this, p, 10)
        card.addView(habitRow().apply {
            addView(SahlUi.iconButton(this@HabitDetailActivity, R.drawable.ic_chevron_left, getString(R.string.hd_previous), p) {
                month = month.minusMonths(1); render()
            })
            addView(title, SahlUi.lp(0, WRAP_CONTENT, 1f))
            addView(SahlUi.iconButton(this@HabitDetailActivity, R.drawable.ic_chevron_right, getString(R.string.hd_next), p) {
                month = month.plusMonths(1); render()
            })
        })
        card.addView(habitRow().apply {
            DayOfWeek.values().forEach { day ->
                addView(SahlUi.label(this@HabitDetailActivity, day.getDisplayName(TextStyle.NARROW, locale), p, 12f, color = p.muted).apply {
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                }, SahlUi.lp(0, dp(32), 1f))
            }
        })
        card.addView(grid)
        card.addView(habitRow().apply {
            gravity = Gravity.CENTER
            listOf(HabitDayStatus.DONE, HabitDayStatus.PARTIAL, HabitDayStatus.MISSED).forEachIndexed { index, status ->
                addView(View(this@HabitDetailActivity).apply { background = SahlUi.oval(dayColors(status).second) },
                    SahlUi.lp(dp(8), dp(8), start = if (index == 0) 0 else dp(8), end = dp(4)))
                addView(SahlUi.label(this@HabitDetailActivity, getString(statusLabel(status)), p, 11f, color = p.muted))
            }
            addView(View(this@HabitDetailActivity).apply {
                background = SahlUi.oval(Color.TRANSPARENT, dp(1), tint(HABIT_EMERALD, 165))
            }, SahlUi.lp(dp(8), dp(8), start = dp(8), end = dp(4)))
            addView(SahlUi.label(this@HabitDetailActivity, getString(R.string.hd_scheduled), p, 11f, color = p.muted))
        }, SahlUi.lp(top = dp(10), bottom = dp(4)))
        render()
        return habitColumn().apply {
            addView(card)
            addView(notesSection)
        }
    }

    private fun dayColors(status: HabitDayStatus, scheduledIndicator: Boolean = false): Pair<Int, Int> = when (status) {
        HabitDayStatus.DONE -> tint(HABIT_EMERALD, 56) to HABIT_EMERALD
        HabitDayStatus.PARTIAL -> tint(HABIT_GOLD, 51) to HABIT_GOLD
        HabitDayStatus.MISSED -> tint(p.red, 36) to tint(p.red, 155)
        HabitDayStatus.FUTURE, HabitDayStatus.NOT_SCHEDULED ->
            if (scheduledIndicator) p.surfaceAlt to tint(HABIT_EMERALD, 128)
            else p.surfaceAlt to Color.TRANSPARENT
    }

    private fun statusLabel(status: HabitDayStatus) = when (status) {
        HabitDayStatus.DONE -> R.string.hd_done
        HabitDayStatus.PARTIAL -> R.string.hd_partial
        HabitDayStatus.MISSED -> R.string.hd_missed
        HabitDayStatus.NOT_SCHEDULED -> R.string.hd_not_scheduled
        HabitDayStatus.FUTURE -> R.string.hd_future
    }

    private fun openNoteSheet(h: Habit, day: Long, existingNote: String, isAutoPrompt: Boolean = false) {
        HabitNoteUi.showNoteSheet(
            activity = this,
            p = p,
            habit = h,
            epochDay = day,
            existingNote = existingNote,
            isAutoPrompt = isAutoPrompt,
            onSave = { noteText ->
                repo.setHabitLogNote(h.id, day, noteText) {
                    reloadHistory()
                    if (noteText.isNotBlank()) bannerHost.show(getString(R.string.habit_note_saved))
                    else if (existingNote.isNotBlank()) bannerHost.show(getString(R.string.habit_note_cleared))
                }
            },
            onClear = {
                repo.setHabitLogNote(h.id, day, "") {
                    reloadHistory()
                    bannerHost.show(getString(R.string.habit_note_cleared))
                }
            },
        )
    }

    private fun onHabitCompleted(h: Habit, day: Long, existingNote: String) {
        if (h.promptNoteOnCheckIn) {
            openNoteSheet(h, day, existingNote, isAutoPrompt = true)
        } else {
            val actionLabel = getString(if (existingNote.isBlank()) R.string.habit_note_add else R.string.habit_note_edit)
            bannerHost.show(getString(R.string.habit_checked_in_msg, h.name), actionLabel) {
                openNoteSheet(h, day, existingNote, isAutoPrompt = false)
            }
        }
    }

    private fun checkIn(h: Habit, logs: List<HabitLog>, date: LocalDate) {
        val day = date.toEpochDay()
        val log = logs.firstOrNull { it.epochDay == day }
        val value = log?.value ?: 0
        val existingNote = log?.note?.trim().orEmpty()
        val target = if (h.goalType == HabitGoal.CHECK) 1 else h.targetCount.coerceAtLeast(1)
        fun update(count: Int) {
            val newlyCompleted = value < target && count >= target
            if (newlyCompleted) SahlSound.playComplete(this)
            repo.setHabitLog(h.id, day, count, existingNote) {
                reloadHistory()
                if (newlyCompleted) onHabitCompleted(h, day, existingNote)
            }
        }
        if (h.goalType == HabitGoal.CHECK) {
            if (value == 0) {
                update(1)
            } else {
                val content = habitColumn()
                if (existingNote.isNotEmpty()) {
                    content.addView(SahlUi.label(this, existingNote, p, 14f, color = p.muted).apply {
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = SahlUi.shape(p.surfaceAlt, dp(12), dp(1), p.ring)
                    }, SahlUi.lp(bottom = dp(8)))
                }
                lateinit var sheet: android.app.Dialog
                content.addView(SahlUi.sheetRow(
                    this, p,
                    getString(if (existingNote.isBlank()) R.string.habit_note_add else R.string.habit_note_edit),
                    R.drawable.ic_notes, iconTint = p.green,
                ) {
                    sheet.dismiss()
                    openNoteSheet(h, day, existingNote)
                })
                content.addView(SahlUi.sheetRow(
                    this, p,
                    getString(R.string.habit_reset),
                    R.drawable.ic_close, iconTint = p.red,
                ) {
                    sheet.dismiss()
                    update(0)
                })
                sheet = SahlUi.bottomSheet(this, Fmt.date(this, day), content)
            }
        } else {
            var count = value
            val content = habitColumn()
            val picker = HabitStepper(this, p, R.string.hd_count, count, 0..Int.MAX_VALUE, editable = true) { count = it }
            content.addView(picker)
            lateinit var sheet: android.app.Dialog
            if (value > 0 || existingNote.isNotEmpty()) {
                if (existingNote.isNotEmpty()) {
                    content.addView(SahlUi.label(this, existingNote, p, 13f, color = p.muted).apply {
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        background = SahlUi.shape(p.surfaceAlt, dp(12), dp(1), p.ring)
                    }, SahlUi.lp(top = dp(10)))
                }
                content.addView(SahlUi.sheetRow(
                    this, p,
                    getString(if (existingNote.isBlank()) R.string.habit_note_add else R.string.habit_note_edit),
                    R.drawable.ic_notes, iconTint = p.green,
                ) {
                    sheet.dismiss()
                    openNoteSheet(h, day, existingNote)
                }, SahlUi.lp(top = dp(8)))
            }
            sheet = SahlUi.bottomSheet(this, Fmt.date(this, day), content, listOf(
                SahlUi.Action(getString(R.string.cancel)),
                SahlUi.Action(getString(R.string.save), primary = true) { update(count) }
            ))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("year", month.year)
        outState.putInt("month", month.monthValue)
        outState.putBoolean("editing", editing)
        editor?.let { outState.putBundle("editor", it.state()) }
    }
}

/** Same controls and validation for editing an existing habit and creating a new one. */
internal class HabitEditor(
    private val activity: Activity,
    private val p: SahlUi.Palette,
    initial: Habit,
    saved: Bundle? = null,
    includeNotes: Boolean = false,
    showTemplates: Boolean = false,
    prayerEntries: List<AdhanUnionBridge.Prayer> = emptyList(),
) : LinearLayout(activity) {
    private var livePrayerEntries: List<AdhanUnionBridge.Prayer> = prayerEntries
    private val locale get() = activity.resources.configuration.locales[0]
    private var frequency = saved?.getString("frequency")?.let(HabitFrequency::valueOf) ?: initial.frequencyType
    private var goal = saved?.getString("goal")?.let(HabitGoal::valueOf) ?: initial.goalType
    private val weekdays = (saved?.getIntArray("days")?.toList()
        ?: initial.weekdaysCsv.split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { day -> day in 1..7 } }).toMutableSet()
    private var weekly = saved?.getInt("weekly") ?: initial.weeklyTarget.coerceIn(1, 7)
    private var target = saved?.getInt("target") ?: initial.targetCount.coerceAtLeast(1)
    private var color = saved?.getString("color") ?: initial.colorHex
    private var reminders = normalizeHabitReminderTimes(saved?.getIntArray("reminders")?.toList() ?: initial.reminderTimes())
    private var prayer = saved?.getString("prayer") ?: initial.prayerAnchor
    private var promptNoteOnCheckIn = saved?.getBoolean("promptNoteOnCheckIn") ?: initial.promptNoteOnCheckIn
    private var selectedTemplateId: String? = saved?.getString("selectedTemplateId")
    private val name = input(R.string.habit_name, saved?.getString("name") ?: initial.name)
    private val notes = if (includeNotes) input(R.string.hd_notes, saved?.getString("notes") ?: initial.notes, multiline = true) else null
    private val unit = input(R.string.hd_unit, saved?.getString("unit") ?: initial.unitLabel)
    private val templateRow = activity.habitRow().apply { tag = "habit_quick_templates_row" }
    private val frequencyRowHost = activity.habitColumn()
    private val goalRowHost = activity.habitColumn()
    private val swatchRowHost = activity.habitColumn()
    private val prayerRowHost = activity.habitColumn()
    private val weekdayPicker = activity.habitColumn().apply { tag = "habit_weekday_picker" }
    private val weekdayError = SahlUi.label(activity, activity.getString(R.string.hd_select_day), p, 13f, color = p.red).apply {
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val weeklyPicker = HabitStepper(activity, p, R.string.hd_weekly, weekly, 1..7, R.string.hd_days_per_week) { weekly = it }
        .apply { tag = "habit_weekly_picker" }
    private val countPicker = activity.habitColumn().apply { tag = "habit_count_picker" }
    private val reminderSection = activity.habitColumn()
    private val promptNoteSection = activity.habitColumn().apply { tag = "habit_prompt_note_toggle" }

    init {
        orientation = VERTICAL
        isFocusableInTouchMode = true
        if (showTemplates) {
            addView(heading(R.string.habit_quick_templates), SahlUi.lp(top = 0, bottom = dp(6)))
            addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(templateRow)
            }, SahlUi.lp(bottom = dp(12)))
            renderTemplates()
        }
        addInput(R.string.habit_name, name, top = 0)
        notes?.let { addInput(R.string.hd_notes, it) }
        addView(heading(R.string.hd_frequency), SahlUi.lp(top = dp(14), bottom = dp(5)))
        addView(frequencyRowHost)
        weekdayPicker.addView(weekdayChips())
        weekdayPicker.addView(weekdayError, SahlUi.lp(top = dp(4)))
        addView(weekdayPicker, SahlUi.lp(top = dp(6)))
        addView(weeklyPicker, SahlUi.lp(top = dp(6)))
        addView(heading(R.string.hd_goal), SahlUi.lp(top = dp(14), bottom = dp(5)))
        addView(goalRowHost)
        countPicker.addView(heading(R.string.habit_target), SahlUi.lp(top = dp(8), bottom = dp(5)))
        countPicker.addView(HabitStepper(activity, p, R.string.habit_target, target, 1..Int.MAX_VALUE, editable = true) { target = it })
        countPicker.addInput(R.string.hd_unit, unit)
        addView(countPicker)
        addView(heading(R.string.hd_color), SahlUi.lp(top = dp(14)))
        addView(swatchRowHost)
        addView(heading(R.string.hd_reminder), SahlUi.lp(top = dp(14), bottom = dp(5)))
        addView(reminderSection)
        addView(heading(R.string.hd_prayer), SahlUi.lp(top = dp(14), bottom = dp(5)))
        addView(prayerRowHost)
        addView(promptNoteSection, SahlUi.lp(top = dp(14)))
        renderChoiceRows()
        renderReminders()
        renderPromptNoteToggle()
        updateVisibility()
        SahlUi.applyFont(this)
    }

    private fun renderChoiceRows() {
        frequencyRowHost.removeAllViews()
        frequencyRowHost.addView(choices(listOf(HabitFrequency.DAILY to R.string.habit_daily,
            HabitFrequency.WEEKDAYS to R.string.hd_custom_weekdays, HabitFrequency.WEEKLY_TARGET to R.string.hd_weekly), frequency) {
            frequency = it
            updateVisibility()
        })
        goalRowHost.removeAllViews()
        goalRowHost.addView(choices(listOf(HabitGoal.CHECK to R.string.hd_check_off, HabitGoal.COUNT to R.string.habit_count), goal) {
            goal = it
            updateVisibility()
        })
        swatchRowHost.removeAllViews()
        swatchRowHost.addView(swatches())
        prayerRowHost.removeAllViews()
        val prayers = listOf(
            "" to R.string.none,
            "FAJR:+15" to R.string.prayer_after_fajr,
            "DHUHR:+15" to R.string.prayer_after_dhuhr,
            "ASR:+15" to R.string.prayer_after_asr,
            "MAGHRIB:+15" to R.string.prayer_after_maghrib,
            "ISHA:+15" to R.string.prayer_after_isha,
        )
        val selectedPrayerKey = prayer.substringBefore(':').uppercase().let { key ->
            if (key.isEmpty()) "" else "$key:+15"
        }
        prayerRowHost.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(choices(prayers, selectedPrayerKey, segmented = false) { picked ->
                prayer = picked
                if (picked.isNotEmpty() && reminders.isEmpty()) {
                    SahlPrayerStateClient.resolveAnchorTimeMinutes(
                        picked, java.time.LocalDate.now().toEpochDay(), livePrayerEntries
                    )?.let { resolved ->
                        reminders = normalizeHabitReminderTimes(listOf(resolved))
                        renderReminders()
                    }
                }
            })
        })
        SahlUi.applyFont(frequencyRowHost)
        SahlUi.applyFont(goalRowHost)
        SahlUi.applyFont(swatchRowHost)
        SahlUi.applyFont(prayerRowHost)
    }

    private fun renderTemplates() {
        templateRow.removeAllViews()
        val emeraldBg = if (p.dark) 0xFF0E2A22.toInt() else p.greenSoft
        val goldAccent = 0xFFE5BC54.toInt()
        WorshipHabitTemplates.all.forEachIndexed { idx, tpl ->
            val active = selectedTemplateId == tpl.id
            val chip = SahlUi.label(activity, activity.getString(tpl.titleRes), p, 13f, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                setTextColor(if (active) (if (p.dark) goldAccent else SahlUi.EMERALD_DEEP) else p.ink)
                background = SahlUi.ripple(
                    SahlUi.shape(
                        if (active) emeraldBg else p.surfaceAlt,
                        dp(20),
                        dp(1),
                        if (active) goldAccent else p.ring
                    ),
                    HABIT_EMERALD,
                    dp(20),
                )
                setOnClickListener { applyTemplate(tpl) }
            }
            templateRow.addView(chip, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, start = if (idx > 0) dp(8) else 0))
        }
        SahlUi.applyFont(templateRow)
    }

    private fun applyTemplate(tpl: WorshipHabitTemplates.Template) {
        val title = activity.getString(tpl.titleRes)
        val prefilled = WorshipHabitTemplates.toHabit(
            template = tpl,
            title = title,
            dayEpoch = java.time.LocalDate.now().toEpochDay(),
            prayers = livePrayerEntries,
        )
        selectedTemplateId = tpl.id
        name.setText(prefilled.name)
        name.error = null
        frequency = prefilled.frequencyType
        goal = prefilled.goalType
        target = prefilled.targetCount
        color = prefilled.colorHex
        prayer = prefilled.prayerAnchor
        reminders = normalizeHabitReminderTimes(prefilled.reminderTimes())
        renderTemplates()
        renderChoiceRows()
        renderReminders()
        updateVisibility()
    }

    fun updatePrayerEntries(entries: List<AdhanUnionBridge.Prayer>) {
        livePrayerEntries = entries
    }

    fun selectedCompanionPackage(): String? =
        WorshipHabitTemplates.all.firstOrNull { it.id == selectedTemplateId }?.companionPackage

    private fun renderPromptNoteToggle() {
        promptNoteSection.removeAllViews()
        promptNoteSection.addView(
            SahlUi.toggleRow(
                activity, p, activity.getString(R.string.hd_prompt_note_on_checkin),
                R.drawable.ic_notes, promptNoteOnCheckIn,
            ) {
                promptNoteOnCheckIn = !promptNoteOnCheckIn
                renderPromptNoteToggle()
            }.apply {
                background = SahlUi.ripple(SahlUi.shape(p.surfaceAlt, dp(14), dp(1), p.ring), p.green, dp(14))
            }
        )
        SahlUi.applyFont(promptNoteSection)
    }

    private fun dp(value: Int) = activity.habitDp(value)
    private fun heading(id: Int) = SahlUi.label(activity, activity.getString(id), p, 13f, bold = true, color = p.muted)
    private fun input(id: Int, value: String, multiline: Boolean = false) =
        SahlUi.field(activity, activity.getString(id), p, multiline).apply { setText(value) }

    private fun LinearLayout.addInput(label: Int, input: EditText, top: Int = dp(10)) {
        input.id = View.generateViewId()
        addView(heading(label).apply { labelFor = input.id }, SahlUi.lp(top = top, bottom = dp(4)))
        addView(input)
    }

    private fun updateVisibility() {
        weekdayPicker.visibility = if (frequency == HabitFrequency.WEEKDAYS) View.VISIBLE else View.GONE
        weeklyPicker.visibility = if (frequency == HabitFrequency.WEEKLY_TARGET) View.VISIBLE else View.GONE
        countPicker.visibility = if (goal == HabitGoal.COUNT) View.VISIBLE else View.GONE
    }

    private fun <T> choices(options: List<Pair<T, Int>>, selected: T, segmented: Boolean = true, change: (T) -> Unit): LinearLayout {
        val row = activity.habitRow()
        if (segmented) {
            row.background = SahlUi.shape(p.surfaceAlt, dp(18), dp(1), p.ring)
            row.setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        fun style(chip: TextView, active: Boolean) {
            chip.isSelected = active
            chip.setTextColor(if (active) p.ink else p.muted)
            chip.background = SahlUi.ripple(SahlUi.shape(if (active) tint(HABIT_EMERALD, 43) else Color.TRANSPARENT,
                dp(15), dp(1), if (active) HABIT_EMERALD else if (segmented) Color.TRANSPARENT else p.ring), HABIT_EMERALD, dp(15))
        }
        options.forEachIndexed { index, (value, label) ->
            val chip = SahlUi.label(activity, activity.getString(label), p, 13f, bold = true).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                minHeight = dp(44)
                maxLines = 2
                val padding = dp(if (segmented) 3 else 13)
                setPadding(padding, dp(5), padding, dp(5))
                isFocusable = true
                style(this, value == selected)
                setOnClickListener {
                    for (i in options.indices) style(row.getChildAt(i) as TextView, i == index)
                    change(value)
                }
            }
            row.addView(chip, SahlUi.lp(if (segmented) 0 else WRAP_CONTENT, WRAP_CONTENT,
                if (segmented) 1f else 0f, start = if (!segmented && index > 0) dp(6) else 0))
        }
        return row
    }

    private fun weekdayChips() = activity.habitRow().apply {
        DayOfWeek.values().forEach { day ->
            val chip = SahlUi.label(activity, day.getDisplayName(TextStyle.NARROW, locale), p, 14f, bold = true).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val touch = FrameLayout(activity).apply {
                contentDescription = day.getDisplayName(TextStyle.FULL, locale)
                isFocusable = true
                addView(chip, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            }
            fun style() {
                val selected = day.value in weekdays
                touch.isSelected = selected
                chip.background = SahlUi.oval(if (selected) tint(HABIT_EMERALD, 46) else p.surfaceAlt,
                    dp(1), if (selected) HABIT_EMERALD else p.ring)
            }
            style()
            touch.setOnClickListener {
                if (!weekdays.add(day.value)) weekdays.remove(day.value)
                if (weekdays.isNotEmpty()) weekdayError.visibility = View.GONE
                style()
            }
            addView(touch, SahlUi.lp(0, dp(44), 1f))
        }
    }

    private fun swatches() = activity.habitRow().apply swatchRow@{
        val palette = listOf(
            "#0D9488" to R.string.hd_emerald, "#157A86" to R.string.hd_teal,
            "#D4A359" to R.string.hd_gold, "#B86B12" to R.string.hd_amber,
            "#BB5752" to R.string.hd_coral, "#5757A9" to R.string.hd_indigo,
            "#347EAA" to R.string.hd_sky, "#865080" to R.string.hd_plum,
        )
        val original = color
        val options = if (palette.any { it.first.equals(original, true) }) palette
            else palette + (original to R.string.hd_custom_color)
        fun style(touch: FrameLayout, hex: String) {
            val selected = color.equals(hex, true)
            touch.isSelected = selected
            val swatch = touch.getChildAt(0)
            swatch.background = SahlUi.oval(SahlUi.parseColor(hex, HABIT_EMERALD), dp(if (selected) 2 else 0),
                if (selected) Color.WHITE else Color.TRANSPARENT)
            touch.getChildAt(1).visibility = if (selected) View.VISIBLE else View.INVISIBLE
        }
        options.forEach { (hex, label) ->
            val touch = FrameLayout(activity).apply {
                contentDescription = activity.getString(label)
                isFocusable = true
                addView(View(activity), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                addView(SahlUi.icon(activity, R.drawable.ic_check, Color.WHITE), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                setOnClickListener {
                    color = hex
                    options.forEachIndexed { index, option -> style(this@swatchRow.getChildAt(index) as FrameLayout, option.first) }
                }
            }
            style(touch, hex)
            addView(touch, SahlUi.lp(0, dp(44), 1f))
        }
    }

    private fun renderReminders() {
        reminderSection.removeAllViews()
        reminderSection.addView(SahlUi.label(activity, activity.getString(R.string.hd_reminder_usage,
            activity.habitNumber(reminders.size), activity.habitNumber(MAX_HABIT_REMINDERS)), p, 12f, color = p.muted),
            SahlUi.lp(bottom = dp(6)))
        if (reminders.isEmpty()) {
            reminderSection.addView(heading(R.string.hd_no_reminder))
        } else {
            val skeleton = if (android.text.format.DateFormat.is24HourFormat(activity)) "Hm" else "hm"
            val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
            val formatter = DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(DecimalStyle.of(locale))
            val row = activity.habitRow()
            for (minutes in reminders) {
                val time = java.time.LocalTime.of(minutes / 60, minutes % 60).format(formatter)
                val chip = activity.habitRow().apply {
                    tag = "habit_reminder_chip"
                    background = SahlUi.shape(p.greenSoft, dp(22), dp(1), HABIT_GOLD)
                    setPaddingRelative(dp(12), 0, dp(2), 0)
                    addView(SahlUi.icon(activity, R.drawable.ic_time, if (p.dark) HABIT_EMERALD else 0xFF0E4D3B.toInt()), SahlUi.lp(dp(18), dp(18)))
                    addView(SahlUi.label(activity, time, p, 14f).apply {
                        setPaddingRelative(dp(6), 0, 0, 0)
                    }, SahlUi.lp(WRAP_CONTENT))
                    addView(SahlUi.iconButton(activity, R.drawable.ic_close,
                        activity.getString(R.string.remove_task_reminder, time), p) {
                        reminders = reminders - minutes
                        renderReminders()
                    }, SahlUi.lp(dp(44), dp(44)))
                }
                row.addView(chip, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            reminderSection.addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }
        if (reminders.size < MAX_HABIT_REMINDERS) {
            val add = SahlUi.sheetRow(activity, p, activity.getString(R.string.add_task_reminder), R.drawable.ic_add) {
                pickReminder()
            }.apply {
                minimumHeight = dp(48)
                background = SahlUi.ripple(SahlUi.shape(p.surfaceAlt, dp(14), dp(1), p.ring), p.green, dp(14))
            }
            reminderSection.addView(add, SahlUi.lp(top = dp(6)))
        }
        SahlUi.applyFont(reminderSection)
    }

    private fun pickReminder() {
        val minutes = reminders.lastOrNull() ?: 9 * 60
        val theme = if (p.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
        val dialog = TimePickerDialog(activity, theme, { _, hour, minute ->
            val picked = hour * 60 + minute
            if (picked in reminders) {
                android.widget.Toast.makeText(activity, R.string.hd_reminder_duplicate, android.widget.Toast.LENGTH_SHORT).show()
            } else {
                reminders = normalizeHabitReminderTimes(reminders + picked)
                renderReminders()
            }
        }, minutes / 60, minutes % 60, android.text.format.DateFormat.is24HourFormat(activity))
        dialog.setTitle(activity.getString(R.string.add_task_reminder))
        dialog.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setTextColor(if (p.dark) 0xFF5CD5C3.toInt() else p.green)
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.setTextColor(p.muted)
        SahlUi.applyFont(dialog.window)
    }

    fun read(initial: Habit): Habit? {
        val title = name.text.toString().trim()
        if (title.isEmpty()) {
            name.error = activity.getString(R.string.hd_invalid)
            name.requestFocus()
            return null
        }
        if (frequency == HabitFrequency.WEEKDAYS && weekdays.isEmpty()) {
            weekdayError.visibility = View.VISIBLE
            weekdayPicker.requestRectangleOnScreen(android.graphics.Rect(0, 0, weekdayPicker.width, weekdayPicker.height))
            return null
        }
        return initial.copy(name = title, notes = notes?.text?.toString()?.trim() ?: initial.notes,
            frequencyType = frequency, weekdaysCsv = weekdays.sorted().joinToString(","), weeklyTarget = weekly,
            goalType = goal, targetCount = target, unitLabel = unit.text.toString().trim(),
            colorHex = color, prayerAnchor = prayer, promptNoteOnCheckIn = promptNoteOnCheckIn).withReminderTimes(reminders)
    }

    fun state() = Bundle().apply {
        putString("name", name.text.toString())
        putString("notes", notes?.text?.toString())
        putString("unit", unit.text.toString())
        putString("frequency", frequency.name)
        putString("goal", goal.name)
        putIntArray("days", weekdays.toIntArray())
        putInt("weekly", weekly)
        putInt("target", target)
        putString("color", color)
        putIntArray("reminders", reminders.toIntArray())
        putString("prayer", prayer)
        putBoolean("promptNoteOnCheckIn", promptNoteOnCheckIn)
        putString("selectedTemplateId", selectedTemplateId)
    }
}

private class HabitStepper(
    private val activity: Activity,
    private val p: SahlUi.Palette,
    private val title: Int,
    initial: Int,
    private val range: IntRange,
    private val format: Int? = null,
    editable: Boolean = false,
    private val onChange: (Int) -> Unit,
) : LinearLayout(activity) {
    private var count = initial.coerceIn(range)
    private val value = SahlUi.label(activity, "", p, 15f, bold = true).apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    }
    private val decrease = SahlUi.iconButton(activity, R.drawable.ic_minus, activity.getString(R.string.habit_decrease), p) {
        if (count > range.first) update(count - 1)
    }
    private val increase = SahlUi.iconButton(activity, R.drawable.ic_add, activity.getString(R.string.habit_increase), p) {
        if (count < range.last) update(count + 1)
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        val radius = activity.habitDp(14)
        background = SahlUi.shape(p.surfaceAlt, radius, activity.habitDp(1), p.ring)
        addView(decrease)
        addView(value, SahlUi.lp(0, activity.habitDp(44), 1f))
        addView(increase)
        if (editable) {
            value.isFocusable = true
            value.background = SahlUi.ripple(null, p.green, radius)
            value.setOnClickListener { enterNumber() }
        }
        render()
    }

    private fun render() {
        val text = activity.habitNumber(count)
        value.text = format?.let { activity.getString(it, text) } ?: text
        decrease.isEnabled = count > range.first
        increase.isEnabled = count < range.last
        decrease.alpha = if (decrease.isEnabled) 1f else 0.40f
        increase.alpha = if (increase.isEnabled) 1f else 0.40f
    }

    private fun update(next: Int) {
        count = next
        render()
        onChange(count)
    }

    private fun enterNumber() {
        val input = SahlUi.field(activity, activity.getString(title), p).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(activity.habitNumber(count))
            selectAll()
            requestFocus()
        }
        lateinit var dialog: android.app.Dialog
        dialog = SahlUi.dialog(activity, activity.getString(title), content = input, actions = listOf(
            SahlUi.Action(activity.getString(R.string.cancel)),
            SahlUi.Action(activity.getString(R.string.save), primary = true, dismiss = false) {
                val number = input.text.toString().trim().toIntOrNull()
                if (number != null && number in range) {
                    update(number)
                    dialog.dismiss()
                } else input.error = activity.getString(R.string.hd_invalid)
            }
        ))
    }
}

package com.sahl.tasks

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import java.time.temporal.ChronoUnit
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters

/** Shared schedule chips for quick add and the editor. */
object TaskSchedulePicker {
    private val offsets = listOf(-1, 0, 10, 30, 60)
    private val kinds = linkedMapOf(
        "" to R.string.none,
        "DAILY" to R.string.repeat_daily,
        "WEEKLY" to R.string.repeat_weekly,
        "MONTHLY" to R.string.repeat_monthly,
        "YEARLY" to R.string.repeat_yearly,
        "HIJRI_MONTHLY" to R.string.repeat_hijri_monthly,
        "HIJRI_YEARLY" to R.string.repeat_hijri_yearly,
        "AFTER_COMPLETE" to R.string.repeat_after_complete,
    )
    private val prayerNames = listOf(R.string.prayer_fajr, R.string.prayer_dhuhr, R.string.prayer_asr, R.string.prayer_maghrib, R.string.prayer_isha)
    private val afterPrayerNames = listOf(
        R.string.prayer_after_fajr,
        R.string.prayer_after_dhuhr,
        R.string.prayer_after_asr,
        R.string.prayer_after_maghrib,
        R.string.prayer_after_isha,
    )

    fun addChips(activity: Activity, row: LinearLayout, task: Task, showReminder: Boolean = true, change: (Task) -> Unit) {
        val p = SahlUi.palette(activity)
        fun chip(label: String, icon: Int, selected: Boolean, onClick: () -> Unit) {
            row.addView(SahlUi.chip(activity, label, icon, p, selected, onClick = onClick),
                SahlUi.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, end = SahlUi.dp(activity, 8)))
        }
        if (showReminder) {
            val reminder = if (task.reminderOffsetMin < 0) activity.getString(R.string.reminder)
                else reminderLabel(activity, task.reminderOffsetMin)
            chip(reminder, R.drawable.ic_time, task.reminderOffsetMin >= 0) {
                SahlUi.optionsSheet(activity, activity.getString(R.string.reminder), offsets.map { offset ->
                    SahlUi.Option(reminderLabel(activity, offset), R.drawable.ic_time, task.reminderOffsetMin == offset) {
                        change(task.copy(
                            reminderOffsetMin = offset,
                            dueDateEpochDay = task.dueDateEpochDay ?: Fmt.today().takeIf { offset >= 0 },
                            dueTimeMin = task.dueTimeMin ?: (9 * 60).takeIf { offset >= 0 && task.prayerAnchor.isEmpty() },
                        ))
                    }
                })
            }
        }
        val kind = task.recurrenceRule.substringBefore(':')
        chip(activity.getString(if (kind.isEmpty()) R.string.recurrence else kinds[kind] ?: R.string.recurrence),
            R.drawable.ic_sync, kind.isNotEmpty()) { recurrence(activity, task, change) }
        val prayerIndex = AdhanUnionBridge.prayers.indexOf(task.prayerAnchor.substringBefore(':').uppercase())
        val prayerDay = task.dueDateEpochDay ?: Fmt.today()
        val prayerLabel = if (prayerIndex < 0) activity.getString(R.string.prayer_anchor)
            else if (prayerIndex == 1 && PrayerScheduleHelper.isFriday(prayerDay)) activity.getString(R.string.prayer_after_jumuah)
            else activity.getString(afterPrayerNames[prayerIndex])
        chip(prayerLabel, R.drawable.ic_moon, prayerIndex >= 0) { prayer(activity, task, change) }
    }

    /**
     * Renders a crisp SahlOS amber/gold conflict guard pill inside [container] when a manually
     * chosen task time overlaps any fard prayer window `[Adhan, Adhan + windowMin)`.
     */
    fun renderConflictGuard(
        a: Activity,
        container: LinearLayout,
        task: Task,
        entries: List<AdhanUnionBridge.Prayer>,
        change: (Task) -> Unit,
    ) {
        container.removeAllViews()
        val timeMin = task.dueTimeMin ?: return
        if (task.prayerAnchor.isNotEmpty()) return
        val day = task.dueDateEpochDay ?: Fmt.today()
        val conflict = PrayerScheduleHelper.detectConflict(timeMin, day, entries, ZoneId.systemDefault()) ?: return
        val p = SahlUi.palette(a)
        val prayerLabel = if (conflict.isJumuah) a.getString(R.string.prayer_jumuah)
            else a.getString(prayerNames[conflict.prayerIndex])

        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = SahlUi.shape(p.goldSoft, SahlUi.dp(a, 14), SahlUi.dp(a, 1), p.gold)
            setPadding(SahlUi.dp(a, 12), SahlUi.dp(a, 10), SahlUi.dp(a, 12), SahlUi.dp(a, 10))
        }
        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            SahlUi.icon(a, R.drawable.ic_moon, p.gold, 16),
            SahlUi.lp(SahlUi.dp(a, 16), SahlUi.dp(a, 16), end = SahlUi.dp(a, 6)),
        )
        header.addView(
            SahlUi.label(
                a,
                a.getString(R.string.prayer_conflict_warning, prayerLabel),
                p,
                13f,
                bold = true,
                color = p.gold,
            )
        )
        card.addView(header, SahlUi.lp(bottom = SahlUi.dp(a, 8)))

        val actions = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val shiftAfterBtn = TextView(a).apply {
            text = a.getString(R.string.prayer_shift_after, Fmt.time(a, conflict.shiftAfterMin))
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(SahlUi.dp(a, 12), SahlUi.dp(a, 7), SahlUi.dp(a, 12), SahlUi.dp(a, 7))
            background = SahlUi.ripple(SahlUi.shape(p.gold, SahlUi.dp(a, 16)), Color.WHITE, SahlUi.dp(a, 16))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                change(
                    task.copy(
                        dueDateEpochDay = day,
                        dueTimeMin = conflict.shiftAfterMin,
                        prayerAnchor = conflict.suggestedAfterAnchor,
                        reminderOffsetMin = if (task.reminderChoices().isEmpty()) 0 else task.reminderOffsetMin,
                    )
                )
            }
        }
        actions.addView(
            shiftAfterBtn,
            SahlUi.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, end = SahlUi.dp(a, 8)),
        )
        val shiftBeforeBtn = TextView(a).apply {
            text = a.getString(R.string.prayer_shift_before, Fmt.time(a, conflict.shiftBeforeMin))
            textSize = 12f
            setTextColor(p.gold)
            setPadding(SahlUi.dp(a, 10), SahlUi.dp(a, 6), SahlUi.dp(a, 10), SahlUi.dp(a, 6))
            background = SahlUi.ripple(
                SahlUi.shape(Color.TRANSPARENT, SahlUi.dp(a, 16), SahlUi.dp(a, 1), p.gold),
                p.gold,
                SahlUi.dp(a, 16),
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                change(
                    task.copy(
                        dueDateEpochDay = day,
                        dueTimeMin = conflict.shiftBeforeMin,
                        prayerAnchor = "",
                    )
                )
            }
        }
        actions.addView(shiftBeforeBtn, SahlUi.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(
            HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                addView(actions)
            },
            SahlUi.lp(),
        )
        container.addView(card, SahlUi.lp(top = SahlUi.dp(a, 6), bottom = SahlUi.dp(a, 6)))
        SahlUi.applyFont(container)
    }

    private fun reminderLabel(a: Activity, offset: Int): String = when (offset) {
        -1 -> a.getString(R.string.none)
        0 -> a.getString(R.string.reminder_at_due)
        else -> a.getString(R.string.reminder_minutes, Fmt.number(a, offset))
    }

    private fun recurrence(a: Activity, task: Task, change: (Task) -> Unit) {
        SahlUi.optionsSheet(a, a.getString(R.string.recurrence), kinds.map { (kind, name) ->
            SahlUi.Option(a.getString(name), R.drawable.ic_sync, kind == task.recurrenceRule.substringBefore(':')) {
                if (kind.isEmpty()) change(task.copy(recurrenceRule = "")) else intervalSheet(a, task, kind, name, change)
            }
        })
    }

    private fun intervalSheet(a: Activity, task: Task, kind: String, name: Int, change: (Task) -> Unit) {
        val p = SahlUi.palette(a)
        val previous = task.recurrenceRule.split(':').takeIf { it.first() == kind }
        val day = task.dueDateEpochDay ?: Fmt.today()
        val date = LocalDate.ofEpochDay(day)
        val after = kind == "AFTER_COMPLETE"
        val hijriMonthly = kind == "HIJRI_MONTHLY"
        var whiteDays = hijriMonthly && previous?.getOrNull(2) == "13,14,15"
        var unit = if (after) previous?.getOrNull(1)?.lastOrNull()?.toString() ?: "D" else ""
        val selected = previous?.getOrNull(2)?.split(',')?.toMutableSet()
            ?: mutableSetOf(date.dayOfWeek.name.take(3))
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        root.addView(SahlUi.label(a, a.getString(R.string.repeat_interval), p))
        val amount = SahlUi.field(a, a.getString(R.string.repeat_interval), p).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            val value = previous?.getOrNull(1)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 1
            setText(Fmt.number(a, value).filter(Char::isDigit))
        }
        root.addView(amount)
        if (hijriMonthly) {
            val choice = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            root.addView(choice)
            fun renderWhiteDays() {
                choice.removeAllViews()
                choice.addView(SahlUi.sheetRow(a, p, a.getString(R.string.repeat_white_days), R.drawable.ic_moon, selected = whiteDays) {
                    whiteDays = !whiteDays
                    renderWhiteDays()
                })
                SahlUi.applyFont(choice)
            }
            renderWhiteDays()
        }
        if (kind == "WEEKLY" || after) {
            val choices = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            root.addView(choices)
            fun renderChoices() {
                choices.removeAllViews()
                if (after) {
                    listOf("D" to R.string.repeat_days, "W" to R.string.repeat_weeks, "M" to R.string.repeat_months).forEach { (key, res) ->
                        choices.addView(SahlUi.sheetRow(a, p, a.getString(res), 0, selected = unit == key) {
                            unit = key
                            renderChoices()
                        })
                    }
                } else DayOfWeek.entries.forEach { weekday ->
                    val key = weekday.name.take(3)
                    choices.addView(SahlUi.sheetRow(a, p, weekday.getDisplayName(TextStyle.FULL, a.resources.configuration.locales[0]),
                        0, selected = key in selected) {
                        if (!selected.add(key) && selected.size > 1) selected.remove(key)
                        renderChoices()
                    })
                }
                SahlUi.applyFont(choices)
            }
            renderChoices()
        }
        lateinit var sheet: android.app.Dialog
        sheet = SahlUi.bottomSheet(a, a.getString(name), root, listOf(
            SahlUi.Action(a.getString(R.string.cancel)),
            SahlUi.Action(a.getString(R.string.save), primary = true, dismiss = false) {
                val n = amount.text.toString().toIntOrNull()
                if (n == null || n !in 1..9999) {
                    Toast.makeText(a, R.string.repeat_invalid_interval, Toast.LENGTH_SHORT).show()
                } else {
                    val weekly = kind == "WEEKLY"
                    val weekday = date.dayOfWeek.name.take(3)
                    val first = when {
                        whiteDays -> firstWhiteDay(date)
                        weekly && weekday !in selected -> selected.map { key ->
                            date.with(TemporalAdjusters.next(DayOfWeek.entries.first { it.name.startsWith(key) }))
                        }.min()
                        else -> date
                    }
                    val extra = when {
                        weekly -> ":" + selected.sorted().joinToString(",")
                        whiteDays -> ":13,14,15"
                        previous?.getOrNull(2)?.contains(',') == false && kind in setOf("MONTHLY", "YEARLY", "HIJRI_MONTHLY", "HIJRI_YEARLY") -> ":" + previous[2]
                        else -> ""
                    }
                    if (first == null) {
                        Toast.makeText(a, R.string.repeat_invalid_date, Toast.LENGTH_SHORT).show()
                        return@Action
                    }
                    sheet.dismiss()
                    change(task.copy(
                        recurrenceRule = "$kind:$n$unit$extra",
                        dueDateEpochDay = if (after) task.dueDateEpochDay else first.toEpochDay(),
                    ))
                }
            },
        ))
    }

    private fun firstWhiteDay(date: LocalDate): LocalDate? = runCatching {
        var hijri = HijrahDate.from(date)
        val day = hijri.get(ChronoField.DAY_OF_MONTH)
        if (day > 15) hijri = hijri.plus(1, ChronoUnit.MONTHS)
        LocalDate.from(hijri.with(ChronoField.DAY_OF_MONTH, if (day in 13..15) day.toLong() else 13L))
    }.getOrNull()

    private fun prayer(a: Activity, task: Task, change: (Task) -> Unit) {
        TaskRepo.get(a).io({ AdhanUnionBridge.query(a.applicationContext) }, { entries ->
            if (a.isFinishing || a.isDestroyed) return@io
            val p = SahlUi.palette(a)
            val ready = entries.isNotEmpty()
            val day = task.dueDateEpochDay ?: Fmt.today()
            val zone = ZoneId.systemDefault()
            val slots = PrayerScheduleHelper.resolveSlots(day, entries, zone)

            val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            root.addView(
                SahlUi.label(a, a.getString(R.string.prayer_quick_slots), p, 13f, bold = true, color = p.muted),
                SahlUi.lp(bottom = SahlUi.dp(a, 8)),
            )

            lateinit var sheet: android.app.Dialog
            val chipsRow = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            slots.forEachIndexed { idx, slot ->
                val isSelected = task.prayerAnchor.substringBefore(':').equals(slot.slot.key, ignoreCase = true)
                val title = if (slot.isJumuah) a.getString(R.string.prayer_after_jumuah)
                    else a.getString(afterPrayerNames[idx])
                val timeText = Fmt.time(a, slot.resolvedTimeMin)
                val chipBg = if (isSelected) p.goldSoft else p.surfaceAlt
                val chipBorder = if (isSelected) p.gold else p.ring
                val chipFg = if (isSelected) p.gold else p.ink
                val subFg = if (isSelected) p.gold else p.muted
                val chipBox = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(SahlUi.dp(a, 14), SahlUi.dp(a, 10), SahlUi.dp(a, 14), SahlUi.dp(a, 10))
                    background = SahlUi.ripple(
                        SahlUi.shape(chipBg, SahlUi.dp(a, 16), SahlUi.dp(a, 1), chipBorder),
                        p.gold,
                        SahlUi.dp(a, 16),
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        sheet.dismiss()
                        change(
                            task.copy(
                                prayerAnchor = slot.anchor,
                                dueDateEpochDay = day,
                                dueTimeMin = slot.resolvedTimeMin,
                                reminderOffsetMin = if (task.reminderChoices().isEmpty()) 0 else task.reminderOffsetMin,
                            )
                        )
                    }
                }
                val topRow = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topRow.addView(
                    SahlUi.icon(a, R.drawable.ic_moon, if (isSelected) p.gold else p.muted, 14),
                    SahlUi.lp(SahlUi.dp(a, 14), SahlUi.dp(a, 14), end = SahlUi.dp(a, 5)),
                )
                topRow.addView(SahlUi.label(a, title, p, 13f, bold = true, color = chipFg))
                chipBox.addView(topRow, SahlUi.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                chipBox.addView(
                    SahlUi.label(a, timeText, p, 11.5f, bold = false, color = subFg),
                    SahlUi.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, top = SahlUi.dp(a, 3)),
                )
                chipsRow.addView(
                    chipBox,
                    SahlUi.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, end = SahlUi.dp(a, 8)),
                )
            }
            root.addView(
                HorizontalScrollView(a).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(chipsRow)
                },
                SahlUi.lp(bottom = SahlUi.dp(a, 12)),
            )

            root.addView(
                SahlUi.sheetRow(a, p, a.getString(R.string.none), R.drawable.ic_close, selected = task.prayerAnchor.isEmpty()) {
                    sheet.dismiss()
                    change(task.copy(prayerAnchor = ""))
                }
            )
            if (ready) {
                root.addView(
                    SahlUi.sheetRow(a, p, a.getString(R.string.prayer_custom_offsets), R.drawable.ic_time, selected = false) {
                        sheet.dismiss()
                        customPrayer(a, task, entries, day, zone, change)
                    }
                )
            }
            sheet = SahlUi.bottomSheet(a, a.getString(R.string.prayer_anchor), root, listOf(SahlUi.Action(a.getString(R.string.cancel))))
        })
    }

    private fun customPrayer(
        a: Activity,
        task: Task,
        entries: List<AdhanUnionBridge.Prayer>,
        day: Long,
        zone: java.time.ZoneId,
        change: (Task) -> Unit,
    ) {
        val choices = AdhanUnionBridge.prayers.mapIndexed { idx, key ->
            SahlUi.Option(a.getString(prayerNames[idx]), R.drawable.ic_moon, task.prayerAnchor.startsWith("$key:", ignoreCase = true)) {
                prayerOffset(a, task, key, entries, day, zone, change)
            }
        }
        SahlUi.optionsSheet(a, a.getString(R.string.prayer_anchor), choices)
    }

    private fun prayerOffset(
        a: Activity,
        task: Task,
        key: String,
        entries: List<AdhanUnionBridge.Prayer>,
        day: Long,
        zone: java.time.ZoneId,
        change: (Task) -> Unit,
    ) {
        SahlUi.optionsSheet(a, a.getString(R.string.prayer_offset), listOf(0, 5, 10, 15, 30, 60).map { minutes ->
            val anchor = "$key:+$minutes"
            val label = if (minutes == 0) a.getString(R.string.prayer_at_time)
                else a.getString(R.string.prayer_minutes_after, Fmt.number(a, minutes))
            SahlUi.Option(label, R.drawable.ic_time, task.prayerAnchor == anchor) {
                val resolvedMin = SahlPrayerStateClient.resolveAnchorTimeMinutes(anchor, day, entries, zone)
                change(task.copy(
                    prayerAnchor = anchor,
                    dueDateEpochDay = task.dueDateEpochDay ?: Fmt.today(),
                    dueTimeMin = resolvedMin ?: task.dueTimeMin,
                    reminderOffsetMin = if (task.reminderChoices().isEmpty()) 0 else task.reminderOffsetMin,
                ))
            }
        })
    }
}

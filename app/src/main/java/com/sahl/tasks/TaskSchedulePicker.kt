package com.sahl.tasks

import android.app.Activity
import android.text.InputType
import android.widget.LinearLayout
import android.widget.Toast
import java.time.DayOfWeek
import java.time.LocalDate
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
        val prayerLabel = if (prayerIndex < 0) activity.getString(R.string.prayer_anchor)
            else activity.getString(afterPrayerNames[prayerIndex])
        chip(prayerLabel, R.drawable.ic_moon, prayerIndex >= 0) { prayer(activity, task, change) }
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
            val ready = entries.isNotEmpty()
            val day = task.dueDateEpochDay ?: Fmt.today()
            val zone = java.time.ZoneId.systemDefault()
            val clear = SahlUi.Option(a.getString(R.string.none), R.drawable.ic_close, task.prayerAnchor.isEmpty()) {
                change(task.copy(prayerAnchor = ""))
            }
            val quickChoices = AdhanUnionBridge.prayers.mapIndexed { idx, key ->
                val anchor = "$key:+${SahlPrayerStateClient.DEFAULT_AFTER_PRAYER_OFFSET_MIN}"
                val resolvedMin = SahlPrayerStateClient.resolveAnchorTimeMinutes(anchor, day, entries, zone)
                val baseLabel = a.getString(afterPrayerNames[idx])
                val label = if (resolvedMin != null) {
                    a.getString(R.string.prayer_after_with_time, baseLabel, Fmt.time(a, resolvedMin))
                } else {
                    baseLabel
                }
                val isSelected = task.prayerAnchor.substringBefore(':').equals(key, ignoreCase = true)
                SahlUi.Option(label, R.drawable.ic_moon, isSelected) {
                    change(task.copy(
                        prayerAnchor = anchor,
                        dueDateEpochDay = task.dueDateEpochDay ?: Fmt.today(),
                        dueTimeMin = resolvedMin ?: task.dueTimeMin,
                        reminderOffsetMin = if (task.reminderChoices().isEmpty()) 0 else task.reminderOffsetMin,
                    ))
                }
            }
            val customOption = if (ready) {
                listOf(SahlUi.Option(a.getString(R.string.prayer_custom_offsets), R.drawable.ic_time, false) {
                    customPrayer(a, task, entries, day, zone, change)
                })
            } else {
                emptyList()
            }
            SahlUi.optionsSheet(a, a.getString(R.string.prayer_anchor), listOf(clear) + quickChoices + customOption)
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

package com.sahl.tasks

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal object MorningBriefingScheduler {
    private const val ENABLED = "enabled"
    private const val MINUTES = "minutes"
    private const val SHOW_OVERDUE_TITLES = "show_overdue_titles"
    private const val TIMES = "times"
    const val MAX_TIMES = 5
    const val EXTRA_SLOT = "briefing_slot"
    const val EXTRA_TIME = "briefing_time"
    private fun armed(slot: Int) = "armed_$slot"
    private fun lastDay(minutes: Int) = "last_day_$minutes"
    fun requestCode(slot: Int): Int {
        require(slot in 0 until MAX_TIMES)
        return slot
    }
    private const val NOTIFICATION_ID = 2

    private fun prefs(context: Context) = context.getSharedPreferences("morning_briefing", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)
    fun time(context: Context): Int = times(context).first()

    fun normalize(values: List<Int>): List<Int> =
        values.filter { it in 0..1439 }.distinct().sorted().take(MAX_TIMES)

    fun format(minutes: Int): String =
        String.format(java.util.Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)

    private fun parse(value: String): Int? {
        if (!value.matches(Regex("[0-9]{2}:[0-9]{2}"))) return null
        val h = value.substring(0, 2).toInt()
        val m = value.substring(3).toInt()
        return if (h in 0..23 && m in 0..59) h * 60 + m else null
    }

    @Synchronized
    fun times(context: Context): List<Int> {
        val p = prefs(context)
        val legacy = p.getInt(MINUTES, 480).coerceIn(0, 1439)
        val stored = p.getString(TIMES, null)
        val values = normalize(stored.orEmpty().split(",").mapNotNull(::parse)).ifEmpty { listOf(legacy) }
        val serialized = values.joinToString(",") { format(it) }
        if (stored != serialized || legacy != values.first()) {
            val edit = p.edit().putString(TIMES, serialized).putInt(MINUTES, values.first())
            if (stored == null) {
                if (p.contains("armed")) edit.putLong(armed(0), p.getLong("armed", 0))
                if (p.contains("last_day")) edit.putLong(lastDay(legacy), p.getLong("last_day", Long.MIN_VALUE))
                edit.remove("armed").remove("last_day")
            }
            edit.apply()
        }
        return values
    }

    @Synchronized
    fun setTimes(context: Context, values: List<Int>) {
        val normalized = normalize(values)
        if (normalized.isEmpty() || normalized == times(context)) return
        cancelAll(context)
        prefs(context).edit().putString(TIMES, normalized.joinToString(",") { format(it) })
            .putInt(MINUTES, normalized.first()).apply()
        TaskScheduler.requestRefresh(context)
    }

    fun showOverdueTitlesInBriefing(context: Context): Boolean = prefs(context).getBoolean(SHOW_OVERDUE_TITLES, true)

    fun setShowOverdueTitlesInBriefing(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(SHOW_OVERDUE_TITLES, show).apply()
    }

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        times(context)
        cancelAll(context)
        prefs(context).edit().putBoolean(ENABLED, enabled).apply()
        TaskScheduler.requestRefresh(context)
    }

    fun setTime(context: Context, minutes: Int) = setTimes(context, listOf(minutes.coerceIn(0, 1439)))

    private fun at(date: LocalDate, minutes: Int, zone: ZoneId): Long =
        date.atTime(minutes / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli()

    private fun pending(context: Context, slot: Int, minutes: Int, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, requestCode(slot), Intent(context, TaskReminderReceiver::class.java)
            .setAction(TaskReminderReceiver.BRIEFING).putExtra(EXTRA_SLOT, slot).putExtra(EXTRA_TIME, minutes),
            PendingIntent.FLAG_IMMUTABLE or flags)

    private fun cancelAll(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val edit = prefs(context).edit()
        for (slot in 0 until MAX_TIMES) {
            pending(context, slot, 0, PendingIntent.FLAG_NO_CREATE)?.let {
                manager.cancel(it)
                it.cancel()
            }
            edit.remove(armed(slot))
        }
        edit.apply()
    }

    @Synchronized
    fun refresh(context: Context, now: Long, zone: ZoneId) {
        val values = times(context)
        if (!enabled(context)) {
            cancelAll(context)
            return
        }
        val manager = context.getSystemService(AlarmManager::class.java)
        val p = prefs(context)
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (slot in 0 until MAX_TIMES) {
            if (slot >= values.size) {
                pending(context, slot, 0, PendingIntent.FLAG_NO_CREATE)?.let { manager.cancel(it); it.cancel() }
                p.edit().remove(armed(slot)).apply()
                continue
            }
            val minutes = values[slot]
            val today = at(date, minutes, zone)
            val sent = p.getLong(lastDay(minutes), Long.MIN_VALUE) == date.toEpochDay()
            val target = if (!sent && (today >= now || p.getLong(armed(slot), 0) == today)) today
                else at(date.plusDays(1), minutes, zone)
            val alarm = requireNotNull(pending(context, slot, minutes, PendingIntent.FLAG_UPDATE_CURRENT))
            p.edit().putLong(armed(slot), target).apply()
            if (TaskScheduler.canUseExact(manager)) {
                try {
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, alarm)
                    continue
                } catch (_: SecurityException) { }
            }
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, alarm)
        }
    }

    @Synchronized
    fun onAlarm(context: Context, db: TaskDb, slot: Int = 0, minutes: Int = time(context)) {
        val p = prefs(context)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (!enabled(context) || times(context).getOrNull(slot) != minutes) return
        val scheduled = at(date, minutes, zone)
        if (p.getLong(armed(slot), 0) != scheduled || scheduled > now ||
            p.getLong(lastDay(minutes), Long.MIN_VALUE) == date.toEpochDay()) return
        p.edit().putLong(lastDay(minutes), date.toEpochDay()).remove(armed(slot)).apply()
        try {
            preview(context, db, allowEmpty = false)
        } finally {
            refresh(context, now, zone)
        }
    }

    data class Summary(
        val todayCount: Int,
        val overdue: Int,
        val habits: Int,
        val titles: List<String>,
        val overdueTitles: List<String>,
    ) {
        val empty get() = todayCount == 0 && overdue == 0 && habits == 0
    }

    fun summarize(
        date: LocalDate,
        tasks: List<Task>,
        habits: List<Habit>,
        logs: List<HabitLog>,
        overdueOrder: OverdueSortOrder = OverdueSortOrder.CLOSEST_FIRST,
    ): Summary {
        val day = date.toEpochDay()
        val due = tasks.filter { TaskRules.isVisibleIn(it, SmartView.TODAY, null, day) }
        val today = due.filter { it.dueDateEpochDay == day }.sortedWith(
            compareByDescending<Task> { it.isPinnedToTop }
                .thenByDescending { it.recurrenceRule.isNotEmpty() }
                .thenBy { it.dueTimeMin ?: Int.MAX_VALUE }
                .thenByDescending { it.priority }
                .thenBy { it.sortOrder },
        )
        val overdue = due.filter { it.dueDateEpochDay != day }.sortedWith(TaskRules.overdueComparator(overdueOrder))
        val remaining = habits.count { HabitEngine.remainsToday(it, logs, date) }
        return Summary(today.size, overdue.size, remaining, today.map { it.title }, overdue.map { it.title })
    }

    fun preview(context: Context, db: TaskDb, allowEmpty: Boolean = true): Boolean {
        if (!TaskScheduler.canNotify(context)) return false
        val date = LocalDate.now()
        val summary = summarize(
            date,
            db.tasks(),
            db.habits(),
            db.habitLogs(from = date.toEpochDay() - 6, to = date.toEpochDay()),
            SahlUi.overdueSortOrderPref(context),
        )
        if (summary.empty && !allowEmpty) return false
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val title = localized.getString(R.string.briefing_title)
        manager.createNotificationChannel(NotificationChannel(
            NotificationHelper.BRIEFING_CHANNEL, title, NotificationManager.IMPORTANCE_DEFAULT,
        ))
        if (manager.getNotificationChannel(NotificationHelper.BRIEFING_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_OPEN_TODAY)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationHelper.briefing(localized, Notification.Builder(localized, NotificationHelper.BRIEFING_CHANNEL),
            title, summary, showOverdueTitlesInBriefing(context))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
        return try {
            manager.notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

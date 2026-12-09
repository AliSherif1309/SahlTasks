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
    private const val ARMED = "armed"
    private const val LAST_DAY = "last_day"
    private const val NOTIFICATION_ID = 2

    private fun prefs(context: Context) = context.getSharedPreferences("morning_briefing", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)
    fun time(context: Context): Int = prefs(context).getInt(MINUTES, 8 * 60)

    fun showOverdueTitlesInBriefing(context: Context): Boolean = prefs(context).getBoolean(SHOW_OVERDUE_TITLES, true)

    fun setShowOverdueTitlesInBriefing(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(SHOW_OVERDUE_TITLES, show).apply()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, enabled).remove(ARMED).apply()
        TaskScheduler.requestRefresh(context)
    }

    fun setTime(context: Context, minutes: Int) {
        prefs(context).edit().putInt(MINUTES, minutes.coerceIn(0, 1439)).remove(ARMED).apply()
        TaskScheduler.requestRefresh(context)
    }

    private fun at(date: LocalDate, minutes: Int, zone: ZoneId): Long =
        date.atTime(minutes / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli()

    fun refresh(context: Context, now: Long, zone: ZoneId) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(context, 0, Intent(context, TaskReminderReceiver::class.java)
            .setAction(TaskReminderReceiver.BRIEFING), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val prefs = prefs(context)
        if (!enabled(context)) {
            manager.cancel(alarm)
            return
        }
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val today = at(date, time(context), zone)
        val sent = prefs.getLong(LAST_DAY, Long.MIN_VALUE) == date.toEpochDay()
        val target = if (!sent && (today >= now || prefs.getLong(ARMED, 0) == today)) today
            else at(date.plusDays(1), time(context), zone)
        prefs.edit().putLong(ARMED, target).apply()
        if (TaskScheduler.canUseExact(manager)) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, alarm)
                return
            } catch (_: SecurityException) { }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, alarm)
    }

    fun onAlarm(context: Context, db: TaskDb) {
        val prefs = prefs(context)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val scheduled = at(date, time(context), zone)
        if (!enabled(context) || prefs.getLong(ARMED, 0) != scheduled || scheduled > now ||
            prefs.getLong(LAST_DAY, Long.MIN_VALUE) == date.toEpochDay()) return
        prefs.edit().putLong(LAST_DAY, date.toEpochDay()).remove(ARMED).apply()
        preview(context, db, allowEmpty = false)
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

    fun summarize(date: LocalDate, tasks: List<Task>, habits: List<Habit>, logs: List<HabitLog>): Summary {
        val day = date.toEpochDay()
        val due = tasks.filter { TaskRules.isVisibleIn(it, SmartView.TODAY, null, day) }
        val today = TaskRules.sort(due.filter { it.dueDateEpochDay == day }, SortMode.DUE, SmartView.TODAY)
        val overdue = TaskRules.sort(due.filter { it.dueDateEpochDay != day }, SortMode.DUE, SmartView.TODAY)
        val remaining = habits.count { HabitEngine.remainsToday(it, logs, date) }
        return Summary(today.size, overdue.size, remaining, today.map { it.title }, overdue.map { it.title })
    }

    fun preview(context: Context, db: TaskDb, allowEmpty: Boolean = true): Boolean {
        if (!TaskScheduler.canNotify(context)) return false
        val date = LocalDate.now()
        val summary = summarize(date, db.tasks(), db.habits(), db.habitLogs(from = date.toEpochDay() - 6, to = date.toEpochDay()))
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
        val lines = NotificationHelper.briefingLines(localized, summary, showOverdueTitlesInBriefing(context))
        val style = Notification.InboxStyle().setSummaryText(lines.last())
        lines.dropLast(1).forEach { style.addLine(it) }
        val notification = Notification.Builder(localized, NotificationHelper.BRIEFING_CHANNEL)
            .setSmallIcon(R.drawable.ic_sahl_mono)
            .setContentTitle(title)
            .setContentText(localized.getString(R.string.briefing_tasks_count, Fmt.number(localized, summary.todayCount)))
            .setStyle(style)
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

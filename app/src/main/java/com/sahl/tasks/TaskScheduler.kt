package com.sahl.tasks

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One alarm for the earliest reminder, plus a date boundary while a widget or prayer link needs it. */
object TaskScheduler {
    private const val PREFS = "task_reminders"
    internal const val CHANNEL = "task_reminders"
    private const val ARMED = "armed:"
    private const val SHOWN = "shown:"
    private const val SNOOZE = "snooze:"
    private const val DEFAULT_TIME = 9 * 60

    fun canUseExact(manager: AlarmManager): Boolean =
        Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun requestRefresh(context: Context) {
        val repo = TaskRepo.get(context)
        repo.io({ repo.refreshSurfaces(it, updateWidgets = false) })
    }

    /** Runs on the repository thread. Recorded triggers survive process death and delayed idle alarms. */
    fun refresh(context: Context, db: TaskDb, alarmFired: Boolean = false, updateWidgets: Boolean = true) {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val tasks = db.tasks().filter { !it.isCompleted && it.trashedAt == 0L }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.all
        val update = prefs.edit()
        val notifications = context.getSystemService(NotificationManager::class.java)
        val allowed = canNotify(context) && notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        val reminders = tasks.filter { it.reminderOffsetMin >= 0 }
        val day = today.toEpochDay()
        val anchorDay = reminders.asSequence().filter { it.prayerAnchor.isNotEmpty() }.mapNotNull { it.dueDateEpochDay }
            .filter { it >= day }.minOrNull()
        val queryPrayers = anchorDay != null && anchorDay <= day + 1
        val prayers = if (queryPrayers) AdhanUnionBridge.query(context) else emptyList()
        val keep = mutableSetOf<String>()
        var nextAt: Long? = null
        var nextTask: Task? = null
        for (task in reminders) {
            val id = task.id
            val armedKey = ARMED + id
            val shownKey = SHOWN + id
            val snoozeKey = SNOOZE + id
            val snoozed = previous[snoozeKey] as? Long
            val oldArmed = previous[armedKey] as? Long
            val shown = previous[shownKey] as? Long
            val trigger = snoozed ?: reminderAt(task, zone, prayers) ?: continue
            keep.add(shownKey)
            if (snoozed != null) keep.add(snoozeKey)
            if (snoozed == null && shown == trigger) continue
            if (!allowed) continue
            if (trigger <= now && (snoozed != null || (oldArmed == trigger && now - trigger < 86_400_000L))) {
                if (alarmFired || trigger < now) {
                    if (post(context, notifications, task)) {
                        update.putLong(shownKey, reminderAt(task, zone, prayers) ?: trigger).remove(snoozeKey)
                    }
                    continue
                }
            }
            if (trigger < now) continue
            keep.add(armedKey)
            update.putLong(armedKey, trigger)
            if (nextAt == null || trigger < nextAt) {
                nextAt = trigger
                nextTask = task
            }
        }
        previous.keys.filter { it !in keep }.forEach { key ->
            update.remove(key)
            if (key.startsWith(SHOWN) && allowed) notifications.cancel(key.removePrefix(SHOWN), 0)
        }
        update.apply()

        val manager = context.getSystemService(AlarmManager::class.java)
        val alarm = broadcast(context, TaskReminderReceiver.REMINDER)
        if (nextAt != null && nextTask != null) {
            val show = detail(context, nextTask.id)
            if (canUseExact(manager)) {
                try {
                    manager.setAlarmClock(AlarmManager.AlarmClockInfo(nextAt, show), alarm)
                } catch (_: SecurityException) {
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, alarm)
                }
            } else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, alarm)
        } else manager.cancel(alarm)

        refreshHabits(context, db, now, zone)

        val boundary = broadcast(context, TaskReminderReceiver.BOUNDARY)
        val hasWidgets = if (updateWidgets) TasksWidgetProvider.refresh(context, db) else TasksWidgetProvider.hasWidgets(context)
        val boundaryDay = if (hasWidgets || queryPrayers || db.habits().any { !it.isArchived && it.prayerAnchor.isNotEmpty() }) day + 1 else anchorDay?.minus(1)
        val midnight = boundaryDay?.let { runCatching { LocalDate.ofEpochDay(it).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull() }
        if (midnight != null) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, midnight, boundary)
        else manager.cancel(boundary)
    }

    private fun reminderAt(task: Task, zone: ZoneId, prayers: List<AdhanUnionBridge.Prayer>): Long? {
        val day = task.dueDateEpochDay ?: return null
        val fixed = runCatching {
            LocalDate.ofEpochDay(day).atTime(0, 0).plusMinutes((task.dueTimeMin ?: DEFAULT_TIME).toLong())
                .atZone(zone).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        val due = if (task.prayerAnchor.isEmpty()) fixed
        else AdhanUnionBridge.resolve(task.prayerAnchor, day, prayers, zone) ?: fixed.takeIf { task.dueTimeMin != null } ?: return null
        return due - task.reminderOffsetMin * 60_000L
    }

    internal const val HABIT_CHANNEL = "habit_reminders"
    internal const val HABIT_REQUEST_CODE = 1
    private const val HABIT_PREFS = "habit_alarm_ids"

    internal fun nextHabitAt(habit: Habit, now: Long, zone: ZoneId, completedToday: Boolean,
                             prayers: List<AdhanUnionBridge.Prayer>): Long? {
        if (habit.isArchived || habit.deletedAt != 0L || (habit.reminderTimeMin == null && habit.prayerAnchor.isEmpty())) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val weekdays = habit.weekdaysCsv.split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
        for (offset in 0..7) {
            val date = today.plusDays(offset.toLong())
            if (offset == 0 && completedToday) continue
            if (habit.frequencyType == HabitFrequency.WEEKDAYS && date.dayOfWeek.value !in weekdays) continue
            val fixed = habit.reminderTimeMin?.takeIf { it in 0..1439 }?.let {
                date.atStartOfDay().plusMinutes(it.toLong()).atZone(zone).toInstant().toEpochMilli()
            }
            val at = if (habit.prayerAnchor.isNotEmpty())
                AdhanUnionBridge.resolve(habit.prayerAnchor, date.toEpochDay(), prayers, zone) ?: fixed
            else fixed
            if (at != null && at > now) return at
        }
        return null
    }

    private fun habitBroadcast(context: Context, action: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(context, HABIT_REQUEST_CODE, Intent(context, TaskReminderReceiver::class.java)
            .setAction(action).setData(habitUri(id)), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    internal fun habitUri(id: String): Uri = Uri.Builder().scheme("sahltasks").authority("habit").appendPath(id).build()

    private fun habitDetail(context: Context, id: String): PendingIntent = PendingIntent.getActivity(
        context, HABIT_REQUEST_CODE, Intent(context, HabitDetailActivity::class.java).setData(habitUri(id))
            .putExtra(HabitDetailActivity.EXTRA_HABIT_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun refreshHabits(context: Context, db: TaskDb, now: Long, zone: ZoneId) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val prefs = context.getSharedPreferences(HABIT_PREFS, Context.MODE_PRIVATE)
        val habits = db.habits().filter { !it.isArchived && it.deletedAt == 0L }
        val prayers = if (habits.any { it.prayerAnchor.isNotEmpty() }) AdhanUnionBridge.query(context) else emptyList()
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
        val logs = db.habitLogs(from = day, to = day).associateBy { it.habitId }
        val armed = mutableSetOf<String>()
        for (habit in habits) {
            val target = if (habit.goalType == HabitGoal.CHECK) 1 else habit.targetCount.coerceAtLeast(1)
            val at = nextHabitAt(habit, now, zone, (logs[habit.id]?.value ?: 0) >= target, prayers) ?: continue
            val alarm = habitBroadcast(context, TaskReminderReceiver.HABIT_REMINDER, habit.id)
            if (canUseExact(manager)) {
                try { manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, habitDetail(context, habit.id)), alarm) }
                catch (_: SecurityException) { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm) }
            } else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
            armed.add(habit.id)
        }
        (prefs.getStringSet("ids", emptySet()) ?: emptySet()).filter { it !in armed }.forEach {
            manager.cancel(habitBroadcast(context, TaskReminderReceiver.HABIT_REMINDER, it))
        }
        prefs.edit().putStringSet("ids", armed).apply()
    }

    internal fun postHabit(context: Context, db: TaskDb, id: String) {
        val habit = db.habits().firstOrNull { it.id == id && !it.isArchived } ?: return
        val day = LocalDate.now().toEpochDay()
        val value = db.habitLogs(id, day, day).firstOrNull()?.value ?: 0
        val target = if (habit.goalType == HabitGoal.CHECK) 1 else habit.targetCount.coerceAtLeast(1)
        if (value >= target || !canNotify(context)) return
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(HABIT_CHANNEL, localized.getString(R.string.habit_reminder_channel), NotificationManager.IMPORTANCE_HIGH))
        val body = if (habit.goalType == HabitGoal.COUNT) localized.getString(R.string.habit_reminder_count, target) else localized.getString(R.string.habit_reminder_body)
        val notification = Notification.Builder(localized, HABIT_CHANNEL).setSmallIcon(R.drawable.ic_sahl_mono)
            .setContentTitle(habit.name).setContentText(body).setContentIntent(habitDetail(context, id))
            .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, localized.getString(R.string.habit_log_done), habitBroadcast(context, TaskReminderReceiver.HABIT_DONE, id)).build()).build()
        try { manager.notify("habit:" + id, 1, notification) } catch (_: SecurityException) { }
    }

    internal fun dismissHabit(context: Context, id: String) =
        context.getSystemService(NotificationManager::class.java).cancel("habit:" + id, 1)

    fun snooze(context: Context, db: TaskDb, id: String, minutes: Int) {
        val task = db.task(id) ?: return
        if (task.isCompleted || task.trashedAt != 0L || task.reminderOffsetMin < 0) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(SHOWN + id)) return
        prefs.edit().putLong(SNOOZE + id, System.currentTimeMillis() + minutes * 60_000L).apply()
        dismiss(context, id)
    }

    fun dismiss(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(id, 0)
    }

    private fun post(context: Context, manager: NotificationManager, task: Task): Boolean = try {
        val localized = SahlUi.localize(context)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, localized.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_HIGH,
        ).apply { enableVibration(true) })
        val notification = Notification.Builder(localized, CHANNEL)
            .setSmallIcon(R.drawable.ic_sahl_mono)
            .setContentTitle(task.title)
            .setContentText(localized.getString(R.string.reminder_channel))
            .setContentIntent(detail(context, task.id))
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(action(localized, task.id, TaskReminderReceiver.COMPLETE, R.string.mark_complete))
            .addAction(action(localized, task.id, TaskReminderReceiver.SNOOZE_15, R.string.snooze_15))
            .addAction(action(localized, task.id, TaskReminderReceiver.SNOOZE_60, R.string.snooze_60))
            .build()
        manager.notify(task.id, 0, notification)
        true
    } catch (_: SecurityException) {
        false
    }

    private fun action(context: Context, id: String, action: String, label: Int): Notification.Action =
        Notification.Action.Builder(null, context.getString(label), broadcast(context, action, id)).build()

    private fun broadcast(context: Context, action: String, id: String? = null): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(context, TaskReminderReceiver::class.java).apply {
            this.action = action
            if (id != null) data = taskUri(id)
        }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun taskUri(id: String): Uri = Uri.Builder().scheme("sahltasks").authority("task").appendPath(id).build()

    fun detailIntent(context: Context, id: String): Intent = Intent(context, TaskDetailActivity::class.java)
        .setData(taskUri(id)).putExtra(TaskDetailActivity.EXTRA_TASK_ID, id)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun detail(context: Context, id: String): PendingIntent =
        PendingIntent.getActivity(context, 0, detailIntent(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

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

/** Task and habit alarms, plus a date boundary while a widget or prayer link needs it. */
object TaskScheduler {
    private const val PREFS = "task_reminders"
    internal const val CHANNEL = "task_reminders"
    private const val ARMED = "armed:"
    private const val SHOWN = "shown:"
    private const val SNOOZE = "snooze:"
    private const val DEFAULT_TIME = 9 * 60
    private const val FOLLOW_UP = "follow:"
    private const val POSTED = "posted:"
    private const val DAY_MS = 86_400_000L
    private const val FOLLOW_UP_SLOT = MAX_TASK_REMINDERS
    private const val SNOOZE_SLOT = FOLLOW_UP_SLOT + 1

    fun canUseExact(manager: AlarmManager): Boolean =
        Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun requestRefresh(context: Context) {
        val repo = TaskRepo.get(context)
        repo.io({ repo.refreshSurfaces(it, updateWidgets = false) })
    }

    internal fun shouldScheduleBoundary(
        hasWidgets: Boolean,
        hasHabitWidgets: Boolean,
        statusBarEnabled: Boolean,
        queryPrayers: Boolean,
        hasActiveHabits: Boolean,
        hasPinnedTasks: Boolean,
        hasDatedOpenTasks: Boolean,
    ): Boolean = hasWidgets || hasHabitWidgets || statusBarEnabled || queryPrayers ||
        hasActiveHabits || hasPinnedTasks || hasDatedOpenTasks

    internal fun nextBoundaryEpochMs(boundaryDay: Long?, zone: ZoneId): Long? =
        boundaryDay?.let { runCatching { LocalDate.ofEpochDay(it).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull() }

    /** Runs on the repository thread. Recorded triggers survive process death and delayed idle alarms. */
    fun refresh(
        context: Context,
        db: TaskDb,
        alarmFired: Boolean = false,
        updateWidgets: Boolean = true,
        now: Long = System.currentTimeMillis(),
        forcePinnedTaskId: String? = null,
        forceStatusBar: Boolean = false,
        silentRollover: Boolean = false,
    ) {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val allTasks = db.tasks()
        val tasks = allTasks.filter { !it.isCompleted && it.trashedAt == 0L }
        val day = today.toEpochDay()
        val completedToday = NotificationHelper.statusBarDoneTodayCount(allTasks, day, zone)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.all
        val update = prefs.edit()
        val notifications = context.getSystemService(NotificationManager::class.java)
        val allowed = canNotify(context) && notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        val reminders = tasks.filter { task ->
            task.isPinnedNotification || task.reminderChoices().any { it is TaskReminder.BeforeDue }
        }
        val anchorDay = reminders.asSequence().filter { it.prayerAnchor.isNotEmpty() }.mapNotNull { it.dueDateEpochDay }
            .filter { it >= day }.minOrNull()
        val queryPrayers = anchorDay != null && anchorDay <= day + 1
        val prayers = if (queryPrayers) AdhanUnionBridge.query(context) else emptyList()
        val manager = context.getSystemService(AlarmManager::class.java)
        // Cancel the single global alarm left by earlier versions. Its stored timestamps remain readable.
        manager.cancel(broadcast(context, TaskReminderReceiver.REMINDER))
        val prefixes = listOf(ARMED, SHOWN, SNOOZE, FOLLOW_UP, POSTED)
        val trackedIds = previous.keys.mapNotNull { key ->
            prefixes.firstOrNull { key.startsWith(it) }?.let { key.removePrefix(it) }
        }.toSet()
        val openIds = tasks.map { it.id }.toSet()
        for (id in trackedIds - openIds) {
            prefixes.forEach { update.remove(it + id) }
            for (slot in 0..SNOOZE_SLOT) cancelTaskAlarm(context, manager, id, slot)
            dismiss(context, id)
        }
        for (task in tasks) {
            val id = task.id
            if (id !in trackedIds && task.reminderOffsetMin < 0 && task.extraReminders.isEmpty()) continue
            val times = reminderTimes(task, dueAt(task, zone, prayers))
            val armed = timesIn(previous[ARMED + id])
            val shown = timesIn(previous[SHOWN + id]).intersect(times.toSet()).toMutableSet()
            var posted = previous[POSTED + id] == true
            var snooze = previous[SNOOZE + id] as? Long
            var follow = FollowUp.decode(previous[FOLLOW_UP + id] as? String)
                ?.takeIf { it.source in times && it.interval == task.constantAlertIntervalMin.validAlertInterval() && now <= it.until }
            val alarms = mutableMapOf<Int, Long>()

            if (snooze != null) {
                follow = null
                // Reminders that fall within the snooze window are covered by the snoozed alert.
                shown.addAll(times.filter { it <= now })
                if (allowed && snooze <= now && (alarmFired || snooze < now) && post(context, notifications, task)) {
                    snooze = null
                    posted = true
                } else if (allowed) {
                    alarms[SNOOZE_SLOT] = snooze
                }
            }
            if (allowed && snooze == null) {
                val due = times.filter { it !in shown && (it == now && alarmFired ||
                    it <= now && it in armed && now - it < DAY_MS && (alarmFired || it < now)) }
                if (due.isNotEmpty() && post(context, notifications, task)) {
                    posted = true
                    shown.addAll(due)
                    follow = FollowUp.start(due.last(), now, task.constantAlertIntervalMin)
                } else if (follow != null && follow.at <= now) {
                    follow = if (post(context, notifications, task)) follow.next(now) else null
                }
                times.forEachIndexed { index, at ->
                    if (at >= now && at !in shown) alarms[index] = at
                }
                follow?.let { alarms[FOLLOW_UP_SLOT] = it.at }
            }
            for (slot in 0..SNOOZE_SLOT) {
                val at = alarms[slot]
                if (at == null) cancelTaskAlarm(context, manager, id, slot)
                else scheduleTaskAlarm(context, manager, id, slot, at)
            }
            update.putStringSet(ARMED + id, alarms.filterKeys { it < MAX_TASK_REMINDERS }.values.map(Long::toString).toSet())
            // A snooze suppresses regular alarms temporarily; keep shown times for deduplication.
            if (posted) update.putBoolean(POSTED + id, true)
            if (times.isEmpty() && shown.isEmpty() && previous[SHOWN + id] is Long && !posted) dismiss(context, id)
            update.putStringSet(SHOWN + id, shown.map(Long::toString).toSet())
            if (snooze == null) update.remove(SNOOZE + id) else update.putLong(SNOOZE + id, snooze)
            if (follow == null) update.remove(FOLLOW_UP + id) else update.putString(FOLLOW_UP + id, follow.encode())
            if (alarms.isEmpty() && shown.isEmpty() && snooze == null && follow == null) {
                update.remove(ARMED + id).remove(SHOWN + id)
            }
        }
        update.apply()
        val prayerDue = tasks.filter { it.isPinnedNotification && it.prayerAnchor.isNotEmpty() }
            .associate { it.id to dueAt(it, zone, prayers) }
        NotificationHelper.refreshPinned(context, tasks, prayerDue, forcePinnedTaskId, today = day)
        NotificationHelper.refreshStatusBar(context, tasks, day, force = forceStatusBar, completedToday = completedToday)
        MorningBriefingScheduler.refresh(context, now, zone)

        refreshHabits(context, db, now, zone, silentRollover = silentRollover)

        val boundary = broadcast(context, TaskReminderReceiver.BOUNDARY)
        val hasWidgets = if (updateWidgets) TasksWidgetProvider.refresh(context, db) else TasksWidgetProvider.hasWidgets(context)
        val hasHabitWidgets = if (updateWidgets) HabitsWidgetProvider.refresh(context, db) else HabitsWidgetProvider.hasWidgets(context)
        val hasActiveHabits = db.habits().any { !it.isArchived && it.deletedAt == 0L }
        val hasPinnedTasks = tasks.any { it.isPinnedNotification }
        val hasDatedOpenTasks = tasks.any { it.dueDateEpochDay != null }
        val boundaryDay = if (shouldScheduleBoundary(
                hasWidgets = hasWidgets,
                hasHabitWidgets = hasHabitWidgets,
                statusBarEnabled = NotificationHelper.statusBarEnabled(context),
                queryPrayers = queryPrayers,
                hasActiveHabits = hasActiveHabits,
                hasPinnedTasks = hasPinnedTasks,
                hasDatedOpenTasks = hasDatedOpenTasks,
            )
        ) day + 1 else anchorDay?.minus(1)
        val midnight = nextBoundaryEpochMs(boundaryDay, zone)
        if (midnight != null) {
            if (canUseExact(manager)) {
                try {
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, midnight, boundary)
                } catch (_: SecurityException) {
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, midnight, boundary)
                }
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, midnight, boundary)
            }
        } else {
            manager.cancel(boundary)
        }
    }

    private fun dueAt(task: Task, zone: ZoneId, prayers: List<AdhanUnionBridge.Prayer>): Long? {
        val day = task.dueDateEpochDay ?: return null
        val fixed = runCatching {
            LocalDate.ofEpochDay(day).atTime(0, 0).plusMinutes((task.dueTimeMin ?: DEFAULT_TIME).toLong())
                .atZone(zone).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return if (task.prayerAnchor.isEmpty()) fixed
        else AdhanUnionBridge.resolve(task.prayerAnchor, day, prayers, zone) ?: fixed.takeIf { task.dueTimeMin != null }
    }

    internal fun reminderTimes(task: Task, dueAt: Long?): List<Long> =
        task.reminderChoices().mapNotNull {
            when (it) {
                is TaskReminder.BeforeDue -> dueAt?.minus(it.minutes * 60_000L)
                is TaskReminder.Exact -> it.at
            }
        }.distinct().sorted()

    private fun timesIn(stored: Any?): Set<Long> = when (stored) {
        is Long -> setOf(stored)
        is Set<*> -> stored.mapNotNull { (it as? String)?.toLongOrNull() }.toSet()
        else -> emptySet()
    }

    internal data class FollowUp(val source: Long, val at: Long, val until: Long, val interval: Int, val remaining: Int) {
        fun next(now: Long): FollowUp? {
            val nextAt = now + interval * 60_000L
            return copy(at = nextAt, remaining = remaining - 1).takeIf { it.remaining > 0 && nextAt <= until }
        }

        fun encode(): String = listOf(source, at, until, interval, remaining).joinToString(",")

        companion object {
            fun start(source: Long, now: Long, interval: Int): FollowUp? =
                interval.validAlertInterval().takeIf { it > 0 }?.let {
                    FollowUp(source, now + it * 60_000L, now + 120 * 60_000L, it, 12)
                }

            fun decode(encoded: String?): FollowUp? {
                val parts = encoded?.split(',')?.mapNotNull(String::toLongOrNull) ?: return null
                if (parts.size != 5) return null
                return FollowUp(parts[0], parts[1], parts[2], parts[3].toInt(), parts[4].toInt())
            }
        }
    }

    // The full task URI disambiguates any hash collisions between task IDs.
    internal fun reminderRequestCode(id: String, slot: Int): Int = (id.hashCode() shl 3) or slot

    private fun taskAlarm(context: Context, id: String, slot: Int, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, reminderRequestCode(id, slot),
            Intent(context, TaskReminderReceiver::class.java).setAction(TaskReminderReceiver.REMINDER)
                .setData(taskUri(id).buildUpon().appendQueryParameter("slot", slot.toString()).build()),
            PendingIntent.FLAG_IMMUTABLE or flags)

    private fun cancelTaskAlarm(context: Context, manager: AlarmManager, id: String, slot: Int) {
        taskAlarm(context, id, slot, PendingIntent.FLAG_NO_CREATE)?.let {
            manager.cancel(it)
            it.cancel()
        }
    }

    private fun scheduleTaskAlarm(context: Context, manager: AlarmManager, id: String, slot: Int, at: Long) {
        val alarm = taskAlarm(context, id, slot, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        if (canUseExact(manager)) {
            try {
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, detail(context, id)), alarm)
                return
            } catch (_: SecurityException) { }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
    }

    internal const val HABIT_CHANNEL = "habit_reminders"
    internal const val HABIT_REQUEST_CODE = 1
    internal const val HABIT_DIGEST_TAG = "habit_digest"
    internal const val HABIT_DIGEST_ID = 6
    private const val HABIT_PREFS = "habit_alarm_ids"

    private const val HABIT_PRAYER_SLOT = MAX_HABIT_REMINDERS
    internal const val HABIT_CATCHUP_SLOT = HABIT_PRAYER_SLOT + 1
    internal const val HABIT_DONE_SLOT = HABIT_CATCHUP_SLOT + 1
    internal const val HABIT_CATCHUP_TAG_PREFIX = "habit_catchup:"

    internal data class HabitCatchupAlarm(val missedDate: LocalDate, val triggerAt: Long)

    private fun habitPrayerAnchor(habit: Habit): String? =
        habit.prayerAnchor.takeIf { it.isNotEmpty() }?.let {
            // Habit chips historically stored bare lowercase names.
            "${it.substringBefore(':').uppercase()}:${it.substringAfter(':', "0")}"
        }

    internal fun nextHabitCatchupAlarm(
        habit: Habit,
        logs: List<HabitLog>,
        now: Long,
        zone: ZoneId,
        prayers: List<AdhanUnionBridge.Prayer>,
    ): HabitCatchupAlarm? {
        if (habit.isArchived || habit.deletedAt != 0L) return null
        if (!HabitEngine.isNonDaily(habit)) return null
        val primaryTime = habit.reminderTimes().firstOrNull()
        val prayer = habitPrayerAnchor(habit)
        if (primaryTime == null && prayer == null) return null

        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = HabitEngine.startDate(habit, zone)
        val values = logs.filter { it.habitId == habit.id && it.deletedAt == 0L }
            .associate { it.epochDay to it.value }

        fun triggerOn(date: LocalDate): Long? =
            if (primaryTime != null) {
                date.atStartOfDay().plusMinutes(primaryTime.toLong()).atZone(zone).toInstant().toEpochMilli()
            } else {
                AdhanUnionBridge.resolve(requireNotNull(prayer), date.toEpochDay(), prayers, zone)
            }

        // Case 1: Yesterday was scheduled (on/after startDate) and is still MISSED (neither DONE nor PARTIAL),
        // today is not scheduled and has no log yet, and today's catch-up time is still ahead.
        val yesterday = today.minusDays(1)
        if (!HabitEngine.scheduled(habit, today) &&
            HabitEngine.scheduled(habit, yesterday) &&
            (start == null || !yesterday.isBefore(start)) &&
            (values[yesterday.toEpochDay()] ?: 0) == 0 &&
            (values[today.toEpochDay()] ?: 0) == 0
        ) {
            val at = triggerOn(today)
            if (at != null && at > now) return HabitCatchupAlarm(yesterday, at)
        }

        // Case 2: Today is scheduled (on/after startDate), still has no log (neither DONE nor PARTIAL),
        // and tomorrow is not scheduled -> arm a single next-day follow-up reminder.
        val tomorrow = today.plusDays(1)
        if (HabitEngine.scheduled(habit, today) &&
            !HabitEngine.scheduled(habit, tomorrow) &&
            (start == null || !today.isBefore(start)) &&
            (values[today.toEpochDay()] ?: 0) == 0
        ) {
            val at = triggerOn(tomorrow)
            if (at != null && at > now) return HabitCatchupAlarm(today, at)
        }

        return null
    }

    internal fun hasDueHabitReminderToday(
        habit: Habit, now: Long, zone: ZoneId, prayers: List<AdhanUnionBridge.Prayer>,
    ): Boolean {
        if (habit.isArchived || habit.deletedAt != 0L) return false
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (!HabitEngine.scheduled(habit, today)) return false
        val fixedDue = habit.reminderTimes().any {
            today.atStartOfDay().plusMinutes(it.toLong()).atZone(zone).toInstant().toEpochMilli() <= now
        }
        if (fixedDue) return true
        val prayer = habitPrayerAnchor(habit) ?: return false
        val at = AdhanUnionBridge.resolve(prayer, today.toEpochDay(), prayers, zone)
        return at != null && at <= now
    }

    internal fun nextHabitAlarms(habit: Habit, now: Long, zone: ZoneId, completedToday: Boolean,
                                 prayers: List<AdhanUnionBridge.Prayer>): Map<Int, Long> {
        if (habit.isArchived || habit.deletedAt != 0L) return emptyMap()
        val times = habit.reminderTimes()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val alarms = mutableMapOf<Int, Long>()
        val prayer = habitPrayerAnchor(habit)
        val slotCount = times.size + if (prayer != null) 1 else 0
        for (offset in 0..7) {
            if (alarms.size == slotCount) break
            val date = today.plusDays(offset.toLong())
            if (offset == 0 && completedToday) continue
            if (!HabitEngine.scheduled(habit, date)) continue
            val fixed = times.map { date.atStartOfDay().plusMinutes(it.toLong()).atZone(zone).toInstant().toEpochMilli() }
            fixed.forEachIndexed { slot, at ->
                if (at > now) alarms.putIfAbsent(slot, at)
            }
            if (prayer != null && HABIT_PRAYER_SLOT !in alarms) {
                val at = AdhanUnionBridge.resolve(prayer, date.toEpochDay(), prayers, zone)
                if (at != null && at > now && at !in fixed) alarms[HABIT_PRAYER_SLOT] = at
            }
        }
        return alarms
    }

    private fun habitBroadcast(context: Context, action: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(context, HABIT_REQUEST_CODE, Intent(context, TaskReminderReceiver::class.java)
            .setAction(action).setData(habitUri(id)), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun habitDoneBroadcast(context: Context, id: String, epochDay: Long, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, TaskReminderReceiver::class.java)
                .setAction(TaskReminderReceiver.HABIT_DONE)
                .setData(habitUri(id).buildUpon().appendQueryParameter("day", epochDay.toString()).build())
                .putExtra(TaskReminderReceiver.EXTRA_EPOCH_DAY, epochDay),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    // The full ID and slot also live in the URI so hash collisions cannot alias Android intents.
    internal fun habitRequestCode(id: String, slot: Int): Int = id.hashCode() * 8 + slot

    private fun habitAlarm(context: Context, id: String, slot: Int, flags: Int): PendingIntent? {
        val uri = habitUri(id).buildUpon().appendQueryParameter("slot", slot.toString()).build()
        val intent = Intent(context, TaskReminderReceiver::class.java)
            .setAction(TaskReminderReceiver.HABIT_REMINDER).setData(uri)
        return PendingIntent.getBroadcast(context, habitRequestCode(id, slot), intent, PendingIntent.FLAG_IMMUTABLE or flags)
    }

    private fun habitCatchupAlarm(context: Context, id: String, flags: Int): PendingIntent? {
        val uri = habitUri(id).buildUpon().appendQueryParameter("slot", HABIT_CATCHUP_SLOT.toString()).build()
        val intent = Intent(context, TaskReminderReceiver::class.java)
            .setAction(TaskReminderReceiver.HABIT_CATCHUP_REMINDER).setData(uri)
        return PendingIntent.getBroadcast(context, habitRequestCode(id, HABIT_CATCHUP_SLOT), intent, PendingIntent.FLAG_IMMUTABLE or flags)
    }

    internal fun habitUri(id: String): Uri = Uri.Builder().scheme("sahltasks").authority("habit").appendPath(id).build()

    private fun habitDetail(context: Context, id: String): PendingIntent = PendingIntent.getActivity(
        context, habitRequestCode(id, HABIT_DONE_SLOT), Intent(context, HabitDetailActivity::class.java).setData(habitUri(id))
            .putExtra(HabitDetailActivity.EXTRA_HABIT_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun habitDigestDismissed(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, HABIT_DIGEST_ID, Intent(context, TaskReminderReceiver::class.java)
            .setAction(TaskReminderReceiver.HABIT_DISMISSED),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun sortHabitsForDigest(habits: List<Habit>): List<Habit> =
        habits.sortedWith(
            compareBy<Habit>({ it.sortOrder }, { it.reminderTimes().firstOrNull() ?: Int.MAX_VALUE }, { it.name }),
        )

    internal fun dueHabitsForDigest(
        habits: List<Habit>,
        logs: List<HabitLog>,
        now: Long,
        zone: ZoneId,
        prayers: List<AdhanUnionBridge.Prayer>,
        postedToday: Set<String>,
    ): List<Habit> {
        val todayDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return sortHabitsForDigest(HabitEngine.dueIncompleteForDate(habits, logs, todayDate))
    }

    private fun refreshHabits(context: Context, db: TaskDb, now: Long, zone: ZoneId, silentRollover: Boolean = false) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences(HABIT_PREFS, Context.MODE_PRIVATE)
        val allHabits = db.habits()
        val habits = allHabits.filter { !it.isArchived && it.deletedAt == 0L }
        val prayers = if (habits.any { it.prayerAnchor.isNotEmpty() }) AdhanUnionBridge.query(context) else emptyList()
        val todayDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val day = todayDate.toEpochDay()
        val recentLogs = db.habitLogs(from = day - 1, to = day)
        val logs = recentLogs.filter { it.epochDay == day }.associateBy { it.habitId }
        val yesterdayLogs = recentLogs.filter { it.epochDay == day - 1 }.associateBy { it.habitId }
        val previous = prefs.getStringSet("ids", emptySet()).orEmpty()
        val storedDay = prefs.getLong("posted_day", Long.MIN_VALUE)
        val postedToday = if (storedDay == day) {
            prefs.getStringSet("posted_today", emptySet()).orEmpty().toMutableSet()
        } else {
            notifications.cancel(HABIT_DIGEST_TAG, HABIT_DIGEST_ID)
            notifications.activeNotifications
                .filter { it.id == 1 && (it.tag?.startsWith("habit:") == true || it.tag?.startsWith(HABIT_CATCHUP_TAG_PREFIX) == true) }
                .forEach { notifications.cancel(it.tag, 1) }
            mutableSetOf()
        }
        // Clean up any legacy per-habit notifications replaced by the single grouped digest.
        notifications.activeNotifications
            .filter { it.id == 1 && it.tag?.startsWith("habit:") == true }
            .forEach { notifications.cancel(it.tag, 1) }
        val armed = mutableSetOf<String>()
        fun cancel(alarm: PendingIntent?) {
            if (alarm == null) return
            manager.cancel(alarm)
            alarm.cancel()
        }
        fun schedule(at: Long, id: String, alarm: PendingIntent) {
            if (canUseExact(manager)) {
                try { manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, habitDetail(context, id)), alarm) }
                catch (_: SecurityException) { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm) }
            } else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
        }
        for (id in previous + allHabits.map { it.id }) {
            val legacy = Intent(context, TaskReminderReceiver::class.java)
                .setAction(TaskReminderReceiver.HABIT_REMINDER).setData(habitUri(id))
            cancel(PendingIntent.getBroadcast(context, HABIT_REQUEST_CODE, legacy,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE))
        }
        for (habit in habits) {
            val target = if (habit.goalType == HabitGoal.CHECK) 1 else habit.targetCount.coerceAtLeast(1)
            val todayValue = logs[habit.id]?.value ?: 0
            val yesterdayValue = yesterdayLogs[habit.id]?.value ?: 0
            val completedToday = todayValue >= target
            val alarms = nextHabitAlarms(habit, now, zone, completedToday, prayers)
            for ((slot, at) in alarms) {
                val alarm = requireNotNull(habitAlarm(context, habit.id, slot, PendingIntent.FLAG_UPDATE_CURRENT))
                schedule(at, habit.id, alarm)
            }
            // Reconcile every slot even if the persisted alarm index was lost.
            for (slot in 0..HABIT_PRAYER_SLOT) {
                if (slot !in alarms) cancel(habitAlarm(context, habit.id, slot, PendingIntent.FLAG_NO_CREATE))
            }
            val catchup = nextHabitCatchupAlarm(habit, recentLogs, now, zone, prayers)
            if (catchup != null) {
                val alarm = requireNotNull(habitCatchupAlarm(context, habit.id, PendingIntent.FLAG_UPDATE_CURRENT))
                schedule(catchup.triggerAt, habit.id, alarm)
            } else {
                cancel(habitCatchupAlarm(context, habit.id, PendingIntent.FLAG_NO_CREATE))
            }
            if (alarms.isNotEmpty() || catchup != null) armed.add(habit.id)
            if (todayValue > 0 || yesterdayValue > 0 || !HabitEngine.isNonDaily(habit) || HabitEngine.scheduled(habit, todayDate)) {
                dismissHabitCatchup(context, habit.id)
            }
            if (completedToday || !HabitEngine.scheduled(habit, todayDate)) {
                dismissHabit(context, habit.id)
            }
        }
        val progress = HabitEngine.digestProgressForDate(habits, recentLogs, todayDate)
        val digestHabits = sortHabitsForDigest(progress.remaining)
        if (digestHabits.isEmpty()) {
            notifications.cancel(HABIT_DIGEST_TAG, HABIT_DIGEST_ID)
        } else {
            val hasNewDue = digestHabits.any { it.id !in postedToday && hasDueHabitReminderToday(it, now, zone, prayers) }
            if (postHabitDigest(
                    context,
                    digestHabits,
                    logs,
                    day,
                    silent = silentRollover || !hasNewDue,
                    completedHabitsToday = progress.completedToday,
                    totalHabitsDueToday = progress.totalDueToday,
                )
            ) {
                postedToday.addAll(digestHabits.map { it.id })
            }
        }
        val activeIds = habits.mapTo(mutableSetOf()) { it.id }
        for (id in (previous + allHabits.map { it.id }) - activeIds) {
            for (slot in 0..HABIT_PRAYER_SLOT) cancel(habitAlarm(context, id, slot, PendingIntent.FLAG_NO_CREATE))
            cancel(habitCatchupAlarm(context, id, PendingIntent.FLAG_NO_CREATE))
            dismissHabit(context, id)
            dismissHabitCatchup(context, id)
        }
        prefs.edit()
            .putStringSet("ids", armed)
            .putLong("posted_day", day)
            .putStringSet("posted_today", postedToday)
            .apply()
    }

    internal fun postHabit(
        context: Context,
        db: TaskDb,
        id: String,
        silent: Boolean = false,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        val habit = db.habits().firstOrNull { it.id == id && !it.isArchived && it.deletedAt == 0L } ?: return false
        val todayDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (!HabitEngine.scheduled(habit, todayDate)) return false
        val day = todayDate.toEpochDay()
        val value = db.habitLogs(id, day, day).firstOrNull()?.value ?: 0
        val target = if (habit.goalType == HabitGoal.CHECK) 1 else habit.targetCount.coerceAtLeast(1)
        if (value >= target || !canNotify(context)) return false
        val prefs = context.getSharedPreferences(HABIT_PREFS, Context.MODE_PRIVATE)
        val posted = if (prefs.getLong("posted_day", Long.MIN_VALUE) == day) {
            prefs.getStringSet("posted_today", emptySet()).orEmpty().toMutableSet()
        } else mutableSetOf()
        posted.add(id)
        prefs.edit().putLong("posted_day", day).putStringSet("posted_today", posted).apply()
        if (!silent && CarConnectionDetector.shouldUseCarNotification(context)) {
            postHabitCarAlert(context, habit, day)
        }
        return refreshHabitDigest(context, db, silent = silent, now = now, zone = zone)
    }

    private fun postHabitCarAlert(context: Context, habit: Habit, day: Long) {
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        NotificationHelper.ensureCarChannel(localized, manager)
        val dueTime = habit.reminderTimes().firstOrNull()?.let { Fmt.time(localized, it) }
        val body = dueTime ?: if (habit.goalType == HabitGoal.COUNT) {
            localized.getString(R.string.habit_reminder_count, habit.targetCount.coerceAtLeast(1))
        } else {
            localized.getString(R.string.habit_reminder_body)
        }
        val tag = "habit_car:${habit.id}"
        val uri = habitUri(habit.id)
        val markRead = NotificationHelper.carMarkReadIntent(context, habitRequestCode(habit.id, 6), uri, tag, 1)
        val reply = NotificationHelper.carReplyIntent(context, habitRequestCode(habit.id, 7), uri, "habit", tag, 1, epochDay = day)
        val notification = NotificationHelper.buildCarReminderNotification(
            localized, habit.name, body, markRead, reply, habitDetail(context, habit.id),
        )
        try {
            manager.notify(tag, 1, notification)
        } catch (_: SecurityException) { }
    }

    internal fun refreshHabitDigest(
        context: Context,
        db: TaskDb,
        silent: Boolean = true,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val habits = db.habits().filter { !it.isArchived && it.deletedAt == 0L }
        val todayDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val day = todayDate.toEpochDay()
        val logs = db.habitLogs(from = day, to = day)
        val progress = HabitEngine.digestProgressForDate(habits, logs, todayDate)
        val due = sortHabitsForDigest(progress.remaining)
        if (due.isEmpty()) {
            manager.cancel(HABIT_DIGEST_TAG, HABIT_DIGEST_ID)
            return false
        }
        return postHabitDigest(
            context,
            due,
            logs.associateBy { it.habitId },
            day,
            silent = silent,
            completedHabitsToday = progress.completedToday,
            totalHabitsDueToday = progress.totalDueToday,
        )
    }

    internal fun postHabitDigest(
        context: Context,
        dueHabits: List<Habit>,
        todayLogs: Map<String, HabitLog>,
        day: Long,
        silent: Boolean = false,
        completedHabitsToday: Int = 0,
        totalHabitsDueToday: Int = dueHabits.size + completedHabitsToday.coerceAtLeast(0),
    ): Boolean {
        if (dueHabits.isEmpty() || !canNotify(context)) return false
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val channelId = if (silent) NotificationHelper.PINNED_CHANNEL else HABIT_CHANNEL
        if (silent) {
            manager.createNotificationChannel(NotificationChannel(
                NotificationHelper.PINNED_CHANNEL, localized.getString(R.string.pin_channel), NotificationManager.IMPORTANCE_LOW,
            ))
        } else {
            manager.createNotificationChannel(NotificationChannel(
                HABIT_CHANNEL, localized.getString(R.string.habit_reminder_channel), NotificationManager.IMPORTANCE_HIGH,
            ).apply { enableVibration(true) })
        }
        val totalDue = totalHabitsDueToday.coerceAtLeast(dueHabits.size)
        val completedCount = completedHabitsToday.coerceIn(0, totalDue)
        val progressPct = if (totalDue > 0) ((completedCount * 100) / totalDue).coerceIn(0, 100) else 0
        val progressBadge = localized.getString(
            R.string.habit_digest_done_progress,
            Fmt.number(localized, completedCount),
            Fmt.number(localized, totalDue),
        )
        val remainingTitle = localized.getString(R.string.habit_digest_title, Fmt.number(localized, dueHabits.size))
        val single = dueHabits.singleOrNull()
        val title = single?.name ?: remainingTitle
        val collapsedBody = if (single != null) {
            val target = if (single.goalType == HabitGoal.CHECK) 1 else single.targetCount.coerceAtLeast(1)
            if (single.goalType == HabitGoal.COUNT) localized.getString(R.string.habit_reminder_count, target)
            else localized.getString(R.string.habit_reminder_body)
        } else {
            dueHabits.take(3).joinToString(" · ") { it.name }
        }
        val collapsed = android.widget.RemoteViews(localized.packageName, R.layout.sahl_notif_collapsed).apply {
            setTextViewText(R.id.sahl_notif_title, title)
            setTextViewText(R.id.sahl_notif_subtitle, collapsedBody)
            setViewVisibility(R.id.sahl_notif_subtitle, android.view.View.VISIBLE)
            if (totalDue > 0) {
                setViewVisibility(R.id.sahl_notif_status, android.view.View.VISIBLE)
                setTextViewText(R.id.sahl_notif_status, progressBadge)
                setInt(R.id.sahl_notif_status, "setBackgroundResource", R.drawable.bg_sahl_notif_pill_mint)
                setTextColor(R.id.sahl_notif_status, 0xFF1FD199.toInt())
            }
        }
        val expanded = android.widget.RemoteViews(localized.packageName, R.layout.sahl_notif_habit_digest_expanded).apply {
            setTextViewText(R.id.sahl_hd_title, remainingTitle)
            if (totalDue > 0) {
                setViewVisibility(R.id.sahl_hd_pill, android.view.View.VISIBLE)
                setTextViewText(R.id.sahl_hd_pill, progressBadge)
                setViewVisibility(R.id.sahl_hd_progress, android.view.View.VISIBLE)
                setProgressBar(R.id.sahl_hd_progress, 100, progressPct, false)
            } else {
                setViewVisibility(R.id.sahl_hd_pill, android.view.View.GONE)
                setViewVisibility(R.id.sahl_hd_progress, android.view.View.GONE)
            }
            val rows = intArrayOf(R.id.sahl_hd_row_1, R.id.sahl_hd_row_2, R.id.sahl_hd_row_3, R.id.sahl_hd_row_4, R.id.sahl_hd_row_5)
            val divs = intArrayOf(0, R.id.sahl_hd_div_2, R.id.sahl_hd_div_3, R.id.sahl_hd_div_4, R.id.sahl_hd_div_5)
            val checks = intArrayOf(R.id.sahl_hd_check_1, R.id.sahl_hd_check_2, R.id.sahl_hd_check_3, R.id.sahl_hd_check_4, R.id.sahl_hd_check_5)
            val names = intArrayOf(R.id.sahl_hd_name_1, R.id.sahl_hd_name_2, R.id.sahl_hd_name_3, R.id.sahl_hd_name_4, R.id.sahl_hd_name_5)
            val metas = intArrayOf(R.id.sahl_hd_meta_1, R.id.sahl_hd_meta_2, R.id.sahl_hd_meta_3, R.id.sahl_hd_meta_4, R.id.sahl_hd_meta_5)
            val shown = dueHabits.take(rows.size)
            shown.forEachIndexed { idx, habit ->
                if (idx > 0) setViewVisibility(divs[idx], android.view.View.VISIBLE)
                setViewVisibility(rows[idx], android.view.View.VISIBLE)
                setTextViewText(names[idx], habit.name)
                setOnClickPendingIntent(names[idx], habitDetail(context, habit.id))
                setOnClickPendingIntent(
                    checks[idx],
                    habitDoneBroadcast(context, habit.id, day, requestCode = habitRequestCode(habit.id, HABIT_DONE_SLOT)),
                )
                if (habit.goalType == HabitGoal.COUNT) {
                    val target = habit.targetCount.coerceAtLeast(1)
                    val current = (todayLogs[habit.id]?.value ?: 0).coerceAtLeast(0)
                    setViewVisibility(metas[idx], android.view.View.VISIBLE)
                    setTextViewText(
                        metas[idx],
                        localized.getString(
                            R.string.habit_digest_progress,
                            Fmt.number(localized, current),
                            Fmt.number(localized, target),
                        ),
                    )
                }
            }
            val overflow = (dueHabits.size - shown.size).coerceAtLeast(0)
            if (overflow > 0) {
                setViewVisibility(R.id.sahl_hd_more, android.view.View.VISIBLE)
                setTextViewText(R.id.sahl_hd_more, localized.getString(R.string.habit_digest_more, Fmt.number(localized, overflow)))
            }
        }
        val openIntent = if (single != null) {
            habitDetail(context, single.id)
        } else {
            PendingIntent.getActivity(
                context, HABIT_DIGEST_ID, Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val builder = Notification.Builder(localized, channelId)
            .setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(NotificationHelper.GOLD)
            .setContentTitle(title)
            .setContentText(collapsedBody)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(collapsed)
            .setCustomBigContentView(expanded)
            .setContentIntent(openIntent)
            .setDeleteIntent(habitDigestDismissed(context))
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(silent)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        dueHabits.take(3).forEach { habit ->
            val label = if (single != null) localized.getString(R.string.habit_log_done)
            else localized.getString(R.string.habit_digest_action_done, habit.name)
            val action = Notification.Action.Builder(
                null,
                label,
                habitDoneBroadcast(context, habit.id, day, requestCode = habitRequestCode(habit.id, HABIT_DONE_SLOT)),
            ).build()
            builder.addAction(action)
        }
        val notification = builder.build()
        notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
        return try {
            manager.notify(HABIT_DIGEST_TAG, HABIT_DIGEST_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    internal fun postHabitCatchup(
        context: Context,
        db: TaskDb,
        id: String,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        val habit = db.habits().firstOrNull { it.id == id && !it.isArchived && it.deletedAt == 0L } ?: return false
        if (!HabitEngine.isNonDaily(habit) || !canNotify(context)) return false
        val todayDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val yesterday = todayDate.minusDays(1)
        val start = HabitEngine.startDate(habit, zone)
        if (HabitEngine.scheduled(habit, todayDate) || !HabitEngine.scheduled(habit, yesterday)) return false
        if (start != null && yesterday.isBefore(start)) return false
        val day = todayDate.toEpochDay()
        val yDay = yesterday.toEpochDay()
        val logs = db.habitLogs(id, yDay, day).associate { it.epochDay to it.value }
        if ((logs[yDay] ?: 0) > 0 || (logs[day] ?: 0) > 0) {
            dismissHabitCatchup(context, id)
            return false
        }
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            HABIT_CHANNEL, localized.getString(R.string.habit_reminder_channel), NotificationManager.IMPORTANCE_HIGH,
        ).apply { enableVibration(true) })
        val body = localized.getString(R.string.habit_catchup_notif_body)
        val tag = HABIT_CATCHUP_TAG_PREFIX + id
        val notification = if (CarConnectionDetector.shouldUseCarNotification(context)) {
            NotificationHelper.ensureCarChannel(localized, manager)
            val uri = habitUri(id)
            val markRead = NotificationHelper.carMarkReadIntent(context, habitRequestCode(id, 6), uri, tag, 1)
            val reply = NotificationHelper.carReplyIntent(context, habitRequestCode(id, 7), uri, "habit_catchup", tag, 1, epochDay = yDay)
            NotificationHelper.buildCarReminderNotification(localized, habit.name, body, markRead, reply, habitDetail(context, id))
        } else {
            val logYesterdayAction = Notification.Action.Builder(
                null,
                localized.getString(R.string.habit_catchup_log_yesterday),
                habitDoneBroadcast(context, id, yDay, requestCode = habitRequestCode(id, HABIT_CATCHUP_SLOT)),
            ).build()
            val logTodayAction = Notification.Action.Builder(
                null,
                localized.getString(R.string.habit_catchup_log_today),
                habitBroadcast(context, TaskReminderReceiver.HABIT_DONE, id),
            ).build()
            NotificationHelper.alert(
                localized,
                Notification.Builder(localized, HABIT_CHANNEL),
                habit.name,
                body,
                logYesterdayAction,
                logTodayAction,
            )
                .setContentIntent(habitDetail(context, id))
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build()
        }
        return try {
            manager.notify(tag, 1, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    internal fun dismissHabit(context: Context, id: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel("habit:" + id, 1)
        manager.cancel("habit_car:" + id, 1)
    }

    internal fun dismissHabitCatchup(context: Context, id: String) =
        context.getSystemService(NotificationManager::class.java).cancel(HABIT_CATCHUP_TAG_PREFIX + id, 1)

    fun snooze(context: Context, db: TaskDb, id: String, minutes: Int) {
        val task = db.task(id) ?: return
        if (task.isCompleted || task.trashedAt != 0L) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().remove(FOLLOW_UP + id).remove(POSTED + id)
            .putLong(SNOOZE + id, System.currentTimeMillis() + minutes * 60_000L).apply()
        cancelTaskAlarm(context, context.getSystemService(AlarmManager::class.java), id, FOLLOW_UP_SLOT)
        dismiss(context, id)
    }

    fun dismiss(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(id, 0)
    }

    private fun post(context: Context, manager: NotificationManager, task: Task): Boolean {
        return try {
            val localized = SahlUi.localize(context)
            val todayEpochDay = java.time.LocalDate.now().toEpochDay()
            if (CarConnectionDetector.shouldUseCarNotification(context)) {
                NotificationHelper.ensureCarChannel(localized, manager)
                val subtitle = NotificationHelper.buildTaskSubtitle(localized, task, todayEpochDay, localized.getString(R.string.reminder_channel))
                val uri = taskUri(task.id)
                val markRead = NotificationHelper.carMarkReadIntent(context, reminderRequestCode(task.id, 6), uri, task.id, 0)
                val reply = NotificationHelper.carReplyIntent(context, reminderRequestCode(task.id, 7), uri, "task", task.id, 0)
                val carNotif = NotificationHelper.buildCarReminderNotification(
                    localized, task.title, subtitle, markRead, reply, detail(context, task.id),
                )
                manager.notify(task.id, 0, carNotif)
                return true
            }
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, localized.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_HIGH,
            ).apply { enableVibration(true) })
            val nowTime = java.time.LocalTime.now()
            val nowMinuteOfDay = nowTime.hour * 60 + nowTime.minute
            val doneAction = action(localized, task.id, TaskReminderReceiver.COMPLETE, R.string.notification_done)
            val snooze15 = action(localized, task.id, TaskReminderReceiver.SNOOZE_15, R.string.snooze_15)
            val snooze60 = action(localized, task.id, TaskReminderReceiver.SNOOZE_60, R.string.snooze_60)
            fun buildTaskNotif(decorated: Boolean): android.app.Notification {
                val b = Notification.Builder(localized, CHANNEL)
                if (decorated) {
                    NotificationHelper.taskAlert(localized, b, task, todayEpochDay, nowMinuteOfDay, doneAction, snooze15, snooze60)
                } else {
                    b.setSmallIcon(R.drawable.ic_sahl_notif)
                        .setColor(NotificationHelper.GOLD)
                        .setContentTitle(task.title)
                        .setContentText(localized.getString(R.string.reminder_channel))
                        .addAction(doneAction)
                        .addAction(snooze15)
                        .addAction(snooze60)
                }
                return b.setContentIntent(detail(context, task.id))
                    .setAutoCancel(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .build()
            }
            val posted = runCatching { manager.notify(task.id, 0, buildTaskNotif(true)) }
            if (posted.isFailure) {
                val ex = posted.exceptionOrNull()
                if (ex is SecurityException) throw ex
                manager.notify(task.id, 0, buildTaskNotif(false))
            }
            true
        } catch (_: SecurityException) {
            false
        }
    }

    internal fun action(context: Context, id: String, action: String, label: Int): Notification.Action =
        Notification.Action.Builder(null, context.getString(label), broadcast(context, action, id)).build()

    internal fun pinnedDismissed(context: Context, id: String): PendingIntent =
        broadcast(context, TaskReminderReceiver.PINNED_DISMISSED, id)

    internal fun statusBarBroadcast(context: Context, action: String): PendingIntent =
        broadcast(context, action, null)

    internal fun completeBroadcast(context: Context, id: String): PendingIntent =
        broadcast(context, TaskReminderReceiver.COMPLETE, id)

    private fun broadcast(context: Context, action: String, id: String? = null): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(context, TaskReminderReceiver::class.java).apply {
            this.action = action
            if (id != null) data = taskUri(id)
        }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun taskUri(id: String): Uri = Uri.Builder().scheme("sahltasks").authority("task").appendPath(id).build()

    fun detailIntent(context: Context, id: String): Intent = Intent(context, TaskDetailActivity::class.java)
        .setData(taskUri(id)).putExtra(TaskDetailActivity.EXTRA_TASK_ID, id)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    internal fun detail(context: Context, id: String): PendingIntent =
        PendingIntent.getActivity(context, 0, detailIntent(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

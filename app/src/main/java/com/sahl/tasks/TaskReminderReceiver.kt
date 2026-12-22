package com.sahl.tasks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class TaskReminderReceiver : BroadcastReceiver() {
    companion object {
        const val HABIT_REMINDER = "com.sahl.tasks.HABIT_REMINDER"
        const val HABIT_CATCHUP_REMINDER = "com.sahl.tasks.HABIT_CATCHUP_REMINDER"
        const val HABIT_DONE = "com.sahl.tasks.HABIT_DONE"
        const val HABIT_DISMISSED = "com.sahl.tasks.HABIT_DISMISSED"
        const val EXTRA_EPOCH_DAY = "epoch_day"
        const val REMINDER = "com.sahl.tasks.REMINDER"
        const val BRIEFING = "com.sahl.tasks.BRIEFING"
        const val UNPIN = "com.sahl.tasks.UNPIN"
        const val PINNED_DISMISSED = "com.sahl.tasks.PINNED_DISMISSED"
        const val STATUS_BAR_DISMISSED = "com.sahl.tasks.STATUS_BAR_DISMISSED"
        const val HIDE_STATUS_BAR = "com.sahl.tasks.HIDE_STATUS_BAR"
        const val BOUNDARY = "com.sahl.tasks.DATE_BOUNDARY"
        const val COMPLETE = "com.sahl.tasks.COMPLETE"
        const val SNOOZE_15 = "com.sahl.tasks.SNOOZE_15"
        const val SNOOZE_60 = "com.sahl.tasks.SNOOZE_60"
        private val reschedule = setOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val id = intent.data?.lastPathSegment
        when (action) {
            COMPLETE, UNPIN, PINNED_DISMISSED, SNOOZE_15, SNOOZE_60, HABIT_REMINDER, HABIT_CATCHUP_REMINDER, HABIT_DONE -> if (id == null) return
            HABIT_DISMISSED, REMINDER, BOUNDARY, BRIEFING, STATUS_BAR_DISMISSED, HIDE_STATUS_BAR -> Unit
            else -> if (action !in reschedule) return
        }
        val result = goAsync()
        val repo = TaskRepo.get(context)
        repo.io({ db ->
            when (action) {
                HABIT_REMINDER -> TaskScheduler.postHabit(repo.app, db, requireNotNull(id))
                HABIT_CATCHUP_REMINDER -> TaskScheduler.postHabitCatchup(repo.app, db, requireNotNull(id))
                HABIT_DISMISSED -> {
                    TaskScheduler.refreshHabitDigest(repo.app, db, silent = true)
                    return@io
                }
                HABIT_DONE -> {
                    val habitId = requireNotNull(id)
                    val habit = db.habits().firstOrNull { it.id == habitId && !it.isArchived && it.deletedAt == 0L }
                    if (habit != null) {
                        val day = intent.getLongExtra(EXTRA_EPOCH_DAY, java.time.LocalDate.now().toEpochDay())
                        val old = db.habitLogs(habitId, day, day).firstOrNull()
                        val value = if (habit.goalType == HabitGoal.CHECK) 1 else maxOf(old?.value ?: 0, habit.targetCount.coerceAtLeast(1))
                        db.upsert(HabitLog(habitId, day, value, old?.note.orEmpty(), repo.stamp()))
                        SahlSound.playComplete(repo.app)
                    }
                    TaskScheduler.dismissHabit(repo.app, habitId)
                    TaskScheduler.dismissHabitCatchup(repo.app, habitId)
                }
                BRIEFING -> MorningBriefingScheduler.onAlarm(repo.app, db,
                    intent.getIntExtra(MorningBriefingScheduler.EXTRA_SLOT, 0),
                    intent.getIntExtra(MorningBriefingScheduler.EXTRA_TIME, MorningBriefingScheduler.time(repo.app)))
                UNPIN -> db.task(requireNotNull(id))?.takeIf { it.isPinnedNotification }?.let {
                    db.upsert(it.copy(isPinnedNotification = false, updatedAt = repo.stamp()))
                }
                PINNED_DISMISSED -> {
                    TaskScheduler.refresh(repo.app, db, updateWidgets = false, forcePinnedTaskId = requireNotNull(id))
                    return@io
                }
                STATUS_BAR_DISMISSED -> {
                    if (NotificationHelper.statusBarEnabled(repo.app)) {
                        val all = db.tasks()
                        val open = all.filter { !it.isCompleted && it.trashedAt == 0L }
                        val todayDate = java.time.LocalDate.now()
                        val startOfTodayMs = todayDate.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                        val completedToday = all.count { it.isCompleted && it.trashedAt == 0L && it.completedAt >= startOfTodayMs }
                        NotificationHelper.refreshStatusBar(repo.app, open, todayDate.toEpochDay(), force = true, completedToday = completedToday)
                    }
                    return@io
                }
                HIDE_STATUS_BAR -> {
                    NotificationHelper.setStatusBarEnabled(repo.app, false)
                    return@io
                }
                COMPLETE -> {
                    val taskId = requireNotNull(id)
                    db.setCompleted(taskId, true, System.currentTimeMillis(), repo.stamp())
                    SahlSound.playComplete(repo.app)
                    TaskScheduler.dismiss(repo.app, taskId)
                }
                SNOOZE_15, SNOOZE_60 -> TaskScheduler.snooze(repo.app, db, requireNotNull(id), if (action == SNOOZE_15) 15 else 60)
            }
            val isRolloverRefresh = action == BOUNDARY || action in reschedule
            repo.refreshSurfaces(
                db,
                alarmFired = action == REMINDER,
                forceStatusBar = isRolloverRefresh,
                silentRollover = isRolloverRefresh,
            )
        }, {
            try {
                if (action == COMPLETE || action == HABIT_DONE || action == UNPIN) FolderSyncManager.get(repo.app).scheduleExport()
            } finally {
                result?.finish()
            }
        }, {
            Log.w("SahlTasks", "Reminder action failed", it)
            result?.finish()
        })
    }
}

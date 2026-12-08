package com.sahl.tasks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class TaskReminderReceiver : BroadcastReceiver() {
    companion object {
        const val REMINDER = "com.sahl.tasks.REMINDER"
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
            COMPLETE, SNOOZE_15, SNOOZE_60 -> if (id == null) return
            REMINDER, BOUNDARY -> Unit
            else -> if (action !in reschedule) return
        }
        handle(context, action, id, goAsync())
    }

    internal fun handle(context: Context, action: String, id: String?, result: PendingResult?) {
        val repo = TaskRepo.get(context)
        repo.io({ db ->
            when (action) {
                COMPLETE -> {
                    val taskId = requireNotNull(id)
                    db.setCompleted(taskId, true, System.currentTimeMillis(), repo.stamp())
                    TaskScheduler.dismiss(repo.app, taskId)
                }
                SNOOZE_15, SNOOZE_60 -> TaskScheduler.snooze(repo.app, db, requireNotNull(id), if (action == SNOOZE_15) 15 else 60)
            }
            repo.refreshSurfaces(db, action == REMINDER)
        }, {
            try {
                if (action == COMPLETE) FolderSyncManager.get(repo.app).scheduleExport()
            } finally {
                result?.finish()
            }
        }, {
            Log.w("SahlTasks", "Reminder action failed", it)
            result?.finish()
        })
    }
}

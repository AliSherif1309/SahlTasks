package com.sahl.tasks

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.time.Instant
import java.time.ZoneId

internal object FocusTimer {
    const val PAUSE = "com.sahl.tasks.FOCUS_PAUSE"
    const val STOP = "com.sahl.tasks.FOCUS_STOP"
    const val EXPIRE = "com.sahl.tasks.FOCUS_EXPIRE"
    const val SESSION_ID = "focus_session_id"
    const val MINUTE_MS = 60_000L
    const val MAX_MINUTES = 180

    private const val ID = "id"
    private const val TASK = "task"
    private const val BREAK = "break"
    private const val STOPWATCH = "stopwatch"
    private const val DURATION = "duration"
    private const val LEFT = "left"
    private const val STARTED = "started"
    private const val WALL_START = "wall_start"
    private const val BOOT = "boot"
    private const val AWAKE = "awake"

    data class Clock(val elapsed: Long, val wall: Long, val boot: Int)

    data class Session(
        val id: String,
        val taskId: String?,
        val isBreak: Boolean,
        val duration: Long,
        val leftAtStart: Long,
        val started: Clock?,
        val isStopwatch: Boolean = false,
    ) {
        private fun delta(now: Clock): Long {
            val start = started ?: return 0L
            val raw = if (start.boot == now.boot && now.elapsed >= start.elapsed) {
                now.elapsed - start.elapsed
            } else now.wall - start.wall
            return raw.coerceAtLeast(0L)
        }

        fun elapsed(now: Clock): Long =
            if (isStopwatch) leftAtStart + delta(now)
            else (duration - remaining(now)).coerceAtLeast(0L)

        fun remaining(now: Clock): Long {
            if (isStopwatch) return Long.MAX_VALUE
            val start = started ?: return leftAtStart
            val d = if (start.boot == now.boot && now.elapsed >= start.elapsed) {
                now.elapsed - start.elapsed
            } else now.wall - start.wall
            return leftAtStart - d.coerceIn(0L, leftAtStart)
        }

        fun pause(now: Clock): Session =
            if (isStopwatch) copy(leftAtStart = elapsed(now), started = null)
            else copy(leftAtStart = remaining(now), started = null)

        fun resume(now: Clock): Session = copy(started = now)
        fun earnedMinutes(now: Clock): Int =
            if (isBreak) 0 else (elapsed(now) / MINUTE_MS).toInt()
    }

    fun clock(context: Context) = Clock(
        SystemClock.elapsedRealtime(), System.currentTimeMillis(),
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1),
    )

    private fun prefs(context: Context) = context.getSharedPreferences("focus_timer", Context.MODE_PRIVATE)

    fun keepAwake(context: Context): Boolean = prefs(context).getBoolean(AWAKE, false)
    fun setKeepAwake(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean(AWAKE, enabled).apply()

    fun current(context: Context): Session? = with(prefs(context)) {
        val id = getString(ID, null) ?: return null
        val started = getLong(STARTED, -1).takeIf { it >= 0 }?.let {
            Clock(it, getLong(WALL_START, 0), getInt(BOOT, -1))
        }
        Session(id, getString(TASK, null), getBoolean(BREAK, false), getLong(DURATION, 0),
            getLong(LEFT, 0), started, getBoolean(STOPWATCH, false))
    }

    private fun save(context: Context, session: Session) {
        check(prefs(context).edit().putString(ID, session.id).putString(TASK, session.taskId)
            .putBoolean(BREAK, session.isBreak).putBoolean(STOPWATCH, session.isStopwatch)
            .putLong(DURATION, session.duration).putLong(LEFT, session.leftAtStart)
            .putLong(STARTED, session.started?.elapsed ?: -1).putLong(WALL_START, session.started?.wall ?: 0)
            .putInt(BOOT, session.started?.boot ?: -1).commit())
    }

    // Activity and receiver calls run on the repository's serial executor.
    fun start(context: Context, db: TaskDb, minutes: Int, isBreak: Boolean, taskId: String?) {
        if (current(context) != null) return
        val duration = minutes.coerceIn(1, MAX_MINUTES) * MINUTE_MS
        val session = Session(Ids.uuid(), taskId.takeUnless { isBreak }, isBreak, duration, duration, clock(context), false)
        save(context, session)
        NotificationHelper.clearFocusCompletion(context)
        arm(context, db, session, duration)
    }

    fun startStopwatch(context: Context, db: TaskDb, taskId: String?) {
        if (current(context) != null) return
        val session = Session(Ids.uuid(), taskId, isBreak = false, duration = 0L, leftAtStart = 0L, started = clock(context), isStopwatch = true)
        save(context, session)
        NotificationHelper.clearFocusCompletion(context)
        arm(context, db, session, 0L)
    }

    fun pause(context: Context, db: TaskDb, id: String) {
        val session = current(context)?.takeIf { it.id == id && it.started != null } ?: return
        val now = clock(context)
        if (!session.isStopwatch && session.remaining(now) == 0L) {
            finish(context, db, session, now)
            return
        }
        save(context, session.pause(now))
        disarm(context, session.id)
    }

    fun resume(context: Context, db: TaskDb, id: String) {
        val session = current(context)?.takeIf { it.id == id && it.started == null } ?: return
        val resumed = session.resume(clock(context))
        save(context, resumed)
        arm(context, db, resumed, resumed.leftAtStart)
    }

    fun stop(context: Context, id: String) {
        val session = current(context)?.takeIf { it.id == id } ?: return
        clear(context, session)
    }

    fun complete(context: Context, db: TaskDb, id: String) {
        val session = current(context)?.takeIf { it.id == id } ?: return
        finish(context, db, session, clock(context))
    }

    /** Extends an active or paused countdown session by [extraMinutes] (capped at [MAX_MINUTES]). */
    fun extend(context: Context, db: TaskDb, id: String, extraMinutes: Int): Boolean {
        val session = current(context)?.takeIf { it.id == id && !it.isStopwatch } ?: return false
        if (extraMinutes <= 0) return false
        val maxMs = MAX_MINUTES * MINUTE_MS
        val addMs = minOf(extraMinutes * MINUTE_MS, (maxMs - session.duration).coerceAtLeast(0L))
        if (addMs <= 0L) return false
        val now = clock(context)
        val updated = if (session.started == null) {
            session.copy(duration = session.duration + addMs, leftAtStart = session.leftAtStart + addMs)
        } else {
            val rem = session.remaining(now) + addMs
            session.copy(duration = session.duration + addMs, leftAtStart = rem, started = now)
        }
        save(context, updated)
        if (updated.started != null) arm(context, db, updated, updated.leftAtStart)
        return true
    }

    fun reconcile(context: Context, db: TaskDb, id: String? = null) {
        val session = current(context)?.takeIf { id == null || it.id == id } ?: return
        val started = session.started ?: return
        val now = clock(context)
        if (!session.isStopwatch) {
            val remaining = session.remaining(now)
            if (remaining == 0L) {
                finish(context, db, session, now)
                return
            }
            val active = if (started.boot != now.boot || now.elapsed < started.elapsed) {
                session.pause(now).resume(now).also { save(context, it) }
            } else session
            arm(context, db, active, remaining)
        } else {
            val active = if (started.boot != now.boot || now.elapsed < started.elapsed) {
                session.pause(now).resume(now).also { save(context, it) }
            } else session
            arm(context, db, active, active.elapsed(now))
        }
    }

    private fun finish(context: Context, db: TaskDb, session: Session, now: Clock) {
        val minutes = session.earnedMinutes(now)
        if (minutes > 0) {
            val start = session.started
            val finishedAt = if (session.isStopwatch || start == null || session.remaining(now) > 0) now.wall
            else if (start.boot == now.boot && now.elapsed >= start.elapsed) now.wall - (now.elapsed - start.elapsed - session.leftAtStart)
            else start.wall + session.leftAtStart
            val day = Instant.ofEpochMilli(finishedAt).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
            db.recordFocus(FocusSessionLog(session.id, day, minutes), session.taskId)
        }
        clear(context, session)
        NotificationHelper.showFocusCompletion(context, session.isBreak)
    }

    private fun clear(context: Context, session: Session) {
        check(prefs(context).edit().remove(ID).commit())
        disarm(context, session.id)
    }

    internal fun action(context: Context, action: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(context, FocusReceiver::class.java)
            .setAction(action).putExtra(SESSION_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun disarm(context: Context, id: String) {
        context.getSystemService(AlarmManager::class.java).cancel(action(context, EXPIRE, id))
        NotificationHelper.clearOngoingFocus(context)
    }

    private fun arm(context: Context, db: TaskDb, session: Session, millis: Long) {
        if (!session.isStopwatch) {
            val manager = context.getSystemService(AlarmManager::class.java)
            val at = SystemClock.elapsedRealtime() + millis
            val pending = action(context, EXPIRE, session.id)
            if (TaskScheduler.canUseExact(manager)) {
                try {
                    manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
                } catch (_: SecurityException) {
                    manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
                }
            } else manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
        }
        NotificationHelper.showOngoingFocus(context, session, millis, session.taskId?.let { db.task(it)?.title })
    }
}

class FocusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val id = intent.getStringExtra(FocusTimer.SESSION_ID)
        val pending = goAsync()
        val repo = TaskRepo.get(context)
        repo.io({ db ->
            when (action) {
                FocusTimer.PAUSE -> if (id != null) FocusTimer.pause(repo.app, db, id)
                FocusTimer.STOP -> if (id != null) FocusTimer.stop(repo.app, id)
                FocusTimer.EXPIRE -> if (id != null) FocusTimer.reconcile(repo.app, db, id)
                Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> FocusTimer.reconcile(repo.app, db)
            }
        }, { pending?.finish() }, {
            Log.w("SahlTasks", "Focus timer action failed", it)
            pending?.finish()
        })
    }
}

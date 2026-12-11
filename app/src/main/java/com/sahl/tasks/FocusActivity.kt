package com.sahl.tasks

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat

class FocusActivity : SahlActivity() {
    companion object {
        const val EXTRA_TASK_ID = "focus_task_id"
        private const val NOTIFICATION_REQUEST = 213
        private const val MINUTES = "minutes"
        private const val PRESET = "preset"
    }

    private lateinit var repo: TaskRepo
    private lateinit var body: LinearLayout
    private lateinit var countdown: TextView
    private lateinit var dailyTotal: TextView
    private lateinit var digits: NumberFormat
    private val handler = Handler(Looper.getMainLooper())

    private data class Preset(val minutes: Int, val label: Int, val isBreak: Boolean = false)
    private val presets = listOf(
        Preset(25, R.string.focus_preset_focus), Preset(45, R.string.focus_preset_focus),
        Preset(5, R.string.focus_preset_short_break, true), Preset(15, R.string.focus_preset_long_break, true),
    )
    private var presetIndex = 0
    private var minutes = 25
    private var stopwatchMode = false
    private var selectedTaskId: String? = null
    private var tasks = emptyList<Task>()
    private var displayedSession: FocusTimer.Session? = null
    private var busy = false
    private var expiryRequested: String? = null
    private var displayedDay: Long? = null

    private val tick = object : Runnable {
        override fun run() {
            val session = FocusTimer.current(this@FocusActivity)
            if (session != displayedSession) {
                if (session == null) refreshTotals()
                render(session)
            }
            if (displayedDay != Fmt.today()) refreshTotals()
            updateClock(session)
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepo.get(this)
        digits = NumberFormat.getIntegerInstance(resources.configuration.locales[0]).apply {
            minimumIntegerDigits = 2
            isGroupingUsed = false
        }
        presetIndex = savedInstanceState?.getInt(PRESET, 0) ?: 0
        minutes = savedInstanceState?.getInt(MINUTES, 25) ?: 25
        stopwatchMode = savedInstanceState?.getBoolean("stopwatch_mode", false) ?: false
        selectedTaskId = if (savedInstanceState != null) savedInstanceState.getString(EXTRA_TASK_ID)
            else intent.getStringExtra(EXTRA_TASK_ID)

        val root = column().apply { setBackgroundColor(p.bg) }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(6))
        }
        bar.addView(SahlUi.iconButton(this, R.drawable.ic_back, getString(R.string.back), p) { finish() })
        bar.addView(SahlUi.label(this, getString(R.string.focus_title), p, 20f, bold = true),
            SahlUi.lp(start = dp(6)))
        root.addView(bar)
        body = column().apply { setPadding(dp(14), dp(6), dp(14), dp(24)) }
        root.addView(ScrollView(this).apply { addView(body) }, SahlUi.lp(MATCH_PARENT, 0, 1f))
        setRoot(root)
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_TASK_ID)?.let { selectedTaskId = it }
        render()
    }

    override fun onResume() {
        super.onResume()
        repo.io({ db -> FocusTimer.reconcile(repo.app, db) })
        refreshTotals()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(PRESET, presetIndex)
        outState.putInt(MINUTES, minutes)
        outState.putBoolean("stopwatch_mode", stopwatchMode)
        outState.putString(EXTRA_TASK_ID, selectedTaskId)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NOTIFICATION_REQUEST) repo.io({ FocusTimer.reconcile(repo.app, it) })
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun render(session: FocusTimer.Session? = FocusTimer.current(this)) {
        displayedSession = session
        body.removeAllViews()
        val timer = SahlUi.card(this, p)
        val isStopwatch = session?.isStopwatch ?: stopwatchMode
        val isBreak = !isStopwatch && (session?.isBreak ?: (presets.getOrNull(presetIndex)?.isBreak == true))
        val status = when {
            session == null && isStopwatch -> R.string.focus_mode_stopwatch
            session == null -> if (isBreak) R.string.focus_break else R.string.focus_title
            session.started == null -> R.string.focus_paused
            isBreak -> R.string.focus_break_running
            else -> R.string.focus_running
        }
        timer.addView(SahlUi.label(this, getString(status), p, 16f, bold = true))
        countdown = SahlUi.label(this, "", p, 52f, bold = true, color = p.green).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
        }
        timer.addView(countdown, SahlUi.lp(bottom = dp(8)))
        dailyTotal = SahlUi.label(this, getString(R.string.focus_daily_total, Fmt.number(this, total)), p, 14f, color = p.muted)
        timer.addView(dailyTotal)
        val linked = if (session != null) session.taskId else selectedTaskId
        tasks.firstOrNull { it.id == linked }?.let { task ->
            timer.addView(SahlUi.label(this, getString(R.string.focus_task_total, task.title, Fmt.number(this, task.focusMinutes)), p),
                SahlUi.lp(top = dp(6)))
        }
        body.addView(timer, SahlUi.lp(bottom = dp(12)))

        if (session == null) showSetup(isBreak) else showSessionControls(session)
        val awake = FocusTimer.keepAwake(this)
        body.addView(SahlUi.toggleRow(this, p, getString(R.string.focus_keep_awake), R.drawable.ic_sun, awake) {
            FocusTimer.setKeepAwake(this, !awake)
            render()
        }, SahlUi.lp(top = dp(8)))
        SahlUi.applyFont(body)
        updateClock(session)
    }

    private fun showSetup(isBreak: Boolean) {
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        modeRow.addView(SahlUi.chip(this, getString(R.string.focus_mode_pomo), R.drawable.ic_focus_timer, p, selected = !stopwatchMode) {
            if (stopwatchMode) { stopwatchMode = false; render() }
        }, SahlUi.lp(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, end = dp(8)))
        modeRow.addView(SahlUi.chip(this, getString(R.string.focus_mode_stopwatch), R.drawable.ic_time, p, selected = stopwatchMode) {
            if (!stopwatchMode) { stopwatchMode = true; render() }
        })
        body.addView(modeRow, SahlUi.lp(bottom = dp(10)))

        val setup = SahlUi.card(this, p, padDp = 8)
        if (!stopwatchMode) {
            presets.forEachIndexed { index, preset ->
                setup.addView(SahlUi.sheetRow(this, p, getString(preset.label, Fmt.number(this, preset.minutes)),
                    R.drawable.ic_focus_timer, selected = presetIndex == index) {
                    presetIndex = index
                    minutes = preset.minutes
                    render()
                })
            }
            val stepper = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            stepper.addView(SahlUi.iconButton(this, R.drawable.ic_focus_minus, getString(R.string.focus_fewer_minutes), p) {
                adjustMinutes(-1)
            })
            stepper.addView(SahlUi.label(this, getString(R.string.focus_custom_minutes, Fmt.number(this, minutes)), p)
                .apply { gravity = Gravity.CENTER }, SahlUi.lp(0, weight = 1f))
            stepper.addView(SahlUi.iconButton(this, R.drawable.ic_add, getString(R.string.focus_more_minutes), p) {
                adjustMinutes(1)
            })
            setup.addView(stepper)
        }
        if (stopwatchMode || !isBreak) {
            val title = tasks.firstOrNull { it.id == selectedTaskId }?.title ?: getString(R.string.none)
            setup.addView(SahlUi.sheetRow(this, p, getString(R.string.focus_link_task), R.drawable.ic_list, trailing = title) { pickTask() })
        }
        body.addView(setup, SahlUi.lp(bottom = dp(8)))
        val startLabel = when {
            stopwatchMode -> R.string.focus_start_stopwatch
            isBreak -> R.string.focus_start_break
            else -> R.string.start_focus
        }
        addControl(body, startLabel, primary = true) {
            val duration = minutes
            val taskId = selectedTaskId
            val sw = stopwatchMode
            runCommand { db ->
                if (sw) FocusTimer.startStopwatch(repo.app, db, taskId)
                else FocusTimer.start(repo.app, db, duration, isBreak, taskId)
            }
            NotificationHelper.requestPermission(this, NOTIFICATION_REQUEST)
        }
    }

    private fun adjustMinutes(step: Int) {
        minutes = (minutes + step).coerceIn(1, FocusTimer.MAX_MINUTES)
        presetIndex = -1
        render()
    }

    private fun pickTask() {
        val options = buildList {
            add(SahlUi.Option(getString(R.string.none), R.drawable.ic_close, selectedTaskId == null) {
                selectedTaskId = null
                render()
            })
            tasks.filter { !it.isCompleted || it.id == selectedTaskId }.forEach { task ->
                add(SahlUi.Option(task.title, R.drawable.ic_list, selectedTaskId == task.id) {
                    selectedTaskId = task.id
                    render()
                })
            }
        }
        SahlUi.optionsSheet(this, getString(R.string.focus_link_task), options)
    }

    private fun showSessionControls(session: FocusTimer.Session) {
        val paused = session.started == null
        addControl(body, if (paused) R.string.focus_resume else R.string.focus_pause, primary = true) {
            runCommand { db ->
                if (paused) FocusTimer.resume(repo.app, db, session.id) else FocusTimer.pause(repo.app, db, session.id)
            }
        }
        addControl(body, R.string.focus_complete) {
            runCommand { db -> FocusTimer.complete(repo.app, db, session.id) }
        }
        addControl(body, R.string.focus_reset) {
            if (!session.isStopwatch) {
                minutes = (session.duration / FocusTimer.MINUTE_MS).toInt()
                presetIndex = presets.indexOfFirst { it.minutes == minutes && it.isBreak == session.isBreak }
            }
            selectedTaskId = session.taskId
            runCommand { FocusTimer.stop(repo.app, session.id) }
        }
    }

    private fun addControl(target: LinearLayout, text: Int, primary: Boolean = false, action: () -> Unit) {
        target.addView(SahlUi.pillButton(this, getString(text), primary, p, onClick = action).apply {
            isEnabled = !busy
        }, SahlUi.lp(top = dp(6)))
    }

    private var total = 0

    private fun refreshTotals() {
        val day = Fmt.today()
        displayedDay = day
        repo.io({ db -> db.focusMinutes(day) to db.tasks().filter { it.trashedAt == 0L } }, { (today, updatedTasks) ->
            if (isDestroyed || displayedDay != day) return@io
            total = today
            if (tasks != updatedTasks) {
                tasks = updatedTasks
                render()
            } else dailyTotal.text = getString(R.string.focus_daily_total, Fmt.number(this, total))
        })
    }

    private fun runCommand(command: (TaskDb) -> Unit) {
        if (busy) return
        busy = true
        render()
        repo.io(command, {
            busy = false
            if (!isDestroyed) {
                render()
                refreshTotals()
            }
        }, {
            busy = false
            if (!isDestroyed) {
                render()
                Toast.makeText(this, R.string.focus_error, Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun updateClock(session: FocusTimer.Session?) {
        val clock = FocusTimer.clock(this)
        val seconds = when {
            session != null && session.isStopwatch -> session.elapsed(clock) / 1000
            session != null -> (session.remaining(clock) + 999) / 1000
            stopwatchMode -> 0L
            else -> minutes * 60L
        }
        val clockText = getString(R.string.focus_clock, digits.format(seconds / 60), digits.format(seconds % 60))
        if (countdown.text != clockText) countdown.text = clockText
        if (session != null && !session.isStopwatch && session.started != null &&
            session.remaining(clock) == 0L && expiryRequested != session.id) {
            expiryRequested = session.id
            repo.io({ FocusTimer.reconcile(repo.app, it, session.id) }, failed = { expiryRequested = null })
        }
        val awake = session != null && !session.isBreak && session.started != null &&
            (session.isStopwatch || session.remaining(clock) > 0) && FocusTimer.keepAwake(this)
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val keepingAwake = window.attributes.flags and flag != 0
        if (awake != keepingAwake) window.setFlags(if (awake) flag else 0, flag)
    }
}

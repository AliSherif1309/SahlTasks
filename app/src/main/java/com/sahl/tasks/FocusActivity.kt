package com.sahl.tasks

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat
import kotlin.math.cos
import kotlin.math.sin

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
    private lateinit var ringView: FocusRingView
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
    private var linkedChecklist = emptyList<ChecklistItem>()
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
        val timer = SahlUi.card(this, p).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val isStopwatch = session?.isStopwatch ?: stopwatchMode
        val isBreak = !isStopwatch && (session?.isBreak ?: (presets.getOrNull(presetIndex)?.isBreak == true))
        val status = when {
            session == null && isStopwatch -> R.string.focus_mode_stopwatch
            session == null -> if (isBreak) R.string.focus_break else R.string.focus_title
            session.started == null -> R.string.focus_paused
            isBreak -> R.string.focus_break_running
            else -> R.string.focus_running
        }
        timer.addView(SahlUi.label(this, getString(status), p, 15.5f, bold = true, color = if (isBreak) p.gold else p.ink).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, SahlUi.lp(bottom = dp(6)))

        val ringWrap = FrameLayout(this)
        ringView = FocusRingView(this, p, if (isBreak) p.gold else p.green).apply {
            tag = "focus_progress_ring"
        }
        ringWrap.addView(ringView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        countdown = SahlUi.label(this, "", p, 44f, bold = true, color = if (isBreak) p.gold else p.green).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
        }
        ringWrap.addView(countdown, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        timer.addView(ringWrap, LinearLayout.LayoutParams(dp(204), dp(204)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(4)
            bottomMargin = dp(10)
        })

        dailyTotal = SahlUi.label(this, getString(R.string.focus_daily_total, Fmt.number(this, total)), p, 13.5f, color = p.muted).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        timer.addView(dailyTotal)
        val linked = if (session != null) session.taskId else selectedTaskId
        val linkedTask = tasks.firstOrNull { it.id == linked }
        linkedTask?.let { task ->
            timer.addView(SahlUi.label(this, getString(R.string.focus_task_total, task.title, Fmt.number(this, task.focusMinutes)), p, 14f, bold = true).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            }, SahlUi.lp(top = dp(6)))
            if (!task.isCompleted) {
                timer.addView(SahlUi.chip(this, getString(R.string.focus_mark_task_done), R.drawable.ic_check, p, selected = true, tint = p.green) {
                    SahlSound.playComplete(this)
                    SahlUi.haptic(timer, confirm = true)
                    repo.setCompleted(task, true) {
                        if (!isDestroyed) {
                            Toast.makeText(this, R.string.focus_task_completed_msg, Toast.LENGTH_SHORT).show()
                            refreshTotals()
                        }
                    }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(8)
                })
            }
        }
        body.addView(timer, SahlUi.lp(bottom = dp(12)))

        if (session == null) showSetup(isBreak) else showSessionControls(session)

        // Live checklist of the linked task right inside Focus mode
        if (linkedTask != null && linkedChecklist.isNotEmpty()) {
            val checkCard = SahlUi.card(this, p, padDp = 12)
            val doneSteps = linkedChecklist.count { it.isDone }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(SahlUi.label(this, getString(R.string.focus_checklist_title), p, 14.5f, bold = true), SahlUi.lp(0, WRAP_CONTENT, 1f))
            head.addView(SahlUi.label(this, getString(R.string.checklist_progress_fmt, doneSteps, linkedChecklist.size), p, 12.5f, bold = true, color = p.green))
            checkCard.addView(head, SahlUi.lp(bottom = dp(6)))
            linkedChecklist.forEach { item ->
                val stepRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                    background = SahlUi.ripple(null, p.green, dp(10))
                    isClickable = true; isFocusable = true
                    setOnClickListener {
                        SahlUi.haptic(it, confirm = !item.isDone)
                        val updated = item.copy(isDone = !item.isDone, updatedAt = repo.stamp())
                        linkedChecklist = linkedChecklist.map { old -> if (old.id == item.id) updated else old }
                        repo.saveItem(updated) { if (!isDestroyed) render() }
                        render()
                    }
                }
                val dot = FrameLayout(this).apply {
                    background = if (item.isDone) SahlUi.oval(p.green) else SahlUi.oval(Color.TRANSPARENT, dp(2), p.muted)
                    if (item.isDone) addView(SahlUi.icon(this@FocusActivity, R.drawable.ic_check, Color.WHITE, 12),
                        FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER))
                }
                stepRow.addView(dot, SahlUi.lp(dp(18), dp(18), end = dp(10)))
                stepRow.addView(SahlUi.label(this, item.text, p, 13.5f, color = if (item.isDone) p.muted else p.ink).apply {
                    if (item.isDone) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                }, SahlUi.lp(0, WRAP_CONTENT, 1f))
                checkCard.addView(stepRow, SahlUi.lp())
            }
            body.addView(checkCard, SahlUi.lp(top = dp(10)))
        }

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
            SahlUi.haptic(body, confirm = true)
            runCommand { db ->
                if (sw) FocusTimer.startStopwatch(repo.app, db, taskId)
                else FocusTimer.start(repo.app, db, duration, isBreak, taskId)
            }
            NotificationHelper.requestPermission(this, NOTIFICATION_REQUEST)
        }
        if (!isBreak && !stopwatchMode) {
            addControl(body, R.string.focus_take_break) {
                runCommand { db -> FocusTimer.start(repo.app, db, 5, true, null) }
                NotificationHelper.requestPermission(this, NOTIFICATION_REQUEST)
            }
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
                refreshTotals()
                render()
            })
            tasks.filter { !it.isCompleted || it.id == selectedTaskId }.forEach { task ->
                add(SahlUi.Option(task.title, R.drawable.ic_list, selectedTaskId == task.id) {
                    selectedTaskId = task.id
                    refreshTotals()
                    render()
                })
            }
        }
        SahlUi.optionsSheet(this, getString(R.string.focus_link_task), options)
    }

    private fun showSessionControls(session: FocusTimer.Session) {
        val paused = session.started == null
        addControl(body, if (paused) R.string.focus_resume else R.string.focus_pause, primary = true) {
            SahlUi.haptic(body)
            runCommand { db ->
                if (paused) FocusTimer.resume(repo.app, db, session.id) else FocusTimer.pause(repo.app, db, session.id)
            }
        }
        if (!session.isStopwatch) {
            addControl(body, R.string.focus_extend_5) {
                SahlUi.haptic(body)
                runCommand { db ->
                    if (FocusTimer.extend(repo.app, db, session.id, 5)) {
                        runOnUiThread {
                            if (!isDestroyed) Toast.makeText(this, R.string.focus_extended_msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        addControl(body, R.string.focus_complete) {
            SahlSound.playComplete(this)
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
        val linkedId = FocusTimer.current(this)?.taskId ?: selectedTaskId
        repo.io({ db ->
            Triple(
                db.focusMinutes(day),
                db.tasks().filter { it.trashedAt == 0L },
                linkedId?.let { db.checklist(it) }.orEmpty(),
            )
        }, { (today, updatedTasks, updatedChecklist) ->
            if (isDestroyed || displayedDay != day) return@io
            total = today
            if (tasks != updatedTasks || linkedChecklist != updatedChecklist) {
                tasks = updatedTasks
                linkedChecklist = updatedChecklist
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
        val ringFraction = when {
            session == null -> if (stopwatchMode) 0f else 1f
            session.isStopwatch -> ((session.elapsed(clock) / 1000L) % 60L) / 60f
            session.duration > 0L -> (session.remaining(clock).toFloat() / session.duration.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
        ringView.progress = ringFraction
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

    /** Custom Emerald & Gold circular progress ring for Focus mode. */
    private class FocusRingView(
        ctx: Context,
        p: SahlUi.Palette,
        private val accent: Int,
    ) : View(ctx) {
        private val stroke = SahlUi.dp(ctx, 10).toFloat()
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = p.ring
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            color = accent
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = SahlUi.GOLD
        }
        private val bounds = RectF()
        var progress: Float = 1f
            set(value) {
                val clamped = value.coerceIn(0f, 1f)
                if (field != clamped) {
                    field = clamped
                    invalidate()
                }
            }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = stroke
            val size = minOf(width, height).toFloat()
            val left = (width - size) / 2f + pad
            val top = (height - size) / 2f + pad
            val right = left + size - pad * 2f
            val bottom = top + size - pad * 2f
            bounds.set(left, top, right, bottom)
            canvas.drawOval(bounds, trackPaint)
            val sweep = 360f * progress
            if (sweep > 0.5f) {
                canvas.drawArc(bounds, -90f, sweep, false, arcPaint)
                val rad = Math.toRadians((-90f + sweep).toDouble())
                val cx = bounds.centerX() + (bounds.width() / 2f) * cos(rad).toFloat()
                val cy = bounds.centerY() + (bounds.height() / 2f) * sin(rad).toFloat()
                canvas.drawCircle(cx, cy, stroke * 0.42f, dotPaint)
            }
        }
    }
}

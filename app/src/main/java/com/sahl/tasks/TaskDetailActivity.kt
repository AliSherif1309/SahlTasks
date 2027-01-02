package com.sahl.tasks

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.ZoneId

/**
 * Full task editor and unlimited checklist screen: title, multiline notes, list/due-date/time
 * selectors, priority pills (None/Low/Medium/High), tags, and an unlimited checklist with fast
 * inline Enter-to-add (keeps keyboard open), check/uncheck, inline edit, up/down reorder, delete,
 * and a live `done / total` progress bar.
 */
class TaskDetailActivity : SahlActivity() {
    companion object {
        const val EXTRA_TASK_ID = "task_id"
        private const val K_TITLE = "title"
        private const val K_NOTES = "notes"
        private const val K_TAGS = "tags"
        private const val K_NEW_ITEM = "new_item"
        private const val K_PENDING_CAMERA = "pending_camera_path"
        private const val REQ_PICK_IMAGE = 701
        private const val REQ_TAKE_PHOTO = 702
        private const val REQ_VIEW_IMAGES = 703
    }

    private lateinit var repo: TaskRepo
    private var taskId: String = ""
    private var task: Task? = null
    private var lists: List<TaskList> = emptyList()
    private var allSuggestedTags: List<String> = emptyList()
    private var prayerEntries: List<AdhanUnionBridge.Prayer> = emptyList()
    private var items: MutableList<ChecklistItem> = mutableListOf()
    private var dirty = false
    private var restoringState: Bundle? = null

    private lateinit var completeBtn: ImageView
    private lateinit var titleField: EditText
    private lateinit var notesField: EditText
    private lateinit var tagsField: EditText
    private lateinit var tagSuggestionsRow: LinearLayout
    private lateinit var quickActionsRow: LinearLayout
    private lateinit var metaChipsRow: LinearLayout
    private lateinit var prayerConflictRow: LinearLayout
    private lateinit var reminderCard: LinearLayout
    private lateinit var attachmentsCard: LinearLayout
    private lateinit var priorityRow: LinearLayout
    private var pendingCameraPath: String? = null
    private val pendingImportedImages = mutableListOf<String>()
    private lateinit var progressCount: TextView
    private lateinit var checklistMoreBtn: ImageView
    private lateinit var progressBar: SahlUi.ProgressBarView
    private lateinit var checklistContainer: LinearLayout
    private lateinit var addItemField: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepo.get(this)
        taskId = intent?.getStringExtra(EXTRA_TASK_ID) ?: ""
        restoringState = savedInstanceState
        pendingCameraPath = savedInstanceState?.getString(K_PENDING_CAMERA)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
        }

        // ---- Top bar ----
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(6))
        }
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_back, getString(R.string.back), p) { flushAndFinish() })
        topBar.addView(SahlUi.label(this, getString(R.string.task_detail_title), p, 19f, bold = true),
            SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(6)))
        completeBtn = SahlUi.iconButton(this, R.drawable.ic_check, getString(R.string.mark_complete), p, p.green) { toggleComplete() }
        topBar.addView(completeBtn)
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_delete, getString(R.string.move_to_trash), p, p.red) { trashAndFinish() })
        root.addView(topBar, SahlUi.lp())

        // ---- Scrollable body ----
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(28))
        }

        // Core card: title + notes
        val mainCard = SahlUi.card(this, p)
        titleField = SahlUi.wrappingField(this, getString(R.string.task_title_hint), p, maxLines = 6).apply {
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.TOP or Gravity.START
            background = null
            setPadding(dp(4), dp(4), dp(4), dp(8))
            addTextChangedListener(dirtyWatcher)
        }
        mainCard.addView(titleField, SahlUi.lp())
        mainCard.addView(View(this).apply { setBackgroundColor(p.ring) }, SahlUi.lp(MATCH_PARENT, dp(1), bottom = dp(8)))
        notesField = SahlUi.field(this, getString(R.string.task_notes_hint), p, multiline = true).apply {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            background = null
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addTextChangedListener(dirtyWatcher)
        }
        mainCard.addView(notesField, SahlUi.lp())
        body.addView(mainCard, SahlUi.lp(bottom = dp(12)))

        // Meta card: list, due date, due time, priority pills, tags
        val metaCard = SahlUi.card(this, p)
        metaChipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        metaCard.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(metaChipsRow) },
            SahlUi.lp(bottom = dp(6)))
        prayerConflictRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        metaCard.addView(prayerConflictRow, SahlUi.lp(bottom = dp(6)))

        metaCard.addView(SahlUi.label(this, getString(R.string.choose_priority), p, 13f, bold = true, color = p.muted),
            SahlUi.lp(bottom = dp(6)))
        priorityRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        metaCard.addView(priorityRow, SahlUi.lp(bottom = dp(12)))

        metaCard.addView(SahlUi.label(this, getString(R.string.tags_label), p, 13f, bold = true, color = p.muted),
            SahlUi.lp(bottom = dp(6)))
        tagsField = SahlUi.field(this, getString(R.string.tags_hint), p).apply {
            addTextChangedListener(dirtyWatcher)
        }
        metaCard.addView(tagsField, SahlUi.lp())
        tagSuggestionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tagSuggestionsRow)
        }, SahlUi.lp(top = dp(8)))
        body.addView(metaCard, SahlUi.lp(bottom = dp(12)))

        // Compact quick-actions strip (Focus, Pin, Duplicate, Share, Template)
        val actionsCard = SahlUi.card(this, p, padDp = 10)
        quickActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionsCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(quickActionsRow)
        }, SahlUi.lp())
        body.addView(actionsCard, SahlUi.lp(bottom = dp(12)))

        reminderCard = SahlUi.card(this, p)
        body.addView(reminderCard, SahlUi.lp(bottom = dp(12)))

        attachmentsCard = SahlUi.card(this, p)
        body.addView(attachmentsCard, SahlUi.lp(bottom = dp(12)))

        // Unlimited Checklist card
        val checkCard = SahlUi.card(this, p)
        val checkHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        checkHeader.addView(SahlUi.icon(this, R.drawable.ic_done_all, p.green, 20), SahlUi.lp(dp(20), dp(20), end = dp(8)))
        checkHeader.addView(SahlUi.label(this, getString(R.string.checklist_section), p, 16f, bold = true), SahlUi.lp(0, WRAP_CONTENT, 1f))
        progressCount = SahlUi.label(this, "0 / 0", p, 13f, bold = true, color = p.green)
        checkHeader.addView(progressCount, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(4)))
        checklistMoreBtn = SahlUi.iconButton(this, R.drawable.ic_more, getString(R.string.more), p, p.muted) {
            showChecklistMenu()
        }.apply {
            layoutParams = SahlUi.lp(dp(36), dp(36))
            visibility = View.GONE
        }
        checkHeader.addView(checklistMoreBtn)
        checkCard.addView(checkHeader, SahlUi.lp(bottom = dp(8)))

        progressBar = SahlUi.ProgressBarView(this, p)
        checkCard.addView(progressBar, SahlUi.lp(MATCH_PARENT, dp(7), bottom = dp(12)))

        checklistContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        checkCard.addView(checklistContainer, SahlUi.lp())

        // Fast inline add row (Enter adds next item without dismissing keyboard)
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        addItemField = SahlUi.field(this, getString(R.string.checklist_add_hint), p).apply {
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setText(savedInstanceState?.getString(K_NEW_ITEM, "") ?: "")
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val value = s?.toString().orEmpty()
                    if ('\n' in value && value.trim().lines().count { it.isNotBlank() } >= 2) {
                        addChecklistItem(keepFocus = true)
                    }
                }
            })
            setOnEditorActionListener { _, actionId, event ->
                val isEnter = actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (isEnter) {
                    addChecklistItem(keepFocus = true)
                    true
                } else false
            }
        }
        addRow.addView(addItemField, SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(8)))
        val addItemBtn = FrameLayout(this).apply {
            background = SahlUi.ripple(SahlUi.oval(p.primaryFill), Color.WHITE, dp(21))
            isClickable = true; isFocusable = true
            contentDescription = getString(R.string.checklist_add)
            setOnClickListener { addChecklistItem(keepFocus = true) }
            addView(SahlUi.icon(this@TaskDetailActivity, R.drawable.ic_add, Color.WHITE, 22),
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
        addRow.addView(addItemBtn, SahlUi.lp(dp(42), dp(42)))
        checkCard.addView(addRow, SahlUi.lp())
        body.addView(checkCard, SahlUi.lp())

        scroll.addView(body)
        root.addView(scroll, SahlUi.lp(MATCH_PARENT, 0, 1f))
        setRoot(root)

        loadTask()
        repo.io({ AdhanUnionBridge.query(applicationContext) }, { entries ->
            if (!isDestroyed && !isFinishing) {
                prayerEntries = entries
                renderMetaChips()
            }
        })
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val current = task ?: return
        if (!hasFocus) return
        repo.io({ it.task(current.id) }, { stored ->
            if (isDestroyed || stored == null || task !== current) return@io
            if (current.isPinnedNotification != stored.isPinnedNotification || current.isCompleted != stored.isCompleted) {
                task = current.copy(isPinnedNotification = stored.isPinnedNotification, isCompleted = stored.isCompleted)
                renderHeader()
                renderReminders()
            }
        })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NotificationHelper.PERMISSION_REQUEST) TaskScheduler.requestRefresh(this)
    }

    override fun onPause() {
        super.onPause()
        flushTask()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(K_TITLE, titleField.text?.toString() ?: "")
        out.putString(K_NOTES, notesField.text?.toString() ?: "")
        out.putString(K_TAGS, tagsField.text?.toString() ?: "")
        out.putString(K_NEW_ITEM, addItemField.text?.toString() ?: "")
        pendingCameraPath?.let { out.putString(K_PENDING_CAMERA, it) }
    }

    private val dirtyWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { dirty = true }
    }

    // ------------------------------------------------------------------ data

    private data class DetailLoaded(
        val task: Task?,
        val lists: List<TaskList>,
        val checklist: List<ChecklistItem>,
        val suggestedTags: List<String>,
    )

    private fun loadTask() {
        if (taskId.isBlank()) { finish(); return }
        repo.io({ db ->
            DetailLoaded(
                task = db.task(taskId),
                lists = db.lists(),
                checklist = db.checklist(taskId),
                suggestedTags = TaskRules.allTags(db.tasks()).map { it.first }.take(12),
            )
        }, { loadedData ->
            val loaded = loadedData.task
            if (loaded == null) { finish(); return@io }
            task = loaded
            lists = loadedData.lists
            items = loadedData.checklist.toMutableList()
            allSuggestedTags = loadedData.suggestedTags

            val saved = restoringState
            restoringState = null
            if (pendingCameraPath == null) {
                pendingCameraPath = saved?.getString(K_PENDING_CAMERA)
            }
            if (pendingImportedImages.isNotEmpty()) {
                val merged = ImageNames.sanitize(loaded.imagePaths + pendingImportedImages)
                pendingImportedImages.clear()
                val updated = loaded.copy(imagePaths = merged)
                task = updated
                repo.saveTask(updated)
            }
            titleField.setText(saved?.getString(K_TITLE) ?: loaded.title)
            notesField.setText(saved?.getString(K_NOTES) ?: loaded.notes)
            tagsField.setText(saved?.getString(K_TAGS) ?: loaded.tags.joinToString(", "))
            dirty = saved != null

            renderHeader()
            renderMetaChips()
            renderPriorityPills()
            renderTagSuggestions()
            renderQuickActions()
            renderReminders()
            renderAttachments()
            renderChecklist()
        })
    }

    private fun flushTask(done: () -> Unit = {}) {
        saveFocusedChecklistEdit()
        val current = task ?: return done()
        if (!dirty) return done()
        val newTitle = titleField.text?.toString()?.trim().orEmpty().ifEmpty { current.title }
        val newNotes = notesField.text?.toString() ?: ""
        val newTags = Tags.join((tagsField.text?.toString() ?: "").split(','))
        val updated = current.copy(title = newTitle, notes = newNotes, tagsCsv = newTags)
        task = updated
        dirty = false
        repo.saveTask(updated, done)
    }

    private fun saveAsTemplate() {
        val id = task?.id ?: return
        flushTask {
            repo.io({ it.createTemplate(id, repo.stamp()) }, { template ->
                if (template != null && !isFinishing && !isDestroyed) {
                    android.widget.Toast.makeText(this, R.string.template_saved, android.widget.Toast.LENGTH_SHORT).show()
                }
            })
        }
    }

    private fun flushAndFinish() = flushTask { finish() }

    private fun toggleComplete() {
        val t = task ?: return
        val next = !t.isCompleted
        if (next) SahlSound.playComplete(this)
        completeBtn.isEnabled = false
        flushTask {
            repo.setCompleted(t, next) {
                if (isDestroyed) return@setCompleted
                completeBtn.isEnabled = true
                task = task?.copy(isCompleted = next, isPinnedNotification = false)
                renderHeader()
                renderReminders()
            }
        }
    }

    private fun trashAndFinish() {
        val t = task ?: return
        dirty = false
        repo.trashTask(t.id) { finish() }
    }

    // ------------------------------------------------------------------ rendering

    private fun renderHeader() {
        val t = task ?: return
        completeBtn.imageTintList = android.content.res.ColorStateList.valueOf(if (t.isCompleted) p.gold else p.green)
        completeBtn.contentDescription = getString(if (t.isCompleted) R.string.mark_active else R.string.mark_complete)
        renderQuickActions()
    }

    private fun renderQuickActions() {
        val current = task ?: return
        quickActionsRow.removeAllViews()
        fun addAction(label: String, iconRes: Int, selected: Boolean = false, tint: Int? = null, onClick: () -> Unit) {
            quickActionsRow.addView(
                SahlUi.chip(this, label, iconRes, p, selected = selected, tint = tint, onClick = onClick),
                SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)),
            )
        }
        addAction(getString(R.string.start_focus), R.drawable.ic_focus_timer, tint = p.green) {
            val id = task?.id ?: return@addAction
            flushTask {
                if (!isFinishing && !isDestroyed) startActivity(
                    Intent(this, FocusActivity::class.java).putExtra(FocusActivity.EXTRA_TASK_ID, id),
                )
            }
        }
        if (!current.isCompleted && current.trashedAt == 0L) {
            addAction(
                getString(if (current.isPinnedToTop) R.string.unpin_from_top else R.string.pin_to_top),
                R.drawable.ic_pin,
                selected = current.isPinnedToTop,
                tint = p.gold,
            ) {
                val next = !current.isPinnedToTop
                task = current.copy(isPinnedToTop = next)
                repo.setPinnedToTop(current.id, next) { if (!isDestroyed) renderQuickActions() }
            }
        }
        addAction(getString(R.string.duplicate_task), R.drawable.ic_list) {
            val id = task?.id ?: return@addAction
            flushTask {
                repo.duplicateTask(id, getString(R.string.duplicate_suffix)) { created ->
                    if (created != null && !isFinishing && !isDestroyed) {
                        Toast.makeText(this, R.string.task_duplicated_msg, Toast.LENGTH_SHORT).show()
                        startActivity(Intent(this, TaskDetailActivity::class.java).putExtra(EXTRA_TASK_ID, created.id))
                        finish()
                    }
                }
            }
        }
        addAction(getString(R.string.share_task), R.drawable.ic_send) { shareCurrentTask() }
        addAction(getString(R.string.save_as_template), R.drawable.ic_template, tint = p.gold) { saveAsTemplate() }
        SahlUi.applyFont(quickActionsRow)
    }

    private fun shareCurrentTask() {
        flushTask {
            val current = task ?: return@flushTask
            val dueLbl = current.dueDateEpochDay?.let { day ->
                Fmt.date(this, day) + (current.dueTimeMin?.let { " " + Fmt.time(this, it) } ?: "")
            }
            val text = TaskPowerFeatures.formatTaskForShare(current, items, dueLbl)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, current.title)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(send, getString(R.string.share_task)))
        }
    }

    private fun renderTagSuggestions() {
        tagSuggestionsRow.removeAllViews()
        if (allSuggestedTags.isEmpty()) return
        val activeTags = Tags.split(tagsField.text?.toString().orEmpty()).map { it.lowercase() }.toSet()
        allSuggestedTags.forEach { tag ->
            val selected = tag.lowercase() in activeTags
            tagSuggestionsRow.addView(SahlUi.chip(this, "#$tag", 0, p, selected = selected) {
                val currentTags = Tags.split(tagsField.text?.toString().orEmpty()).toMutableList()
                val existingIdx = currentTags.indexOfFirst { it.equals(tag, ignoreCase = true) }
                if (existingIdx >= 0) currentTags.removeAt(existingIdx) else currentTags.add(tag)
                tagsField.setText(currentTags.joinToString(", "))
                dirty = true
                renderTagSuggestions()
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(6)))
        }
        SahlUi.applyFont(tagSuggestionsRow)
    }

    private fun renderMetaChips() {
        val t = task ?: return
        metaChipsRow.removeAllViews()

        val listObj = lists.firstOrNull { it.id == t.listId }
        val listLabel = listObj?.name ?: getString(R.string.view_inbox)
        val listTint = listObj?.let { SahlUi.parseColor(it.colorHex, p.green) }
        metaChipsRow.addView(SahlUi.chip(this, listLabel, R.drawable.ic_inbox, p, listObj != null, listTint) { pickList() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))

        val dueLabel = t.dueDateEpochDay?.let { Fmt.date(this, it) } ?: getString(R.string.no_date)
        metaChipsRow.addView(SahlUi.chip(this, dueLabel, R.drawable.ic_calendar, p, t.dueDateEpochDay != null) { pickDate() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))

        val timeLabel = t.dueTimeMin?.let { Fmt.time(this, it) } ?: getString(R.string.no_time)
        metaChipsRow.addView(SahlUi.chip(this, timeLabel, R.drawable.ic_time, p, t.dueTimeMin != null) { pickTime() })
        TaskSchedulePicker.addChips(this, metaChipsRow, t, showReminder = false) { updated ->
            task = updated
            dirty = true
            flushTask()
            renderMetaChips()
        }
        SahlUi.applyFont(metaChipsRow)
        TaskSchedulePicker.renderConflictGuard(this, prayerConflictRow, t, prayerEntries) { updated ->
            task = updated
            dirty = true
            flushTask()
            renderMetaChips()
            renderReminders()
        }
    }

    private fun renderReminders() {
        val current = task ?: return
        reminderCard.removeAllViews()
        val choices = current.reminderChoices()
        reminderCard.addView(SahlUi.label(this, getString(R.string.reminders_title), p, 16f, bold = true),
            SahlUi.lp(bottom = dp(8)))
        choices.forEach { reminder ->
            val label = when (reminder) {
                is TaskReminder.BeforeDue -> reminderLabel(reminder.minutes)
                is TaskReminder.Exact -> Fmt.dateTime(this, reminder.at)
            }
            val chip = SahlUi.chip(this, label, R.drawable.ic_close, p, selected = true) {
                val latest = task ?: return@chip
                saveReminderSettings(latest.withReminderChoices(latest.reminderChoices() - reminder))
            }.apply { contentDescription = getString(R.string.remove_task_reminder, label) }
            reminderCard.addView(chip, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, bottom = dp(6)))
        }
        if (choices.size < MAX_TASK_REMINDERS) {
            reminderCard.addView(SahlUi.chip(this, getString(R.string.add_task_reminder), R.drawable.ic_add, p) {
                pickReminder()
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, bottom = dp(10)))
        }
        val interval = current.constantAlertIntervalMin.validAlertInterval()
        reminderCard.addView(SahlUi.label(this, getString(R.string.persistent_alert), p, 14f, bold = true),
            SahlUi.lp(top = dp(6), bottom = dp(6)))
        val intervals = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (minutes in listOf(0, 5, 10)) {
            val selected = interval == minutes
            val label = if (minutes == 0) getString(R.string.update_off)
                else getString(R.string.persistent_alert_every, Fmt.number(this, minutes))
            intervals.addView(SahlUi.chip(this, label, 0, p, selected, p.gold.takeIf { selected && minutes > 0 }) {
                task?.let { saveReminderSettings(it.copy(constantAlertIntervalMin = minutes)) }
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(6)))
        }
        reminderCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(intervals)
        }, SahlUi.lp(bottom = dp(6)))
        if (!current.isCompleted && current.trashedAt == 0L) {
            reminderCard.addView(SahlUi.toggleRow(this, p, getString(R.string.pin_to_status_bar), R.drawable.ic_pin,
                current.isPinnedNotification) {
                val latest = task ?: return@toggleRow
                val pin = !latest.isPinnedNotification
                task = latest.copy(isPinnedNotification = pin)
                repo.setTaskPinned(latest.id, pin)
                renderReminders()
                if (pin) NotificationHelper.requestPermission(this, NotificationHelper.PERMISSION_REQUEST)
            })
            if (choices.isNotEmpty() || current.isPinnedNotification) {
                reminderCard.addView(SahlUi.chip(this, getString(R.string.snooze_15), R.drawable.ic_time, p) {
                    repo.snoozeTask(current.id, 15) {
                        if (!isDestroyed) Toast.makeText(this, R.string.task_snoozed, Toast.LENGTH_SHORT).show()
                    }
                }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT))
            }
        }
        SahlUi.applyFont(reminderCard)
    }

    private fun reminderLabel(minutes: Int): String = when (minutes) {
        0 -> getString(R.string.reminder_at_due)
        60 -> getString(R.string.reminder_hour_before)
        1440 -> getString(R.string.reminder_day_before)
        else -> getString(R.string.reminder_minutes, Fmt.number(this, minutes))
    }

    private fun saveReminderSettings(updated: Task) {
        task = updated
        dirty = true
        flushTask()
        renderReminders()
        renderMetaChips()
    }

    private fun pickReminder() {
        val current = task ?: return
        val choices = current.reminderChoices()
        val presets = listOf(0, 15, 60, 1440).map { offset ->
            val reminder = TaskReminder.BeforeDue(offset)
            SahlUi.Option(reminderLabel(offset), R.drawable.ic_time, reminder in choices) { addReminder(reminder) }
        }
        SahlUi.optionsSheet(this, getString(R.string.add_task_reminder), presets + SahlUi.Option(
            getString(R.string.reminder_custom_time), R.drawable.ic_calendar,
        ) { pickExactReminder() })
    }

    private fun addReminder(reminder: TaskReminder) {
        val current = task ?: return
        val choices = current.reminderChoices()
        if (reminder in choices || choices.size >= MAX_TASK_REMINDERS) return
        val updated = current.withReminderChoices(choices + reminder)
        saveReminderSettings(if (reminder is TaskReminder.BeforeDue) updated.copy(
            dueDateEpochDay = current.dueDateEpochDay ?: Fmt.today(),
            dueTimeMin = current.dueTimeMin ?: (9 * 60).takeIf { current.prayerAnchor.isEmpty() },
        ) else updated)
        NotificationHelper.requestPermission(this, NotificationHelper.PERMISSION_REQUEST)
    }

    private fun pickExactReminder() {
        val current = task ?: return
        val today = LocalDate.now()
        val base = LocalDate.ofEpochDay(current.dueDateEpochDay ?: today.toEpochDay()).coerceAtLeast(today)
        val minutes = current.dueTimeMin ?: 9 * 60
        DatePickerDialog(this, { _, y, m, d ->
            val date = LocalDate.of(y, m + 1, d)
            TimePickerDialog(this, { _, hour, minute ->
                val at = date.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (at > System.currentTimeMillis()) addReminder(TaskReminder.Exact(at))
                else Toast.makeText(this, R.string.reminder_in_past, Toast.LENGTH_SHORT).show()
            }, minutes / 60, minutes % 60, DateFormat.is24HourFormat(this)).show()
        }, base.year, base.monthValue - 1, base.dayOfMonth).show()
    }

    private fun renderPriorityPills() {
        val t = task ?: return
        priorityRow.removeAllViews()
        val labels = listOf(
            0 to getString(R.string.priority_none),
            1 to getString(R.string.priority_low),
            2 to getString(R.string.priority_medium),
            3 to getString(R.string.priority_high),
        )
        labels.forEachIndexed { idx, (pr, lbl) ->
            val selected = t.priority == pr
            val tint = if (pr > 0) p.priorityColor(pr) else p.muted
            val pill = TextView(this).apply {
                text = lbl
                textSize = 13f
                gravity = Gravity.CENTER
                if (selected) setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (selected) Color.WHITE else tint)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = SahlUi.ripple(
                    SahlUi.shape(if (selected) tint else Color.TRANSPARENT, dp(14), dp(1), if (selected) tint else p.ring),
                    tint, dp(14)
                )
                isClickable = true; isFocusable = true
                setOnClickListener {
                    task = t.copy(priority = pr)
                    dirty = true
                    flushTask()
                    renderPriorityPills()
                }
            }
            priorityRow.addView(pill, SahlUi.lp(0, WRAP_CONTENT, 1f, start = if (idx > 0) dp(6) else 0))
        }
        SahlUi.applyFont(priorityRow)
    }

    private fun pickList() {
        val t = task ?: return
        val opts = buildList {
            add(SahlUi.Option(getString(R.string.view_inbox), R.drawable.ic_inbox, t.listId == null) {
                task = t.copy(listId = null); dirty = true; flushTask(); renderMetaChips()
            })
            lists.forEach { l ->
                add(SahlUi.Option(l.name, R.drawable.ic_list, t.listId == l.id, SahlUi.parseColor(l.colorHex, p.green)) {
                    task = t.copy(listId = l.id); dirty = true; flushTask(); renderMetaChips()
                })
            }
        }
        SahlUi.optionsSheet(this, getString(R.string.choose_list), opts)
    }

    private fun pickDate() {
        val t = task ?: return
        val today = Fmt.today()
        fun setDue(day: Long?) {
            val kind = t.recurrenceRule.substringBefore(':')
            val rec = if (kind in setOf("MONTHLY", "YEARLY", "HIJRI_MONTHLY", "HIJRI_YEARLY") &&
                ',' !in t.recurrenceRule.substringAfterLast(':'))
                t.recurrenceRule.split(':').take(2).joinToString(":") else t.recurrenceRule
            task = t.copy(dueDateEpochDay = day, dueTimeMin = if (day == null) null else t.dueTimeMin, recurrenceRule = rec)
            dirty = true; flushTask(); renderMetaChips()
        }
        SahlUi.optionsSheet(this, getString(R.string.choose_date), listOf(
            SahlUi.Option(getString(R.string.today), R.drawable.ic_today, t.dueDateEpochDay == today, p.gold) { setDue(today) },
            SahlUi.Option(getString(R.string.tomorrow), R.drawable.ic_calendar, t.dueDateEpochDay == today + 1) { setDue(today + 1) },
            SahlUi.Option(getString(R.string.next_week), R.drawable.ic_week, t.dueDateEpochDay == today + 7) { setDue(today + 7) },
            SahlUi.Option(getString(R.string.pick_date), R.drawable.ic_calendar, false) {
                val base = LocalDate.ofEpochDay(t.dueDateEpochDay ?: today)
                DatePickerDialog(this, { _, y, m, d -> setDue(LocalDate.of(y, m + 1, d).toEpochDay()) },
                    base.year, base.monthValue - 1, base.dayOfMonth).show()
            },
            SahlUi.Option(getString(R.string.no_date), R.drawable.ic_close, t.dueDateEpochDay == null) { setDue(null) },
        ))
    }

    private fun pickTime() {
        val t = task ?: return
        val cur = t.dueTimeMin ?: (9 * 60)
        fun setTime(min: Int?) {
            val day = t.dueDateEpochDay ?: if (min != null) Fmt.today() else null
            task = t.copy(dueDateEpochDay = day, dueTimeMin = min, prayerAnchor = if (min != null) "" else t.prayerAnchor)
            dirty = true; flushTask(); renderMetaChips()
        }
        SahlUi.optionsSheet(this, getString(R.string.pick_time), listOf(
            SahlUi.Option(getString(R.string.pick_time), R.drawable.ic_time, t.dueTimeMin != null) {
                TimePickerDialog(this, { _, h, m -> setTime(h * 60 + m) }, cur / 60, cur % 60, DateFormat.is24HourFormat(this)).show()
            },
            SahlUi.Option(getString(R.string.no_time), R.drawable.ic_close, t.dueTimeMin == null) { setTime(null) },
        ))
    }

    // ------------------------------------------------------------------ unlimited checklist

    private fun updateProgress() {
        val total = items.size
        val done = items.count { it.isDone }
        progressCount.text = getString(R.string.checklist_progress_fmt, done, total)
        progressBar.fraction = if (total == 0) 0f else done.toFloat() / total.toFloat()
        checklistMoreBtn.visibility = if (total > 0) View.VISIBLE else View.GONE
    }

    private fun showChecklistMenu() {
        val allDone = items.isNotEmpty() && items.all { it.isDone }
        val doneCount = items.count { it.isDone }
        val opts = buildList {
            add(SahlUi.Option(
                getString(if (allDone) R.string.checklist_uncheck_all else R.string.checklist_check_all),
                R.drawable.ic_done_all,
                tint = p.green,
            ) {
                saveFocusedChecklistEdit()
                val nextDone = !allDone
                val stamp = repo.stamp()
                val changed = items.mapIndexed { idx, item ->
                    item.copy(isDone = nextDone, updatedAt = stamp).also { items[idx] = it }
                }
                repo.saveItems(changed)
                renderChecklist()
            })
            if (doneCount > 0) {
                add(SahlUi.Option(
                    getString(R.string.checklist_clear_done, Fmt.number(this@TaskDetailActivity, doneCount)),
                    R.drawable.ic_delete,
                    tint = p.red,
                ) {
                    saveFocusedChecklistEdit()
                    val toDelete = items.filter { it.isDone }
                    items.removeAll { it.isDone }
                    repo.deleteItems(toDelete)
                    renderChecklist()
                })
            }
        }
        SahlUi.optionsSheet(this, getString(R.string.checklist_section), opts)
    }

    private fun renderChecklist() {
        checklistContainer.removeAllViews()
        updateProgress()
        items.forEachIndexed { idx, item ->
            checklistContainer.addView(buildChecklistRow(idx, item), SahlUi.lp(bottom = dp(6)))
        }
        SahlUi.applyFont(checklistContainer)
    }

    private fun buildChecklistRow(idx: Int, item: ChecklistItem): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(2), dp(4))
            background = SahlUi.shape(p.surfaceAlt, dp(12), dp(1), p.ring)
        }

        // Check circle
        val checkHit = FrameLayout(this).apply {
            isClickable = true; isFocusable = true
            setOnClickListener { toggleChecklistItem(idx) }
        }
        val circle = FrameLayout(this).apply {
            background = if (item.isDone) SahlUi.oval(p.green) else SahlUi.oval(Color.TRANSPARENT, dp(2), p.muted)
        }
        if (item.isDone) {
            circle.addView(SahlUi.icon(this, R.drawable.ic_check, Color.WHITE, 14),
                FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
        }
        checkHit.addView(circle, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        row.addView(checkHit, SahlUi.lp(dp(36), dp(36)))

        // Inline editable text
        val edit = EditText(this).apply {
            tag = item.id
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            isSingleLine = false
            setHorizontallyScrolling(false)
            maxLines = 6
            setText(item.text)
            textSize = 14.5f
            setTextColor(if (item.isDone) p.muted else p.ink)
            if (item.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            background = null
            setPadding(dp(4), dp(6), dp(4), dp(6))
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) commitItemEdit(item.id, text?.toString() ?: "")
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) { commitItemEdit(item.id, text?.toString() ?: ""); clearFocus(); true } else false
            }
        }
        row.addView(edit, SahlUi.lp(0, WRAP_CONTENT, 1f))

        // Reorder up / down + delete
        if (idx > 0) {
            row.addView(SahlUi.iconButton(this, R.drawable.ic_up, getString(R.string.move_up), p, p.muted) { moveItem(idx, idx - 1) }.apply {
                layoutParams = SahlUi.lp(dp(34), dp(34))
            })
        }
        if (idx < items.lastIndex) {
            row.addView(SahlUi.iconButton(this, R.drawable.ic_down, getString(R.string.move_down), p, p.muted) { moveItem(idx, idx + 1) }.apply {
                layoutParams = SahlUi.lp(dp(34), dp(34))
            })
        }
        row.addView(SahlUi.iconButton(this, R.drawable.ic_close, getString(R.string.remove_item), p, p.muted) { removeItem(idx) }.apply {
            layoutParams = SahlUi.lp(dp(34), dp(34))
        })
        return row
    }

    private fun addChecklistItem(keepFocus: Boolean) {
        val t = task ?: return
        val raw = addItemField.text?.toString() ?: ""
        val lines = TaskPowerFeatures.splitPastedChecklist(raw)
        if (lines.isEmpty()) return
        saveFocusedChecklistEdit()
        var nextOrder = (items.maxOfOrNull { it.sortOrder } ?: -1L) + 1L
        val stamp = repo.stamp()
        val created = lines.map { line ->
            ChecklistItem(Ids.uuid(), t.id, line, isDone = false, sortOrder = nextOrder++, updatedAt = stamp)
        }
        items.addAll(created)
        addItemField.setText("")
        if (created.size == 1) repo.saveItem(created.first())
        else {
            repo.saveItems(created)
            Toast.makeText(this, getString(R.string.checklist_pasted_items, Fmt.number(this, created.size)), Toast.LENGTH_SHORT).show()
        }
        renderChecklist()
        if (keepFocus) addItemField.requestFocus()
    }

    private fun toggleChecklistItem(idx: Int) {
        if (idx !in items.indices) return
        saveFocusedChecklistEdit()
        val nextDone = !items[idx].isDone
        val updated = items[idx].copy(isDone = nextDone, updatedAt = repo.stamp())
        items[idx] = updated
        SahlUi.haptic(checklistContainer, confirm = nextDone)
        repo.saveItem(updated)
        renderChecklist()
        val current = task
        if (nextDone && current != null && !current.isCompleted && items.size >= 2 && items.all { it.isDone }) {
            SahlUi.confirm(
                this,
                getString(R.string.checklist_all_done_title),
                getString(R.string.checklist_all_done_msg),
                getString(R.string.mark_complete),
            ) { toggleComplete() }
        }
    }

    private fun saveFocusedChecklistEdit() {
        val edit = checklistContainer.findFocus() as? EditText ?: return
        val id = edit.tag as? String ?: return
        commitItemEdit(id, edit.text.toString())
    }

    private fun commitItemEdit(id: String, raw: String) {
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) return
        val txt = raw.trim()
        if (txt.isEmpty() || txt == items[idx].text) return
        val updated = items[idx].copy(text = txt, updatedAt = repo.stamp())
        items[idx] = updated
        repo.saveItem(updated)
    }

    private fun moveItem(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices) return
        saveFocusedChecklistEdit()
        val moved = items.removeAt(from)
        items.add(to, moved)
        items.forEachIndexed { i, it -> items[i] = it.copy(sortOrder = i.toLong()) }
        repo.reorder(items.toList())
        renderChecklist()
    }

    private fun removeItem(idx: Int) {
        if (idx !in items.indices) return
        saveFocusedChecklistEdit()
        val removed = items.removeAt(idx)
        repo.deleteItem(removed)
        renderChecklist()
    }

    // ------------------------------------------------------------------ image attachments

    private fun renderAttachments() {
        val current = task ?: return
        attachmentsCard.removeAllViews()
        val images = current.imagePaths

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(SahlUi.icon(this, R.drawable.ic_image, p.green, 20), SahlUi.lp(dp(20), dp(20), end = dp(8)))
        header.addView(SahlUi.label(this, getString(R.string.attachments_title), p, 16f, bold = true),
            SahlUi.lp(0, WRAP_CONTENT, 1f))
        if (images.isNotEmpty()) {
            header.addView(
                SahlUi.label(this, Fmt.number(this, images.size), p, 13f, bold = true, color = p.green),
                SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)),
            )
        }
        if (images.size < ImageNames.MAX_IMAGES_PER_TASK) {
            header.addView(SahlUi.chip(this, getString(R.string.add_image), R.drawable.ic_add, p) {
                showAddImageChooser()
            })
        }
        attachmentsCard.addView(header, SahlUi.lp(bottom = if (images.isNotEmpty()) dp(10) else 0))

        if (images.isNotEmpty()) {
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val thumbSize = dp(88)
            val corner = dp(12)
            images.forEachIndexed { idx, fileName ->
                val frame = FrameLayout(this).apply {
                    background = SahlUi.shape(p.surfaceAlt, corner, dp(1), p.ring)
                    clipToOutline = true
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { openImageViewer(idx) }
                }
                val imgView = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    tag = fileName
                    val cached = TaskImages.getCachedThumbnail(fileName, thumbSize * 2)
                    if (cached != null) setImageBitmap(cached)
                    else {
                        repo.io({ TaskImages.decodeThumbnail(applicationContext, fileName, thumbSize * 2) }, { bmp ->
                            if (!isDestroyed && tag == fileName && bmp != null) setImageBitmap(bmp)
                        })
                    }
                }
                frame.addView(imgView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

                val removeBtn = FrameLayout(this).apply {
                    background = SahlUi.oval(0xAA000000.toInt())
                    contentDescription = getString(R.string.remove_image)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { confirmRemoveImage(fileName) }
                    addView(
                        SahlUi.icon(this@TaskDetailActivity, R.drawable.ic_close, Color.WHITE, 14),
                        FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER),
                    )
                }
                frame.addView(removeBtn, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })

                strip.addView(frame, SahlUi.lp(thumbSize, thumbSize, end = dp(8)))
            }
            attachmentsCard.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(strip)
            }, SahlUi.lp())
        }
        SahlUi.applyFont(attachmentsCard)
    }

    private fun showAddImageChooser() {
        val current = task ?: return
        val remaining = ImageNames.MAX_IMAGES_PER_TASK - current.imagePaths.size
        if (remaining <= 0) {
            Toast.makeText(this, getString(R.string.image_limit_reached, Fmt.number(this, ImageNames.MAX_IMAGES_PER_TASK)), Toast.LENGTH_SHORT).show()
            return
        }
        SahlUi.optionsSheet(this, getString(R.string.add_image), listOf(
            SahlUi.Option(getString(R.string.pick_from_gallery), R.drawable.ic_image, tint = p.green) {
                TaskImages.launchImagePicker(this, REQ_PICK_IMAGE, remaining)
            },
            SahlUi.Option(getString(R.string.take_photo), R.drawable.ic_camera, tint = p.gold) {
                val target = TaskImages.launchCamera(this, REQ_TAKE_PHOTO)
                if (target != null) {
                    pendingCameraPath = target.absolutePath
                } else {
                    Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_SHORT).show()
                }
            },
        ))
    }

    private fun openImageViewer(index: Int) {
        val current = task ?: return
        if (current.imagePaths.isEmpty()) return
        @Suppress("DEPRECATION")
        startActivityForResult(
            TaskImageViewerActivity.intent(this, current.imagePaths, index, allowDelete = true),
            REQ_VIEW_IMAGES,
        )
    }

    private fun confirmRemoveImage(fileName: String) {
        SahlUi.confirm(
            this,
            getString(R.string.remove_image),
            getString(R.string.remove_image_msg),
            getString(R.string.delete),
            danger = true,
        ) {
            removeImages(listOf(fileName))
        }
    }

    private fun removeImages(toRemove: Collection<String>) {
        val current = task ?: return
        val drop = toRemove.toSet()
        if (drop.isEmpty()) return
        val updated = current.copy(imagePaths = current.imagePaths.filter { it !in drop })
        task = updated
        repo.saveTask(updated) {
            if (!isDestroyed) renderAttachments()
        }
    }

    private fun addImportedImages(newNames: List<String>) {
        if (newNames.isEmpty()) {
            Toast.makeText(this, R.string.image_import_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val current = task
        if (current == null) {
            pendingImportedImages.addAll(newNames)
            return
        }
        val merged = ImageNames.sanitize(current.imagePaths + newNames)
        val updated = current.copy(imagePaths = merged)
        task = updated
        repo.saveTask(updated) {
            if (!isDestroyed) renderAttachments()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_TAKE_PHOTO) {
                pendingCameraPath?.let { runCatching { java.io.File(it).delete() } }
                pendingCameraPath = null
            }
            return
        }
        when (requestCode) {
            REQ_PICK_IMAGE -> {
                val uris = TaskImages.extractPickerUris(data)
                if (uris.isEmpty()) return
                val currentCount = task?.imagePaths?.size ?: 0
                val limit = (ImageNames.MAX_IMAGES_PER_TASK - currentCount).coerceAtLeast(0)
                if (limit == 0) return
                repo.io({
                    uris.take(limit).mapNotNull { uri -> TaskImages.importFromUri(applicationContext, uri) }
                }, { imported ->
                    if (!isDestroyed) addImportedImages(imported)
                })
            }
            REQ_TAKE_PHOTO -> {
                val path = pendingCameraPath
                pendingCameraPath = null
                val file = path?.let { java.io.File(it) }
                val fallbackUri = data?.data
                @Suppress("DEPRECATION")
                val fallbackBitmap = data?.extras?.get("data") as? android.graphics.Bitmap
                repo.io({
                    when {
                        file != null && file.isFile && file.length() > 0L ->
                            TaskImages.importAndDeleteTemp(applicationContext, file)
                        else -> {
                            file?.let { runCatching { it.delete() } }
                            when {
                                fallbackUri != null -> TaskImages.importFromUri(applicationContext, fallbackUri)
                                fallbackBitmap != null -> TaskImages.importBitmap(applicationContext, fallbackBitmap)
                                else -> null
                            }
                        }
                    }
                }, { name ->
                    if (!isDestroyed) {
                        if (name != null) addImportedImages(listOf(name))
                        else Toast.makeText(this, R.string.image_import_failed, Toast.LENGTH_SHORT).show()
                    }
                })
            }
            REQ_VIEW_IMAGES -> {
                val deleted = data?.getStringArrayListExtra(TaskImageViewerActivity.EXTRA_DELETED_IMAGES).orEmpty()
                if (deleted.isNotEmpty()) removeImages(deleted)
            }
        }
    }
}

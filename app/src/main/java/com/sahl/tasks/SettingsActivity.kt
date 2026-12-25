package com.sahl.tasks

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/**
 * Settings screen: Language (System/EN/AR), Theme (System/Light/Dark), Folder Sync (pick folder,
 * deviceId, last sync status/time, Sync Now, Disconnect), TickTick CSV import, and full JSON
 * backup export/import via SAF.
 */
class SettingsActivity : SahlActivity() {
    companion object {
        private const val REQ_SYNC_FOLDER = 101
        private const val REQ_TICKTICK_CSV = 102
        private const val REQ_EXPORT_BACKUP = 103
        private const val REQ_IMPORT_BACKUP = 104
        private const val REQ_TICKTICK_HABITS = 105
        private const val REQ_BRIEFING_PREVIEW = 213
        private const val REQ_CAR_TEST_ALERT = 214
    }

    private lateinit var updates: AppUpdates
    private lateinit var repo: TaskRepo
    private lateinit var sync: FolderSyncManager
    private lateinit var cloudSync: CloudSyncManager
    private lateinit var toolsHub: TasksToolsHub

    private lateinit var accountSyncCardBox: LinearLayout
    private var signingIn = false
    private val cloudStateListener: () -> Unit = {
        if (!isFinishing && !isDestroyed) renderAccountSyncCard()
    }

    private lateinit var syncStatusView: TextView
    private lateinit var syncMetaView: TextView
    private lateinit var syncDeviceView: TextView
    private lateinit var syncActionsBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updates = AppUpdates(this)
        repo = TaskRepo.get(this)
        sync = FolderSyncManager.get(this)
        cloudSync = CloudSyncManager.get(this)
        toolsHub = TasksToolsHub(this, sync) { launchSaf(sync.pickFolderIntent(), REQ_SYNC_FOLDER) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
        }

        // Top bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(6))
        }
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_back, getString(R.string.back), p) { finish() })
        topBar.addView(SahlUi.label(this, getString(R.string.settings), p, 20f, bold = true),
            SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(6)))
        root.addView(topBar, SahlUi.lp())

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(28))
        }

        val setupCard = SahlUi.card(this, p, padDp = 8)
        setupCard.addView(actionItem(R.drawable.ic_settings, R.string.health_title, R.string.health_desc) { toolsHub.show() })
        body.addView(setupCard, SahlUi.lp(bottom = dp(16)))

        // ---- Account & Cloud Sync ----
        body.addView(sectionHeader(R.string.section_account_sync))
        accountSyncCardBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(accountSyncCardBox, SahlUi.lp(bottom = dp(16)))

        // ---- Appearance & Language ----
        body.addView(sectionHeader(R.string.section_appearance))
        val appearCard = SahlUi.card(this, p, padDp = 8)
        appearCard.addView(SahlUi.sheetRow(this, p, getString(R.string.language), R.drawable.ic_language, trailing = langLabel(SahlUi.langPref(this))) {
            pickLanguage()
        })
        appearCard.addView(View(this).apply { setBackgroundColor(p.ring) }, SahlUi.lp(MATCH_PARENT, dp(1), start = dp(10), end = dp(10)))
        appearCard.addView(SahlUi.sheetRow(this, p, getString(R.string.theme),
            if (p.dark) R.drawable.ic_moon else R.drawable.ic_sun, trailing = themeLabel(SahlUi.themePref(this))) {
            pickTheme()
        })
        body.addView(appearCard, SahlUi.lp(bottom = dp(16)))

        body.addView(completionSoundCard(), SahlUi.lp(bottom = dp(12)))
        body.addView(statusBarCard(), SahlUi.lp(bottom = dp(12)))
        body.addView(carAlertsCard(), SahlUi.lp(bottom = dp(12)))
        body.addView(overdueSortOrderCard(), SahlUi.lp(bottom = dp(12)))
        body.addView(gentleRemembranceCard(), SahlUi.lp(bottom = dp(12)))
        body.addView(briefingCard(), SahlUi.lp(bottom = dp(16)))

        // ---- Folder Sync ----
        body.addView(sectionHeader(R.string.section_sync))
        val syncCard = SahlUi.card(this, p)
        syncCard.addView(SahlUi.label(this, getString(R.string.sync_desc), p, 13.5f, color = p.muted), SahlUi.lp(bottom = dp(10)))

        syncStatusView = SahlUi.label(this, "", p, 15f, bold = true)
        syncCard.addView(syncStatusView, SahlUi.lp(bottom = dp(4)))

        syncMetaView = SahlUi.label(this, "", p, 13f, color = p.muted)
        syncCard.addView(syncMetaView, SahlUi.lp(bottom = dp(4)))

        syncDeviceView = SahlUi.label(this, getString(R.string.sync_device_id, sync.deviceId), p, 12.5f, color = p.muted).apply {
            typeface = Typeface.MONOSPACE
            tag = "preserve-document-font"
        }
        syncCard.addView(syncDeviceView, SahlUi.lp(bottom = dp(12)))

        syncActionsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        syncCard.addView(syncActionsBox, SahlUi.lp())
        body.addView(syncCard, SahlUi.lp(bottom = dp(16)))

        // ---- Updates ----
        body.addView(sectionHeader(R.string.update_section))
        val updateCard = SahlUi.card(this, p)
        updateCard.addView(SahlUi.label(this, getString(R.string.update_version, BuildConfig.VERSION_NAME), p, 13f, color = p.muted))
        val status = SahlUi.label(this, getString(R.string.update_check_prompt), p, 13f, color = p.muted)
        val checkRow = SahlUi.sheetRow(this, p, getString(R.string.update_check), R.drawable.ic_settings) { updates.check(true) }
        updateCard.addView(checkRow)
        updateCard.addView(status)
        updates.onStatus = { status.text = it }
        val toggleContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderToggle() {
            toggleContainer.removeAllViews()
            toggleContainer.addView(SahlUi.sheetRow(this, p, getString(R.string.update_auto), 0,
                trailing = getString(if (Updater.automatic(this)) R.string.update_on else R.string.update_off)) {
                Updater.setAutomatic(this, !Updater.automatic(this)); renderToggle()
            })
            SahlUi.applyFont(toggleContainer)
        }
        renderToggle()
        updateCard.addView(toggleContainer)
        body.addView(updateCard, SahlUi.lp(bottom = dp(16)))

        // ---- Import & Backup ----
        body.addView(sectionHeader(R.string.section_data))
        val dataCard = SahlUi.card(this, p, padDp = 8)
        dataCard.addView(actionItem(R.drawable.ic_upload, R.string.import_ticktick, R.string.import_ticktick_desc) {
            openDocument(REQ_TICKTICK_CSV, arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
        })
        dataCard.addView(actionItem(R.drawable.ic_upload, R.string.import_ticktick_habits, R.string.import_ticktick_habits_desc) {
            openDocument(REQ_TICKTICK_HABITS, arrayOf(TickTickHabitImporter.MIME, "application/octet-stream", "application/zip"))
        })
        dataCard.addView(View(this).apply { setBackgroundColor(p.ring) }, SahlUi.lp(MATCH_PARENT, dp(1), start = dp(10), end = dp(10)))
        dataCard.addView(actionItem(R.drawable.ic_backup, R.string.export_backup, R.string.export_backup_desc) {
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = TasksBackup.MIME
                putExtra(Intent.EXTRA_TITLE, TasksBackup.FILE_NAME)
            }
            launchSaf(i, REQ_EXPORT_BACKUP)
        })
        dataCard.addView(View(this).apply { setBackgroundColor(p.ring) }, SahlUi.lp(MATCH_PARENT, dp(1), start = dp(10), end = dp(10)))
        dataCard.addView(actionItem(R.drawable.ic_restore, R.string.import_backup, R.string.import_backup_desc) {
            openDocument(REQ_IMPORT_BACKUP, arrayOf("application/json", "text/plain", "*/*"))
        })
        body.addView(dataCard, SahlUi.lp(bottom = dp(16)))
        body.addView(unionCard(), SahlUi.lp())

        scroll.addView(body)
        root.addView(scroll, SahlUi.lp(MATCH_PARENT, 0, 1f))
        setRoot(root)
        renderAccountSyncCard()
        renderSyncCard()
    }

    override fun onStart() {
        super.onStart()
        cloudSync.addStateListener(cloudStateListener)
        renderAccountSyncCard()
    }

    override fun onStop() {
        cloudSync.removeStateListener(cloudStateListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updates.onResume()
        toolsHub.refresh()
        TaskScheduler.requestRefresh(this)
    }

    override fun onPause() {
        updates.onPause()
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BRIEFING_PREVIEW) previewBriefing()
        if (requestCode == REQ_CAR_TEST_ALERT) sendTestCarAlert()
        if (requestCode == TasksToolsHub.NOTIFICATION_REQUEST || requestCode == NotificationHelper.PERMISSION_REQUEST) {
            toolsHub.refresh()
            TaskScheduler.requestRefresh(this)
        }
    }

    private fun unionCard(): LinearLayout {
        val card = SahlUi.card(this, p)
        card.addView(SahlUi.label(this, getString(R.string.union_title), p, 17f, bold = true),
            SahlUi.lp(bottom = dp(10)))
        val apps = runCatching { SahlUnionDiscovery.discoverInstalledSahlApps(this) }.getOrDefault(emptyList())
        if (apps.isEmpty()) {
            card.addView(SahlUi.label(this, getString(R.string.union_empty), p, 13f, color = p.muted))
            return card
        }
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        apps.forEach { app ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumWidth = dp(76)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = SahlUi.ripple(SahlUi.shape(p.bg, dp(12), dp(1), p.ring), p.green, dp(12))
                isClickable = true
                isFocusable = true
                contentDescription = app.label
                setOnClickListener {
                    if (!SahlUnionDiscovery.launch(this@SettingsActivity, app.packageName))
                        Toast.makeText(this@SettingsActivity, R.string.union_launch_failed, Toast.LENGTH_SHORT).show()
                }
            }
            tile.addView(ImageView(this).apply {
                setImageDrawable(app.icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, SahlUi.lp(dp(44), dp(44)))
            tile.addView(SahlUi.label(this, app.label, p, 13f, bold = true).apply {
                gravity = Gravity.CENTER
                setSingleLine(true)
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, top = dp(5)))
            row.addView(tile, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
        }
        scroll.addView(row)
        card.addView(scroll, SahlUi.lp())
        return card
    }

    private fun completionSoundCard(): LinearLayout {
        val card = SahlUi.card(this, p, padDp = 8)
        fun render() {
            val enabled = SahlSound.isEnabled(this)
            card.removeAllViews()
            card.addView(SahlUi.toggleRow(this, p, getString(R.string.completion_sound_title), R.drawable.ic_check, enabled) {
                val next = !enabled
                SahlSound.setEnabled(this, next)
                if (next) SahlSound.playComplete(this)
                render()
            })
            card.addView(SahlUi.label(this, getString(R.string.completion_sound_desc), p, 12.5f, color = p.muted),
                SahlUi.lp(start = dp(10), end = dp(10), bottom = dp(6)))
            SahlUi.applyFont(card)
        }
        render()
        return card
    }

    private fun gentleRemembranceCard(): LinearLayout {
        val card = SahlUi.card(this, p, padDp = 8)
        var unionState = SahlPrayerStateClient.fallbackState()
        fun render() {
            val localEnabled = SahlPrayerStateClient.isLocalGentleRemembranceEnabled(this)
            val pausedByAdhan = unionState.fromUnion && !unionState.gentleRemembranceEnabled
            val effectiveEnabled = SahlPrayerStateClient.isGentleRemembranceActive(localEnabled, unionState)
            card.removeAllViews()
            card.addView(
                SahlUi.toggleRow(
                    this,
                    p,
                    getString(R.string.gentle_remembrance_title),
                    R.drawable.ic_moon,
                    effectiveEnabled,
                ) {
                    if (pausedByAdhan) {
                        Toast.makeText(this, R.string.gentle_remembrance_paused_by_adhan, Toast.LENGTH_SHORT).show()
                    } else {
                        SahlPrayerStateClient.setLocalGentleRemembranceEnabled(this, !localEnabled)
                        render()
                    }
                }.apply { tag = "gentle_remembrance_toggle_row" }
            )
            val descRes = if (pausedByAdhan) {
                R.string.gentle_remembrance_paused_by_adhan
            } else {
                R.string.gentle_remembrance_desc
            }
            card.addView(
                SahlUi.label(this, getString(descRes), p, 12.5f, color = if (pausedByAdhan) p.gold else p.muted),
                SahlUi.lp(start = dp(10), end = dp(10), bottom = dp(6))
            )
            SahlUi.applyFont(card)
        }
        render()
        repo.io({ SahlPrayerStateClient.query(applicationContext) }, { state ->
            if (!isFinishing && !isDestroyed) {
                unionState = state
                render()
            }
        })
        return card
    }

    private fun carAlertsCard(): LinearLayout {
        val card = SahlUi.card(this, p, padDp = 8)
        fun render() {
            val enabled = CarConnectionDetector.isEnabled(this)
            card.removeAllViews()
            card.addView(SahlUi.toggleRow(this, p, getString(R.string.car_alerts_title), R.drawable.ic_car, enabled) {
                CarConnectionDetector.setEnabled(this, !enabled)
                render()
            })
            card.addView(SahlUi.label(this, getString(R.string.car_alerts_desc), p, 12.5f, color = p.muted),
                SahlUi.lp(start = dp(10), end = dp(10), bottom = dp(8)))
            card.addView(SahlUi.chip(this, getString(R.string.car_alerts_test), R.drawable.ic_car, p, selected = true) {
                if (!NotificationHelper.requestPermission(this, REQ_CAR_TEST_ALERT)) sendTestCarAlert()
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, start = dp(10), bottom = dp(4)))
            SahlUi.applyFont(card)
        }
        render()
        return card
    }

    private fun sendTestCarAlert() {
        if (!CarConnectionDetector.isEnabled(this)) {
            Toast.makeText(this, R.string.car_alerts_disabled_toast, Toast.LENGTH_SHORT).show()
            return
        }
        val posted = NotificationHelper.postTestCarAlert(this)
        Toast.makeText(
            this,
            if (posted) R.string.car_alerts_test_sent else R.string.briefing_preview_unavailable,
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun statusBarCard(): LinearLayout {
        val card = SahlUi.card(this, p, padDp = 8)
        fun render() {
            val enabled = NotificationHelper.statusBarEnabled(this)
            card.removeAllViews()
            card.addView(SahlUi.toggleRow(this, p, getString(R.string.status_bar_title), R.drawable.ic_pin, enabled) {
                NotificationHelper.setStatusBarEnabled(this, !enabled)
                if (!enabled) NotificationHelper.requestPermission(this, NotificationHelper.PERMISSION_REQUEST)
                render()
            })
            card.addView(SahlUi.label(this, getString(R.string.status_bar_desc), p, 12.5f, color = p.muted),
                SahlUi.lp(start = dp(10), end = dp(10), bottom = dp(6)))
            SahlUi.applyFont(card)
        }
        render()
        return card
    }

    private fun overdueSortOrderCard(): LinearLayout {
        val sahlBgDark = 0xFF091E18.toInt()
        val sahlSurfaceDark = 0xFF0E2A22.toInt()
        val sahlGold = 0xFFE5BC54.toInt()
        val cardBg = if (p.dark) sahlSurfaceDark else p.surface
        val cardBorder = if (p.dark) 0xFF1F3F36.toInt() else p.ring
        val trackBg = if (p.dark) sahlBgDark else p.surfaceAlt
        val accent = if (p.dark) sahlGold else p.green
        val selectedTextColor = if (p.dark) sahlBgDark else android.graphics.Color.WHITE
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SahlUi.shape(cardBg, dp(18), dp(1), cardBorder)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        fun render() {
            val current = SahlUi.overdueSortOrderPref(this)
            card.removeAllViews()
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(SahlUi.icon(this, R.drawable.ic_sort, accent, 22), SahlUi.lp(dp(22), dp(22), end = dp(10)))
            header.addView(SahlUi.label(this, getString(R.string.overdue_sort_title), p, 15.5f, bold = true),
                SahlUi.lp(0, WRAP_CONTENT, 1f))
            card.addView(header, SahlUi.lp(bottom = dp(4)))
            card.addView(SahlUi.label(this, getString(R.string.overdue_sort_desc), p, 12.5f, color = p.muted),
                SahlUi.lp(bottom = dp(10)))
            val track = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
                background = SahlUi.shape(trackBg, dp(14), dp(1), cardBorder)
            }
            fun segment(order: OverdueSortOrder, labelRes: Int): TextView {
                val selected = current == order
                val r = dp(10)
                return TextView(this).apply {
                    text = getString(labelRes)
                    textSize = 13.5f
                    setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    minHeight = dp(38)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setTextColor(if (selected) selectedTextColor else p.ink)
                    background = SahlUi.ripple(
                        if (selected) SahlUi.shape(accent, r) else null,
                        accent,
                        r,
                    )
                    isClickable = true
                    isFocusable = true
                    isSelected = selected
                    contentDescription = text
                    setOnClickListener {
                        if (SahlUi.overdueSortOrderPref(this@SettingsActivity) != order) {
                            SahlUi.setOverdueSortOrderPref(this@SettingsActivity, order)
                            TaskScheduler.requestRefresh(this@SettingsActivity)
                            render()
                        }
                    }
                }
            }
            track.addView(segment(OverdueSortOrder.CLOSEST_FIRST, R.string.overdue_sort_closest),
                SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(4)))
            track.addView(segment(OverdueSortOrder.OLDEST_FIRST, R.string.overdue_sort_oldest),
                SahlUi.lp(0, WRAP_CONTENT, 1f))
            card.addView(track, SahlUi.lp())
            SahlUi.applyFont(card)
        }
        render()
        return card
    }

    private fun briefingCard(): LinearLayout {
        val card = SahlUi.card(this, p, padDp = 8)
        fun render() {
            val enabled = MorningBriefingScheduler.enabled(this)
            val times = MorningBriefingScheduler.times(this)
            card.removeAllViews()
            card.addView(SahlUi.toggleRow(this, p, getString(R.string.briefing_title), R.drawable.ic_sun, enabled) {
                MorningBriefingScheduler.setEnabled(this, !enabled)
                if (!enabled) NotificationHelper.requestPermission(this, NotificationHelper.PERMISSION_REQUEST)
                render()
            })
            card.addView(SahlUi.label(this, getString(R.string.briefing_time), p, 15f, bold = true),
                SahlUi.lp(start = dp(10), top = dp(8)))
            card.addView(SahlUi.label(this, getString(R.string.briefing_capacity,
                Fmt.number(this, times.size), Fmt.number(this, MorningBriefingScheduler.MAX_TIMES)), p, 13f, color = p.muted),
                SahlUi.lp(start = dp(10), bottom = dp(6)))
            val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            times.forEach { minutes ->
                val formatted = MorningBriefingScheduler.format(minutes).map { ch ->
                    if (ch in '0'..'9') Fmt.number(this, ch - '0') else ch.toString()
                }.joinToString("")
                val chip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(4), dp(4), dp(4))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(20).toFloat()
                        setColor(p.bg)
                        setStroke(dp(1), 0xFFD4A359.toInt())
                    }
                }
                chip.addView(SahlUi.icon(this, R.drawable.ic_time, p.green, 18), SahlUi.lp(dp(18), dp(18), end = dp(6)))
                chip.addView(SahlUi.label(this, formatted, p, 14f, bold = true))
                if (times.size > 1) {
                    chip.addView(SahlUi.iconButton(this, R.drawable.ic_close,
                        getString(R.string.briefing_remove_time, formatted), p) {
                        MorningBriefingScheduler.setTimes(this, times - minutes)
                        render()
                    })
                }
                chips.addView(chip, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
            }
            scroll.addView(chips)
            card.addView(scroll, SahlUi.lp(start = dp(10), bottom = dp(6)))
            if (times.size < MorningBriefingScheduler.MAX_TIMES) {
                card.addView(SahlUi.chip(this, getString(R.string.briefing_add_time), R.drawable.ic_add, p, selected = true) {
                    val initial = times.last()
                    TimePickerDialog(this, { _, h, m ->
                        val minutes = h * 60 + m
                        if (minutes in times) Toast.makeText(this, R.string.briefing_duplicate_time, Toast.LENGTH_SHORT).show()
                        else {
                            MorningBriefingScheduler.setTimes(this, times + minutes)
                            render()
                        }
                    }, initial / 60, initial % 60, true).show()
                }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, start = dp(10), bottom = dp(8)))
            }
            val showTitles = MorningBriefingScheduler.showOverdueTitlesInBriefing(this)
            card.addView(SahlUi.toggleRow(this, p, getString(R.string.briefing_show_overdue_titles),
                R.drawable.ic_time, showTitles) {
                MorningBriefingScheduler.setShowOverdueTitlesInBriefing(this, !showTitles)
                render()
            })
            card.addView(SahlUi.chip(this, getString(R.string.briefing_preview), 0, p, selected = true) {
                if (!NotificationHelper.requestPermission(this, REQ_BRIEFING_PREVIEW)) previewBriefing()
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, top = dp(4), bottom = dp(4), start = dp(10)))
            SahlUi.applyFont(card)
        }
        render()
        return card
    }

    private fun previewBriefing() {
        repo.io({ MorningBriefingScheduler.preview(repo.app, it) }, { posted ->
            if (!posted && !isDestroyed) Toast.makeText(this, R.string.briefing_preview_unavailable, Toast.LENGTH_SHORT).show()
        })
    }

    private fun sectionHeader(res: Int) = SahlUi.label(this, getString(res), p, 13.5f, bold = true, color = p.green).apply {
        setPadding(dp(6), dp(4), dp(6), dp(8))
    }

    private fun actionItem(iconRes: Int, titleRes: Int, descRes: Int, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(12), dp(10), dp(12))
        background = SahlUi.ripple(null, p.green, dp(14))
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
        addView(SahlUi.icon(this@SettingsActivity, iconRes, p.green, 24), SahlUi.lp(dp(24), dp(24), end = dp(14)))
        val col = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(SahlUi.label(this@SettingsActivity, getString(titleRes), p, 15f, bold = true))
        col.addView(SahlUi.label(this@SettingsActivity, getString(descRes), p, 12.5f, color = p.muted), SahlUi.lp(top = dp(2)))
        addView(col, SahlUi.lp(0, WRAP_CONTENT, 1f))
    }

    // ------------------------------------------------------------------ appearance

    private fun langLabel(v: String) = when (v) {
        "en" -> getString(R.string.lang_en)
        "ar" -> getString(R.string.lang_ar)
        else -> getString(R.string.lang_system)
    }

    private fun themeLabel(v: String) = when (v) {
        "light" -> getString(R.string.theme_light)
        "dark" -> getString(R.string.theme_dark)
        else -> getString(R.string.theme_system)
    }

    private fun pickLanguage() {
        val cur = SahlUi.langPref(this)
        fun set(v: String) { SahlUi.prefs(this).edit().putString("lang", v).apply(); recreate() }
        SahlUi.optionsSheet(this, getString(R.string.language), listOf(
            SahlUi.Option(getString(R.string.lang_system), R.drawable.ic_language, cur == "system") { set("system") },
            SahlUi.Option(getString(R.string.lang_en), R.drawable.ic_language, cur == "en") { set("en") },
            SahlUi.Option(getString(R.string.lang_ar), R.drawable.ic_language, cur == "ar") { set("ar") },
        ))
    }

    private fun pickTheme() {
        val cur = SahlUi.themePref(this)
        fun set(v: String) { SahlUi.prefs(this).edit().putString("theme", v).apply(); recreate() }
        SahlUi.optionsSheet(this, getString(R.string.theme), listOf(
            SahlUi.Option(getString(R.string.theme_system), R.drawable.ic_sun, cur == "system") { set("system") },
            SahlUi.Option(getString(R.string.theme_light), R.drawable.ic_sun, cur == "light") { set("light") },
            SahlUi.Option(getString(R.string.theme_dark), R.drawable.ic_moon, cur == "dark") { set("dark") },
        ))
    }

    // ------------------------------------------------------------------ account & cloud sync

    private fun renderAccountSyncCard() {
        val sahlBgDark = 0xFF091E18.toInt()
        val sahlSurfaceDark = 0xFF0E2A22.toInt()
        val sahlGold = 0xFFE5BC54.toInt()
        val cardBg = if (p.dark) sahlSurfaceDark else p.surface
        val cardBorder = if (p.dark) 0xFF1F3F36.toInt() else p.ring
        val panelBg = if (p.dark) sahlBgDark else p.surfaceAlt
        val accent = if (p.dark) sahlGold else p.green
        val accentBtnText = if (p.dark) sahlBgDark else android.graphics.Color.WHITE

        accountSyncCardBox.removeAllViews()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SahlUi.shape(cardBg, dp(18), dp(1), cardBorder)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        val account = cloudSync.currentAccount
        if (account == null) {
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(SahlUi.icon(this, R.drawable.ic_cloud, accent, 24), SahlUi.lp(dp(24), dp(24), end = dp(10)))
            header.addView(SahlUi.label(this, getString(R.string.cloud_sync_title), p, 16f, bold = true),
                SahlUi.lp(0, WRAP_CONTENT, 1f))
            card.addView(header, SahlUi.lp(bottom = dp(6)))

            card.addView(SahlUi.label(this, getString(R.string.cloud_sync_desc), p, 13.5f, color = p.muted),
                SahlUi.lp(bottom = dp(14)))

            val btnRadius = dp(22)
            val signInBtn = TextView(this).apply {
                text = getString(if (signingIn) R.string.cloud_sync_signing_in else R.string.cloud_sync_sign_in)
                textSize = 14.5f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(46)
                setPadding(dp(18), dp(10), dp(18), dp(10))
                setTextColor(accentBtnText)
                background = SahlUi.ripple(SahlUi.shape(accent, btnRadius), accentBtnText, btnRadius)
                isEnabled = !signingIn
                alpha = if (signingIn) 0.7f else 1f
                isClickable = !signingIn
                isFocusable = !signingIn
                setOnClickListener { startGoogleSignIn() }
            }
            card.addView(signInBtn, SahlUi.lp())
        } else {
            // User identity + status pill
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = SahlUi.shape(panelBg, dp(14), dp(1), cardBorder)
            }
            val initial = (account.displayName.firstOrNull() ?: account.email.firstOrNull() ?: 'S').uppercaseChar().toString()
            val avatar = TextView(this).apply {
                text = initial
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(accentBtnText)
                background = SahlUi.oval(accent)
            }
            topRow.addView(avatar, SahlUi.lp(dp(40), dp(40), end = dp(12)))

            val identity = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            identity.addView(SahlUi.label(this, account.displayName.ifBlank { account.email }, p, 15f, bold = true).apply {
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, SahlUi.lp())
            if (account.email.isNotBlank() && account.email != account.displayName) {
                identity.addView(SahlUi.label(this, account.email, p, 12.5f, color = p.muted).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, SahlUi.lp(top = dp(2)))
            }
            topRow.addView(identity, SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(8)))

            val state = if (!cloudSync.isOnline()) CloudSyncManager.SyncState.OFFLINE else cloudSync.syncState
            val (statusText, statusColor, statusBg) = when (state) {
                CloudSyncManager.SyncState.SYNCING -> Triple(
                    getString(R.string.cloud_sync_status_syncing),
                    accent,
                    if (p.dark) 0xFF1A3A2F.toInt() else p.goldSoft,
                )
                CloudSyncManager.SyncState.OFFLINE -> Triple(
                    getString(R.string.cloud_sync_status_offline),
                    p.muted,
                    if (p.dark) 0xFF162C25.toInt() else p.ring,
                )
                CloudSyncManager.SyncState.ERROR -> Triple(
                    getString(R.string.cloud_sync_status_error),
                    p.red,
                    p.redSoft,
                )
                else -> Triple(
                    getString(R.string.cloud_sync_status_synced),
                    if (p.dark) sahlGold else p.green,
                    if (p.dark) 0xFF1A3A2F.toInt() else p.greenSoft,
                )
            }
            val statusPill = SahlUi.label(this, statusText, p, 12f, bold = true, color = statusColor).apply {
                maxLines = 1
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = SahlUi.shape(statusBg, dp(12))
            }
            topRow.addView(statusPill, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT))
            card.addView(topRow, SahlUi.lp(bottom = dp(8)))

            if (cloudSync.lastSyncAt > 0L) {
                card.addView(SahlUi.label(
                    this,
                    getString(R.string.cloud_sync_last_fmt, Fmt.dateTime(this, cloudSync.lastSyncAt)),
                    p,
                    12.5f,
                    color = p.muted,
                ), SahlUi.lp(start = dp(4), bottom = dp(12)))
            }

            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val r = dp(22)
            val syncNowBtn = TextView(this).apply {
                text = getString(R.string.sync_now)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setTextColor(accentBtnText)
                background = SahlUi.ripple(SahlUi.shape(accent, r), accentBtnText, r)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    cloudSync.syncNow { changed, ok ->
                        renderAccountSyncCard()
                        val msg = when {
                            !ok && !cloudSync.isOnline() -> getString(R.string.cloud_sync_status_offline)
                            !ok -> getString(R.string.sync_failed)
                            changed -> getString(R.string.sync_done_updated)
                            else -> getString(R.string.sync_done_ok)
                        }
                        Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            val signOutBtn = TextView(this).apply {
                text = getString(R.string.cloud_sync_sign_out)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setTextColor(p.red)
                background = SahlUi.ripple(SahlUi.shape(android.graphics.Color.TRANSPARENT, r, dp(1), p.red), p.red, r)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    SahlUi.confirm(
                        this@SettingsActivity,
                        getString(R.string.cloud_sync_sign_out),
                        getString(R.string.cloud_sync_sign_out_msg),
                        getString(R.string.cloud_sync_sign_out),
                        danger = true,
                    ) {
                        cloudSync.signOut { renderAccountSyncCard() }
                    }
                }
            }
            btnRow.addView(syncNowBtn, SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(8)))
            btnRow.addView(signOutBtn, SahlUi.lp(0, WRAP_CONTENT, 1f))
            card.addView(btnRow, SahlUi.lp())
        }

        accountSyncCardBox.addView(card, SahlUi.lp())
        SahlUi.applyFont(accountSyncCardBox)
    }

    private fun startGoogleSignIn() {
        if (signingIn) return
        signingIn = true
        renderAccountSyncCard()
        cloudSync.signInWithGoogle(this) { ok, errorMessage ->
            signingIn = false
            if (isFinishing || isDestroyed) return@signInWithGoogle
            renderAccountSyncCard()
            if (ok) {
                Toast.makeText(this, R.string.cloud_sync_signed_in_msg, Toast.LENGTH_SHORT).show()
            } else if (!errorMessage.isNullOrBlank()) {
                SahlUi.dialog(this, getString(R.string.section_account_sync), errorMessage)
            }
        }
    }

    // ------------------------------------------------------------------ folder sync

    private fun renderSyncCard() {
        val connected = sync.isConnected
        syncStatusView.text = getString(if (connected) R.string.sync_status_connected else R.string.sync_status_disconnected)
        syncStatusView.setTextColor(if (connected) p.green else p.muted)

        syncMetaView.text = when {
            !connected -> ""
            sync.lastStatus == FolderSyncManager.Status.NO_ACCESS -> getString(R.string.sync_status_no_access)
            sync.lastStatus == FolderSyncManager.Status.ERROR -> getString(R.string.sync_status_error)
            else -> getString(R.string.sync_last_fmt, Fmt.dateTime(this, sync.lastSyncAt), sync.lastFileCount)
        }
        syncMetaView.visibility = if (connected) View.VISIBLE else View.GONE

        syncActionsBox.removeAllViews()
        if (!connected) {
            syncActionsBox.addView(SahlUi.pillButton(this, getString(R.string.sync_pick_folder), primary = true, p = p) {
                launchSaf(sync.pickFolderIntent(), REQ_SYNC_FOLDER)
            }, SahlUi.lp())
        } else {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(SahlUi.pillButton(this, getString(R.string.sync_now), primary = true, p = p) {
                sync.syncNow { changed, ok ->
                    renderSyncCard()
                    val msg = when {
                        !ok -> getString(R.string.sync_failed)
                        changed -> getString(R.string.sync_done_updated)
                        else -> getString(R.string.sync_done_ok)
                    }
                    SahlUi.dialog(this, getString(R.string.section_sync), msg)
                }
            }, SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(8)))
            row.addView(SahlUi.pillButton(this, getString(R.string.sync_change_folder), primary = false, p = p) {
                launchSaf(sync.pickFolderIntent(), REQ_SYNC_FOLDER)
            }, SahlUi.lp(0, WRAP_CONTENT, 1f))
            syncActionsBox.addView(row, SahlUi.lp(bottom = dp(8)))
            syncActionsBox.addView(SahlUi.pillButton(this, getString(R.string.sync_disconnect), primary = false, p = p, danger = true) {
                SahlUi.confirm(this, getString(R.string.sync_disconnect), getString(R.string.sync_disconnect_msg),
                    getString(R.string.sync_disconnect), danger = true) {
                    sync.disconnect()
                    renderSyncCard()
                }
            }, SahlUi.lp())
        }
        SahlUi.applyFont(syncActionsBox)
    }

    // ------------------------------------------------------------------ SAF results

    private fun openDocument(req: Int, mimes: Array<String>) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, mimes)
        }
        launchSaf(i, req)
    }

    @Suppress("DEPRECATION")
    private fun launchSaf(intent: Intent, req: Int) {
        runCatching { startActivityForResult(intent, req) }.onFailure {
            SahlUi.dialog(this, getString(R.string.settings), it.localizedMessage ?: "SAF unavailable")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_SYNC_FOLDER -> {
                if (sync.onFolderPicked(uri)) {
                    renderSyncCard()
                    toolsHub.refresh()
                    sync.syncNow { _, _ -> renderSyncCard() }
                }
            }
            REQ_TICKTICK_CSV -> importTickTick(uri)
            REQ_TICKTICK_HABITS -> importTickTickHabits(uri)
            REQ_EXPORT_BACKUP -> exportBackup(uri)
            REQ_IMPORT_BACKUP -> prepareImportBackup(uri)
        }
    }

    private fun readUriText(uri: Uri): String {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot open file")
        if (bytes.size.toLong() > TasksBackup.MAX_BYTES) throw IllegalStateException("File too large")
        return String(bytes, Charsets.UTF_8)
    }

    private fun importTickTick(uri: Uri) {
        repo.io({ db ->
            val csv = readUriText(uri)
            val res = TickTickImporter.import(csv, db.lists(), now = repo.stamp())
            db.applyTickTickImport(res)
            repo.refreshSurfaces(db)
            res
        }, { res ->
            sync.scheduleExport()
            cloudSync.onLocalWrite()
            SahlUi.dialog(this, getString(R.string.import_ticktick),
                getString(R.string.import_ticktick_done, res.tasks.size, res.checklistItems.size, res.newLists.size, res.unparsedRepeats))
        }, { err ->
            SahlUi.dialog(this, getString(R.string.import_ticktick),
                getString(R.string.import_ticktick_failed, err.message ?: ""))
        })
    }

    private var importingHabits = false
    private var habitImportProgress: android.app.Dialog? = null

    override fun onDestroy() {
        habitImportProgress?.dismiss()
        habitImportProgress = null
        super.onDestroy()
    }

    private fun importTickTickHabits(uri: Uri) {
        if (importingHabits) return
        importingHabits = true
        val progress = SahlUi.dialog(this, getString(R.string.import_ticktick_habits),
            getString(R.string.import_ticktick_habits_busy), actions = emptyList()).apply { setCancelable(false) }
        habitImportProgress = progress
        repo.io({ db ->
            val result = contentResolver.openInputStream(uri)?.use {
                TickTickHabitImporter.import(it, db, repo.stamp(), cacheDir = cacheDir)
            } ?: throw IllegalStateException("Cannot open workbook")
            repo.refreshSurfaces(db)
            result
        }, { result ->
            importingHabits = false
            progress.dismiss()
            habitImportProgress = null
            sync.scheduleExport()
            cloudSync.onLocalWrite()
            if (!isFinishing && !isDestroyed) SahlUi.dialog(this, getString(R.string.import_ticktick_habits),
                getString(R.string.import_ticktick_habits_done, result.habitsCreated, result.habitsUpdated,
                    result.logsImported, result.skippedRows))
        }, { err ->
            android.util.Log.w("TickTickHabitImport", "Workbook import failed", err)
            importingHabits = false
            progress.dismiss()
            habitImportProgress = null
            if (!isFinishing && !isDestroyed) SahlUi.dialog(this, getString(R.string.import_ticktick_habits),
                getString(R.string.import_ticktick_habits_failed, when {
                    err.message == "Workbook too large" -> "SIZE_LIMIT"
                    err is java.util.zip.ZipException -> "ZIP_INVALID (${err.javaClass.simpleName})"
                    err is org.xmlpull.v1.XmlPullParserException -> "XML_INVALID (${err.javaClass.simpleName})"
                    err is java.io.IOException -> "READ_FAILED (${err.javaClass.simpleName})"
                    else -> "WORKBOOK_INVALID (${err.javaClass.simpleName})"
                }))
        })
    }

    private fun exportBackup(uri: Uri) {
        val devId = sync.deviceId
        repo.io({ db ->
            val json = TasksBackup.export(db.snapshot(devId, System.currentTimeMillis(), includeTemplates = true))
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("Cannot write file")
        }, {
            SahlUi.dialog(this, getString(R.string.export_backup), getString(R.string.export_backup_done))
        }, {
            SahlUi.dialog(this, getString(R.string.export_backup), getString(R.string.export_backup_failed))
        })
    }

    private fun prepareImportBackup(uri: Uri) {
        repo.io({ _ ->
            val parsed = TasksBackup.parse(readUriText(uri))
            parsed to TasksBackup.summary(parsed)
        }, { (parsed, sum) ->
            SahlUi.confirm(
                this,
                getString(R.string.import_backup_confirm_title),
                getString(R.string.import_backup_confirm_msg, sum.lists, sum.tasks, sum.checklistItems),
                getString(R.string.restore),
                danger = true,
            ) {
                val devId = sync.deviceId
                repo.write({ db ->
                    val current = db.snapshot(devId, System.currentTimeMillis())
                    val plan = TasksBackup.restorePlan(parsed, current, repo.stamp())
                    db.applyAll(plan.lists, plan.tasks, plan.checklistItems, plan.habits, plan.habitLogs,
                        replaceTemplates = plan.taskTemplates, replaceFocusSessions = plan.focusSessions)
                }, {
                    SahlUi.dialog(this, getString(R.string.import_backup), getString(R.string.import_backup_done))
                })
            }
        }, { err ->
            SahlUi.dialog(this, getString(R.string.import_backup),
                getString(R.string.import_backup_failed, err.message ?: ""))
        })
    }
}

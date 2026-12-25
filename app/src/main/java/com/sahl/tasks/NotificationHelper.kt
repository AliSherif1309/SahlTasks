package com.sahl.tasks

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.view.View
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.content.pm.PackageManager
import java.time.Instant
import java.time.ZoneId

internal object NotificationHelper {
    const val EMERALD = 0xFF0B5D4B.toInt()
    const val GOLD = 0xFFF5C84C.toInt()
    const val AMBER = 0xFFF5C84C.toInt()
    const val URGENT = 0xFFD94B4B.toInt()
    enum class AlertTier { ROUTINE, TIME_SENSITIVE, URGENT }
    const val PERMISSION_REQUEST = 212
    const val PINNED_CHANNEL = "sahl_pinned_tasks"
    const val BRIEFING_CHANNEL = "sahl_daily_briefing"
    const val CAR_CHANNEL = "sahl_car_reminders"
    const val CAR_REPLY_KEY = "sahl_car_reply"
    const val CAR_TEST_TAG = "sahl_car_test"
    const val CAR_TEST_NOTIFICATION_ID = 7
    const val EXTRA_SHOWS_USER_INTERFACE = "android.support.action.showsUserInterface"
    private const val PIN_PREFIX = "pinned:"
    private const val PRESENTATION = "sahl_pin_presentation"

    fun briefingLines(context: Context, summary: MorningBriefingScheduler.Summary, showOverdueTitles: Boolean): List<String> =
        buildList {
            if (showOverdueTitles && summary.overdueTitles.isNotEmpty()) {
                summary.overdueTitles.forEach { add(context.getString(R.string.briefing_overdue_task, it)) }
            } else {
                add(context.getString(R.string.briefing_overdue_count, Fmt.number(context, summary.overdue)))
            }
            add(context.getString(R.string.briefing_tasks_count, Fmt.number(context, summary.todayCount)))
            addAll(summary.titles)
            add(context.getString(R.string.briefing_habits_count, Fmt.number(context, summary.habits)))
        }

    data class BriefingRow(val text: String, val dot: Int)
    data class BriefingCard(val rows: List<BriefingRow>, val overflow: Int)

    fun briefingCard(context: Context, summary: MorningBriefingScheduler.Summary, showOverdueTitles: Boolean): BriefingCard {
        val overdueRows = if (showOverdueTitles && summary.overdueTitles.isNotEmpty()) {
            summary.overdueTitles.map { BriefingRow(context.getString(R.string.briefing_overdue_task, it), R.drawable.dot_sahl_coral) }
        } else {
            listOf(BriefingRow(context.getString(R.string.briefing_overdue_count, Fmt.number(context, summary.overdue)), R.drawable.dot_sahl_coral))
        }
        val todayRows = summary.titles.map { BriefingRow(it, R.drawable.dot_sahl_emerald) }
        val maxOverdueRows = if (!showOverdueTitles || todayRows.isEmpty()) 4
        else minOf(overdueRows.size, (4 - todayRows.size).coerceAtLeast(2))
        val visibleTasks = (overdueRows.take(maxOverdueRows) + todayRows).take(4)
        val totalTasks = overdueRows.size + todayRows.size
        return BriefingCard(
            visibleTasks + BriefingRow(
                context.getString(R.string.briefing_habits_count, Fmt.number(context, summary.habits)),
                R.drawable.dot_sahl_gold,
            ),
            (totalTasks - visibleTasks.size).coerceAtLeast(0),
        )
    }

    private fun card(context: Context, layout: Int, title: String, body: String): RemoteViews =
        RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.sahl_notif_title, title)
            setTextViewText(R.id.sahl_notif_subtitle, body)
            setViewVisibility(R.id.sahl_notif_subtitle, View.VISIBLE)
        }

    private fun decorate(context: Context, builder: Notification.Builder, title: String, body: String,
        expanded: RemoteViews): Notification.Builder = builder
        .setSmallIcon(R.drawable.ic_sahl_notif)
        .setColor(GOLD)
        .setContentTitle(title).setContentText(body)
        .setStyle(Notification.DecoratedCustomViewStyle())
        .setCustomContentView(card(context, R.layout.sahl_notif_collapsed, title, body))
        .setCustomBigContentView(expanded)

    fun alert(context: Context, builder: Notification.Builder, title: String, body: String,
        vararg actions: Notification.Action): Notification.Builder {
        val expanded = card(context, R.layout.sahl_notif_expanded_alert, title, body)
        actions.forEach { builder.addAction(it) }
        return decorate(context, builder, title, body, expanded)
    }

    internal fun resolveTaskTier(task: Task, todayEpochDay: Long, nowMinuteOfDay: Int): AlertTier {
        val dueDay = task.dueDateEpochDay
        val isOverdue = dueDay != null && (
            dueDay < todayEpochDay ||
                (dueDay == todayEpochDay && task.dueTimeMin != null && task.dueTimeMin < nowMinuteOfDay && task.priority >= 3)
            )
        return when {
            isOverdue -> AlertTier.URGENT
            task.priority >= 3 ||
                (task.priority >= 2 && (task.dueTimeMin != null || task.prayerAnchor.isNotEmpty())) ||
                task.constantAlertIntervalMin > 0 -> AlertTier.TIME_SENSITIVE
            else -> AlertTier.ROUTINE
        }
    }

    fun taskAlert(
        context: Context,
        builder: Notification.Builder,
        task: Task,
        todayEpochDay: Long,
        nowMinuteOfDay: Int,
        vararg actions: Notification.Action,
    ): Notification.Builder {
        val tier = resolveTaskTier(task, todayEpochDay, nowMinuteOfDay)
        val reminderChannelLabel = context.getString(R.string.reminder_channel)
        if (tier == AlertTier.ROUTINE) {
            return alert(context, builder, task.title, reminderChannelLabel, *actions)
        }
        val isUrgent = tier == AlertTier.URGENT
        val accent = if (isUrgent) URGENT else AMBER
        val badge = when {
            isUrgent -> context.getString(R.string.notif_overdue_badge)
            task.priority >= 3 -> context.getString(R.string.notif_priority_high_badge)
            else -> context.getString(R.string.notif_timed_badge)
        }
        val subtitle = buildTaskSubtitle(context, task, todayEpochDay, reminderChannelLabel)
        actions.forEach { builder.addAction(it) }
        builder.setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(accent)
            .setContentTitle(task.title)
            .setContentText("$badge · $subtitle")
        runCatching {
            val bgRes = if (isUrgent) R.drawable.bg_sahl_notif_urgent else R.drawable.bg_sahl_notif_amber
            val badgeBgRes = if (isUrgent) R.drawable.bg_sahl_notif_badge_urgent else R.drawable.bg_sahl_notif_badge_amber
            val badgeColor = if (isUrgent) 0xFFFF9E9E.toInt() else 0xFFFFD56B.toInt()
            val subColor = if (isUrgent) 0xFFD6C4C7.toInt() else 0xD9FFFFFF.toInt()
            fun buildPriorityRv(layoutRes: Int): RemoteViews = RemoteViews(context.packageName, layoutRes).apply {
                setInt(R.id.sahl_notif_root, "setBackgroundResource", bgRes)
                setInt(R.id.sahl_notif_badge, "setBackgroundResource", badgeBgRes)
                setTextColor(R.id.sahl_notif_badge, badgeColor)
                setTextViewText(R.id.sahl_notif_badge, badge)
                setTextViewText(R.id.sahl_notif_title, task.title)
                setTextColor(R.id.sahl_notif_subtitle, subColor)
                setTextViewText(R.id.sahl_notif_subtitle, subtitle)
            }
            val collapsed = buildPriorityRv(R.layout.sahl_notif_priority_collapsed)
            val expanded = buildPriorityRv(R.layout.sahl_notif_priority_expanded)
            builder.setStyle(Notification.DecoratedCustomViewStyle())
                .setCustomContentView(collapsed)
                .setCustomBigContentView(expanded)
        }
        return builder
    }

    internal fun buildTaskSubtitle(context: Context, task: Task, todayEpochDay: Long, fallback: String): String {
        val dueDay = task.dueDateEpochDay
        val dateStr = dueDay?.let { Fmt.date(context, it) }
        val timeStr = task.dueTimeMin?.let { Fmt.time(context, it) }
        return when {
            dateStr != null && timeStr != null -> context.getString(R.string.pin_due_time, dateStr, timeStr)
            timeStr != null -> timeStr
            dateStr != null -> dateStr
            task.prayerAnchor.isNotEmpty() -> context.getString(R.string.prayer_anchor)
            dueDay != null && dueDay < todayEpochDay -> context.getString(R.string.overdue)
            else -> fallback
        }
    }

    fun ensureCarChannel(context: Context, manager: NotificationManager) {
        val localized = SahlUi.localize(context)
        manager.createNotificationChannel(NotificationChannel(
            CAR_CHANNEL, localized.getString(R.string.car_notif_channel), NotificationManager.IMPORTANCE_HIGH,
        ).apply { enableVibration(true) })
    }

    fun carMarkReadIntent(context: Context, requestCode: Int, dataUri: android.net.Uri?, tag: String, notifId: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, TaskReminderReceiver::class.java).apply {
                action = TaskReminderReceiver.CAR_MARK_AS_READ
                data = dataUri
                putExtra(TaskReminderReceiver.EXTRA_CAR_NOTIF_TAG, tag)
                putExtra(TaskReminderReceiver.EXTRA_CAR_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun carReplyIntent(
        context: Context,
        requestCode: Int,
        dataUri: android.net.Uri?,
        itemType: String,
        tag: String,
        notifId: Int,
        epochDay: Long? = null,
    ): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, TaskReminderReceiver::class.java).apply {
                action = TaskReminderReceiver.CAR_REPLY
                data = dataUri
                putExtra(TaskReminderReceiver.EXTRA_CAR_ITEM_TYPE, itemType)
                putExtra(TaskReminderReceiver.EXTRA_CAR_NOTIF_TAG, tag)
                putExtra(TaskReminderReceiver.EXTRA_CAR_NOTIF_ID, notifId)
                if (epochDay != null) putExtra(TaskReminderReceiver.EXTRA_EPOCH_DAY, epochDay)
            },
            flags,
        )
    }

    fun buildCarReminderNotification(
        context: Context,
        title: String,
        body: String,
        markReadIntent: PendingIntent,
        replyIntent: PendingIntent,
        contentIntent: PendingIntent? = null,
        whenMs: Long = System.currentTimeMillis(),
    ): Notification {
        val localized = SahlUi.localize(context)
        val senderName = localized.getString(R.string.car_notif_sender)
        val messageText = if (body.isNotBlank()) "$title — $body" else title
        val builder = Notification.Builder(localized, CAR_CHANNEL)
            .setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(GOLD)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentTitle(title)
            .setContentText(body)
            .setWhen(whenMs)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        if (contentIntent != null) builder.setContentIntent(contentIntent)

        val style = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val sender = Person.Builder().setName(senderName).build()
            Notification.MessagingStyle(sender)
                .setConversationTitle(title)
                .addMessage(messageText, whenMs, sender)
        } else {
            @Suppress("DEPRECATION")
            Notification.MessagingStyle(senderName)
                .setConversationTitle(title)
                .addMessage(messageText, whenMs, senderName)
        }
        builder.setStyle(style)

        val noUiExtras = Bundle().apply { putBoolean(EXTRA_SHOWS_USER_INTERFACE, false) }
        val markReadAction = Notification.Action.Builder(
            null,
            localized.getString(R.string.car_action_mark_read),
            markReadIntent,
        ).apply {
            addExtras(noUiExtras)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
            }
        }.build()

        val remoteInput = RemoteInput.Builder(CAR_REPLY_KEY)
            .setLabel(localized.getString(R.string.car_action_reply_hint))
            .build()
        val replyAction = Notification.Action.Builder(
            null,
            localized.getString(R.string.car_action_reply),
            replyIntent,
        ).addRemoteInput(remoteInput).apply {
            addExtras(noUiExtras)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            }
        }.build()

        return builder
            .addAction(markReadAction)
            .addAction(replyAction)
            .build()
    }

    fun postTestCarAlert(context: Context): Boolean {
        if (!CarConnectionDetector.shouldUseCarNotification(context, isTest = true)) return false
        if (!TaskScheduler.canNotify(context)) return false
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        ensureCarChannel(localized, manager)
        val now = java.time.LocalTime.now()
        val nowTime = Fmt.time(localized, now.hour * 60 + now.minute)
        val title = localized.getString(R.string.car_test_title)
        val body = localized.getString(R.string.car_test_body, nowTime)
        val markRead = carMarkReadIntent(context, CAR_TEST_NOTIFICATION_ID * 10 + 1, null, CAR_TEST_TAG, CAR_TEST_NOTIFICATION_ID)
        val reply = carReplyIntent(context, CAR_TEST_NOTIFICATION_ID * 10 + 2, null, "test", CAR_TEST_TAG, CAR_TEST_NOTIFICATION_ID)
        val openApp = PendingIntent.getActivity(
            context, CAR_TEST_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = buildCarReminderNotification(localized, title, body, markRead, reply, openApp)
        return try {
            manager.notify(CAR_TEST_TAG, CAR_TEST_NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun briefing(context: Context, builder: Notification.Builder, title: String,
        summary: MorningBriefingScheduler.Summary, showOverdueTitles: Boolean): Notification.Builder {
        val body = context.getString(R.string.briefing_tasks_count, Fmt.number(context, summary.todayCount))
        val expanded = card(context, R.layout.sahl_notif_expanded_briefing, title, body)
        val rows = intArrayOf(R.id.sahl_notif_row_1, R.id.sahl_notif_row_2, R.id.sahl_notif_row_3, R.id.sahl_notif_row_4, R.id.sahl_notif_row_5)
        val dots = intArrayOf(R.id.sahl_notif_dot_1, R.id.sahl_notif_dot_2, R.id.sahl_notif_dot_3, R.id.sahl_notif_dot_4, R.id.sahl_notif_dot_5)
        val items = intArrayOf(R.id.sahl_notif_item_1, R.id.sahl_notif_item_2, R.id.sahl_notif_item_3, R.id.sahl_notif_item_4, R.id.sahl_notif_item_5)
        val model = briefingCard(context, summary, showOverdueTitles)
        model.rows.forEachIndexed { i, row ->
            expanded.setViewVisibility(rows[i], View.VISIBLE)
            expanded.setImageViewResource(dots[i], row.dot)
            expanded.setTextViewText(items[i], row.text)
        }
        if (model.overflow > 0) {
            expanded.setViewVisibility(R.id.sahl_notif_overflow, View.VISIBLE)
            expanded.setTextViewText(R.id.sahl_notif_overflow, context.getString(R.string.briefing_more, Fmt.number(context, model.overflow)))
        }
        return decorate(context, builder, title, body, expanded)
    }

    private const val FOCUS_RUNNING_CHANNEL = "sahl_focus_running"
    private const val FOCUS_COMPLETE_CHANNEL = "sahl_focus_complete"
    private const val FOCUS_RUNNING_ID = 3
    private const val FOCUS_COMPLETE_ID = 4

    private fun openFocus(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, FocusActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun showOngoingFocus(context: Context, session: FocusTimer.Session, remaining: Long, taskTitle: String?) {
        if (!TaskScheduler.canNotify(context)) return
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            FOCUS_RUNNING_CHANNEL, localized.getString(R.string.focus_title), NotificationManager.IMPORTANCE_LOW,
        ))
        val title = localized.getString(if (session.isBreak) R.string.focus_break_running else R.string.focus_running)
        val body = taskTitle ?: localized.getString(if (session.isBreak) R.string.focus_break else R.string.focus_title)
        val pause = Notification.Action.Builder(null, localized.getString(R.string.focus_pause),
            FocusTimer.action(context, FocusTimer.PAUSE, session.id)).build()
        val stop = Notification.Action.Builder(null, localized.getString(R.string.focus_stop),
            FocusTimer.action(context, FocusTimer.STOP, session.id)).build()
        val expanded = card(localized, R.layout.sahl_notif_expanded_live, title, body)
        expanded.setViewVisibility(R.id.sahl_notif_chronometer, View.VISIBLE)
        val chronoBase = if (session.isStopwatch) SystemClock.elapsedRealtime() - remaining.coerceAtLeast(0)
        else SystemClock.elapsedRealtime() + remaining.coerceAtLeast(0)
        val wallWhen = if (session.isStopwatch) System.currentTimeMillis() - remaining.coerceAtLeast(0)
        else System.currentTimeMillis() + remaining.coerceAtLeast(0)
        expanded.setChronometer(R.id.sahl_notif_chronometer, chronoBase, null, true)
        expanded.setChronometerCountDown(R.id.sahl_notif_chronometer, !session.isStopwatch)
        val notification = decorate(localized, Notification.Builder(localized, FOCUS_RUNNING_CHANNEL), title, body, expanded)
            .setWhen(wallWhen)
            .setUsesChronometer(true)
            .setChronometerCountDown(!session.isStopwatch)
            .setShowWhen(true)
            .setContentIntent(openFocus(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(pause)
            .addAction(stop)
            .build()
        try { manager.notify(FOCUS_RUNNING_ID, notification) } catch (_: SecurityException) { }
    }

    fun showFocusCompletion(context: Context, isBreak: Boolean) {
        if (!TaskScheduler.canNotify(context)) return
        val localized = SahlUi.localize(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            FOCUS_COMPLETE_CHANNEL, localized.getString(R.string.focus_completion_channel), NotificationManager.IMPORTANCE_DEFAULT,
        ))
        val title = localized.getString(if (isBreak) R.string.focus_break_finished else R.string.focus_finished)
        val body = localized.getString(if (isBreak) R.string.focus_break else R.string.focus_title)
        val notification = alert(localized, Notification.Builder(localized, FOCUS_COMPLETE_CHANNEL), title, body)
            .setContentIntent(openFocus(context))
            .setAutoCancel(true)
            .build()
        try { manager.notify(FOCUS_COMPLETE_ID, notification) } catch (_: SecurityException) { }
    }

    fun clearOngoingFocus(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(FOCUS_RUNNING_ID)

    fun clearFocusCompletion(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(FOCUS_COMPLETE_ID)

    fun requestPermission(activity: Activity, requestCode: Int): Boolean {
        if (Build.VERSION.SDK_INT < 33 ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return false
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), requestCode)
        return true
    }

    private const val STATUS_BAR_PREFS = "sahl_status_bar"
    private const val STATUS_BAR_ENABLED = "enabled"
    const val STATUS_BAR_ID = 5

    fun statusBarEnabled(context: Context): Boolean =
        context.getSharedPreferences(STATUS_BAR_PREFS, Context.MODE_PRIVATE).getBoolean(STATUS_BAR_ENABLED, false)

    fun setStatusBarEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(STATUS_BAR_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(STATUS_BAR_ENABLED, enabled).apply()
        if (!enabled) context.getSystemService(NotificationManager::class.java).cancel(STATUS_BAR_ID)
        TaskScheduler.requestRefresh(context)
    }

    private const val CORAL_TEXT = 0xFFFF9B93.toInt()
    private const val MUTED_WHITE = 0xB3FFFFFF.toInt()

    internal fun statusBarDueBadge(localized: Context, task: Task, today: Long): Pair<String, Int> {
        val dueDay = task.dueDateEpochDay
        return when {
            dueDay != null && dueDay < today -> {
                val daysLate = (today - dueDay).toInt()
                val label = if (daysLate == 1) localized.getString(R.string.yesterday)
                else localized.getString(R.string.status_bar_days_late, Fmt.number(localized, daysLate))
                label to CORAL_TEXT
            }
            task.dueTimeMin != null -> Fmt.time(localized, task.dueTimeMin) to GOLD
            task.prayerAnchor.isNotEmpty() -> localized.getString(R.string.prayer_anchor) to GOLD
            else -> localized.getString(R.string.today) to MUTED_WHITE
        }
    }

    private fun statusBarCheckIcon(task: Task, today: Long): Int = when {
        task.dueDateEpochDay != null && task.dueDateEpochDay < today -> R.drawable.ic_notif_check_coral
        task.priority >= 3 || task.dueTimeMin != null || task.prayerAnchor.isNotEmpty() -> R.drawable.ic_notif_check_gold
        else -> R.drawable.ic_notif_check_mint
    }

    private fun openFocusForTask(context: Context, taskId: String?): PendingIntent = PendingIntent.getActivity(
        context, STATUS_BAR_ID + 2,
        Intent(context, FocusActivity::class.java).apply {
            if (taskId != null) putExtra(FocusActivity.EXTRA_TASK_ID, taskId)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Counts tasks completed today whose due date belongs to Today/Overdue (excluding undated Inbox and future tasks). */
    internal fun statusBarDoneTodayCount(
        allTasks: List<Task>,
        today: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val startOfTodayMs = java.time.LocalDate.ofEpochDay(today).atStartOfDay(zone).toInstant().toEpochMilli()
        val startOfTomorrowMs = java.time.LocalDate.ofEpochDay(today + 1).atStartOfDay(zone).toInstant().toEpochMilli()
        return allTasks.count { task ->
            task.isCompleted &&
                task.trashedAt == 0L &&
                task.deletedAt == 0L &&
                task.completedAt >= startOfTodayMs &&
                task.completedAt < startOfTomorrowMs &&
                task.dueDateEpochDay != null &&
                task.dueDateEpochDay <= today
        }
    }

    /** Orders Today/Digest items so due-today (and recurring) tasks are never buried under overdue backlog. */
    internal fun prioritizeTodayDigestTasks(
        openTasks: List<Task>,
        today: Long,
        overdueOrder: OverdueSortOrder = OverdueSortOrder.CLOSEST_FIRST,
    ): List<Task> {
        val visible = openTasks.filter { TaskRules.isVisibleIn(it, SmartView.TODAY, null, today) }
        val todayComparator = compareByDescending<Task> { it.isPinnedToTop }
            .thenByDescending { it.recurrenceRule.isNotEmpty() }
            .thenBy { it.dueTimeMin ?: Int.MAX_VALUE }
            .thenByDescending { it.priority }
            .thenBy { it.sortOrder }
        val dueToday = visible.filter { it.dueDateEpochDay == today }.sortedWith(todayComparator)
        val overdue = visible.filter { (it.dueDateEpochDay ?: today) < today }
            .sortedWith(TaskRules.overdueComparator(overdueOrder))
        return dueToday + overdue
    }

    fun refreshStatusBar(
        context: Context,
        openTasks: List<Task>,
        today: Long,
        force: Boolean = false,
        completedToday: Int = 0,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!statusBarEnabled(context) || !TaskScheduler.canNotify(context)) {
            manager.cancel(STATUS_BAR_ID)
            return
        }
        val localized = SahlUi.localize(context)
        manager.createNotificationChannel(NotificationChannel(
            PINNED_CHANNEL, localized.getString(R.string.pin_channel), NotificationManager.IMPORTANCE_LOW,
        ))
        val overdueOrder = SahlUi.overdueSortOrderPref(context)
        val dueToday = prioritizeTodayDigestTasks(openTasks, today, overdueOrder)
        val overdueCount = dueToday.count { (it.dueDateEpochDay ?: today) < today }
        val todayOnlyCount = dueToday.size - overdueCount
        val doneToday = completedToday.coerceAtLeast(0)
        val title = when {
            dueToday.isEmpty() -> localized.getString(R.string.status_bar_clear)
            overdueCount > 0 -> localized.getString(
                R.string.status_bar_summary_overdue,
                Fmt.number(localized, todayOnlyCount),
                Fmt.number(localized, overdueCount),
            )
            else -> localized.getString(R.string.status_bar_summary, Fmt.number(localized, todayOnlyCount))
        }
        val topTasks = dueToday.take(3)
        val body = topTasks.firstOrNull()?.title ?: localized.getString(R.string.status_bar_tap_add)
        val taskSig = topTasks.joinToString("|") {
            "${it.id}:${it.title}:${it.dueDateEpochDay}:${it.dueTimeMin}:${it.priority}:${it.prayerAnchor}"
        }
        val presentation = "statusbar2:${localized.resources.configuration.locales.toLanguageTags()}:${overdueOrder.name}:$today:$doneToday:$overdueCount:$todayOnlyCount:${dueToday.size}:$taskSig"
        if (!force) {
            val existing = manager.activeNotifications.firstOrNull { it.id == STATUS_BAR_ID && it.tag == null }?.notification?.extras
            if (existing != null && existing.getCharSequence(Notification.EXTRA_TITLE) == title &&
                existing.getCharSequence(Notification.EXTRA_TEXT) == body &&
                existing.getString(PRESENTATION) == presentation) return
        }

        val overduePill = if (overdueCount > 0) localized.getString(R.string.status_bar_pill_overdue, Fmt.number(localized, overdueCount)) else null
        val todayPill = if (todayOnlyCount > 0) localized.getString(R.string.status_bar_pill_today, Fmt.number(localized, todayOnlyCount)) else null
        val totalScope = doneToday + dueToday.size
        val progressPct = if (totalScope > 0) ((doneToday * 100) / totalScope).coerceIn(0, 100) else 0

        val collapsed = RemoteViews(localized.packageName, R.layout.sahl_notif_statusbar_collapsed).apply {
            if (overduePill != null) {
                setViewVisibility(R.id.sahl_sb_pill_overdue, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_pill_overdue, overduePill)
            }
            if (todayPill != null) {
                setViewVisibility(R.id.sahl_sb_pill_today, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_pill_today, todayPill)
            }
            if (dueToday.isEmpty()) {
                setViewVisibility(R.id.sahl_sb_pill_clear, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_pill_clear, localized.getString(R.string.status_bar_clear))
            }
            if (doneToday > 0) {
                setViewVisibility(R.id.sahl_sb_done_count, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_done_count, localized.getString(R.string.status_bar_done_count, Fmt.number(localized, doneToday)))
            } else {
                setViewVisibility(R.id.sahl_sb_done_count, View.GONE)
            }
            val first = topTasks.firstOrNull()
            if (first != null) {
                val isOverdue = (first.dueDateEpochDay ?: today) < today
                setImageViewResource(R.id.sahl_sb_next_dot, when {
                    isOverdue -> R.drawable.dot_sahl_coral
                    first.priority >= 3 -> R.drawable.dot_sahl_gold
                    else -> R.drawable.dot_sahl_emerald
                })
                setTextViewText(R.id.sahl_sb_next_title, first.title)
                val (dueLabel, dueColor) = statusBarDueBadge(localized, first, today)
                setViewVisibility(R.id.sahl_sb_next_due, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_next_due, dueLabel)
                setTextColor(R.id.sahl_sb_next_due, dueColor)
            } else {
                setImageViewResource(R.id.sahl_sb_next_dot, R.drawable.dot_sahl_emerald)
                setTextViewText(R.id.sahl_sb_next_title, localized.getString(R.string.status_bar_tap_add))
            }
        }

        val expanded = RemoteViews(localized.packageName, R.layout.sahl_notif_statusbar_expanded).apply {
            if (overduePill != null) {
                setViewVisibility(R.id.sahl_sb_pill_overdue, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_pill_overdue, overduePill)
            }
            if (todayPill != null) {
                setViewVisibility(R.id.sahl_sb_pill_today, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_pill_today, todayPill)
            }
            if (dueToday.isEmpty()) {
                setViewVisibility(R.id.sahl_sb_pill_clear, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_pill_clear, localized.getString(R.string.status_bar_clear))
            }
            if (totalScope > 0) {
                setViewVisibility(R.id.sahl_sb_progress, View.VISIBLE)
                setProgressBar(R.id.sahl_sb_progress, 100, progressPct, false)
                if (doneToday > 0) {
                    setViewVisibility(R.id.sahl_sb_progress_label, View.VISIBLE)
                    setTextViewText(
                        R.id.sahl_sb_progress_label,
                        localized.getString(
                            R.string.status_bar_progress_fmt,
                            Fmt.number(localized, doneToday),
                            Fmt.number(localized, totalScope),
                        ),
                    )
                } else {
                    setViewVisibility(R.id.sahl_sb_progress_label, View.GONE)
                }
            }
            if (topTasks.isEmpty()) {
                setViewVisibility(R.id.sahl_sb_empty_row, View.VISIBLE)
                setTextViewText(R.id.sahl_sb_empty_text, localized.getString(R.string.status_bar_tap_add))
            } else {
                val rows = intArrayOf(R.id.sahl_sb_row_1, R.id.sahl_sb_row_2, R.id.sahl_sb_row_3)
                val divs = intArrayOf(0, R.id.sahl_sb_div_2, R.id.sahl_sb_div_3)
                val checks = intArrayOf(R.id.sahl_sb_check_1, R.id.sahl_sb_check_2, R.id.sahl_sb_check_3)
                val titles = intArrayOf(R.id.sahl_sb_title_1, R.id.sahl_sb_title_2, R.id.sahl_sb_title_3)
                val dues = intArrayOf(R.id.sahl_sb_due_1, R.id.sahl_sb_due_2, R.id.sahl_sb_due_3)
                topTasks.forEachIndexed { idx, task ->
                    if (idx > 0) setViewVisibility(divs[idx], View.VISIBLE)
                    setViewVisibility(rows[idx], View.VISIBLE)
                    setImageViewResource(checks[idx], statusBarCheckIcon(task, today))
                    setOnClickPendingIntent(checks[idx], TaskScheduler.completeBroadcast(context, task.id))
                    setTextViewText(titles[idx], task.title)
                    setOnClickPendingIntent(titles[idx], TaskScheduler.detail(context, task.id))
                    val (dueLabel, dueColor) = statusBarDueBadge(localized, task, today)
                    setTextViewText(dues[idx], dueLabel)
                    setTextColor(dues[idx], dueColor)
                }
                val overflow = (dueToday.size - topTasks.size).coerceAtLeast(0)
                if (overflow > 0) {
                    setViewVisibility(R.id.sahl_sb_more, View.VISIBLE)
                    setTextViewText(R.id.sahl_sb_more, localized.getString(R.string.status_bar_more, Fmt.number(localized, overflow)))
                }
            }
        }

        val openToday = PendingIntent.getActivity(
            context, STATUS_BAR_ID,
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_TODAY)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val quickAdd = PendingIntent.getActivity(
            context, STATUS_BAR_ID + 1,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_QUICK_ADD, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val addAction = Notification.Action.Builder(null, localized.getString(R.string.add_task), quickAdd).build()
        val focusAction = Notification.Action.Builder(
            null, localized.getString(R.string.focus_title),
            openFocusForTask(context, topTasks.firstOrNull()?.id),
        ).build()
        val hideAction = Notification.Action.Builder(
            null, localized.getString(R.string.status_bar_hide),
            TaskScheduler.statusBarBroadcast(context, TaskReminderReceiver.HIDE_STATUS_BAR),
        ).build()
        val notification = Notification.Builder(localized, PINNED_CHANNEL)
            .setSmallIcon(R.drawable.ic_sahl_notif)
            .setColor(GOLD)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(collapsed)
            .setCustomBigContentView(expanded)
            .addAction(addAction)
            .addAction(focusAction)
            .addAction(hideAction)
            .setContentIntent(openToday)
            .setDeleteIntent(TaskScheduler.statusBarBroadcast(context, TaskReminderReceiver.STATUS_BAR_DISMISSED))
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addExtras(Bundle().apply { putString(PRESENTATION, presentation) })
            .build()
        notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
        try { manager.notify(STATUS_BAR_ID, notification) } catch (_: SecurityException) { }
    }

    fun refreshPinned(
        context: Context,
        openTasks: List<Task>,
        prayerDue: Map<String, Long?>,
        forceTaskId: String? = null,
        today: Long = Fmt.today(),
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val pinned = openTasks.filter { it.isPinnedNotification }.associateBy { PIN_PREFIX + it.id }
        val active = manager.activeNotifications.filter { it.id == 0 && it.tag?.startsWith(PIN_PREFIX) == true }
            .associateBy { it.tag }
        (active.keys - pinned.keys).forEach { manager.cancel(it, 0) }
        if (pinned.isEmpty() || !TaskScheduler.canNotify(context)) return

        val localized = SahlUi.localize(context)
        manager.createNotificationChannel(NotificationChannel(
            PINNED_CHANNEL, localized.getString(R.string.pin_channel), NotificationManager.IMPORTANCE_LOW,
        ))
        for ((tag, task) in pinned) {
            val due = task.dueDateEpochDay?.let { day ->
                val date = Fmt.date(localized, day, today)
                val prayerTime = prayerDue[task.id]?.let {
                    Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime().let { t -> t.hour * 60 + t.minute }
                }
                val time = prayerTime ?: task.dueTimeMin
                if (time != null) localized.getString(R.string.pin_due_time, date, Fmt.time(localized, time))
                else if (task.prayerAnchor.isNotEmpty())
                    localized.getString(R.string.pin_due_time, date, localized.getString(R.string.prayer_anchor))
                else date
            } ?: localized.getString(R.string.no_date)
            val presentation = "signature:${localized.resources.configuration.locales.toLanguageTags()}:$today"
            val existing = active[tag]?.notification?.extras
            if (forceTaskId != task.id && existing != null &&
                existing.getCharSequence(Notification.EXTRA_TITLE) == task.title &&
                existing.getCharSequence(Notification.EXTRA_TEXT) == due &&
                existing.getString(PRESENTATION) == presentation) continue
            val notification = alert(localized, Notification.Builder(localized, PINNED_CHANNEL), task.title, due,
                TaskScheduler.action(localized, task.id, TaskReminderReceiver.COMPLETE, R.string.notification_done),
                TaskScheduler.action(localized, task.id, TaskReminderReceiver.SNOOZE_15, R.string.snooze_15),
                TaskScheduler.action(localized, task.id, TaskReminderReceiver.UNPIN, R.string.notification_unpin))
                .setContentIntent(TaskScheduler.detail(context, task.id))
                .setDeleteIntent(TaskScheduler.pinnedDismissed(context, task.id))
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addExtras(Bundle().apply { putString(PRESENTATION, presentation) })
                .build()
            notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            try { manager.notify(tag, 0, notification) } catch (_: SecurityException) { }
        }
    }
}

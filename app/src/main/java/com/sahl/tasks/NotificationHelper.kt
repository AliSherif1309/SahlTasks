package com.sahl.tasks

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
    const val PERMISSION_REQUEST = 212
    const val PINNED_CHANNEL = "sahl_pinned_tasks"
    const val BRIEFING_CHANNEL = "sahl_daily_briefing"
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
        val tasks = buildList {
            if (showOverdueTitles && summary.overdueTitles.isNotEmpty()) {
                summary.overdueTitles.forEach { add(BriefingRow(context.getString(R.string.briefing_overdue_task, it), R.drawable.dot_sahl_coral)) }
            } else {
                add(BriefingRow(context.getString(R.string.briefing_overdue_count, Fmt.number(context, summary.overdue)), R.drawable.dot_sahl_coral))
            }
            summary.titles.forEach { add(BriefingRow(it, R.drawable.dot_sahl_emerald)) }
        }
        return BriefingCard(tasks.take(4) + BriefingRow(context.getString(R.string.briefing_habits_count,
            Fmt.number(context, summary.habits)), R.drawable.dot_sahl_gold), (tasks.size - 4).coerceAtLeast(0))
    }

    private fun card(context: Context, layout: Int, title: String, body: String): RemoteViews =
        RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.sahl_notif_title, title)
            setTextViewText(R.id.sahl_notif_subtitle, body)
            setViewVisibility(R.id.sahl_notif_subtitle, View.VISIBLE)
        }

    private fun decorate(context: Context, builder: Notification.Builder, title: String, body: String,
        expanded: RemoteViews): Notification.Builder = builder
        .setSmallIcon(R.drawable.ic_stat_sahl_tasks)
        .setColor(0xFF0D9488.toInt())
        .setContentTitle(title).setContentText(body)
        .setStyle(Notification.DecoratedCustomViewStyle())
        .setCustomContentView(card(context, R.layout.sahl_notif_collapsed, title, body))
        .setCustomBigContentView(expanded)

    fun alert(context: Context, builder: Notification.Builder, title: String, body: String,
        vararg actions: Notification.Action): Notification.Builder {
        val expanded = card(context, R.layout.sahl_notif_expanded_alert, title, body)
        val ids = intArrayOf(R.id.sahl_notif_action_1, R.id.sahl_notif_action_2, R.id.sahl_notif_action_3)
        if (actions.isNotEmpty()) expanded.setViewVisibility(R.id.sahl_notif_actions, View.VISIBLE)
        actions.take(ids.size).forEachIndexed { i, action ->
            expanded.setViewVisibility(ids[i], View.VISIBLE)
            expanded.setTextViewText(ids[i], action.title)
            expanded.setOnClickPendingIntent(ids[i], action.actionIntent)
            builder.addAction(action)
        }
        return decorate(context, builder, title, body, expanded)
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
        expanded.setChronometer(R.id.sahl_notif_chronometer, SystemClock.elapsedRealtime() + remaining.coerceAtLeast(0), null, true)
        expanded.setChronometerCountDown(R.id.sahl_notif_chronometer, true)
        expanded.setViewVisibility(R.id.sahl_notif_actions, View.VISIBLE)
        listOf(R.id.sahl_notif_action_1 to pause, R.id.sahl_notif_action_2 to stop).forEach { (id, action) ->
            expanded.setViewVisibility(id, View.VISIBLE)
            expanded.setTextViewText(id, action.title)
            expanded.setOnClickPendingIntent(id, action.actionIntent)
        }
        val notification = decorate(localized, Notification.Builder(localized, FOCUS_RUNNING_CHANNEL), title, body, expanded)
            .setWhen(System.currentTimeMillis() + remaining.coerceAtLeast(0))
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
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

    fun refreshPinned(context: Context, openTasks: List<Task>, prayerDue: Map<String, Long?>) {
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
                val date = Fmt.date(localized, day)
                val prayerTime = prayerDue[task.id]?.let {
                    Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime().let { t -> t.hour * 60 + t.minute }
                }
                val time = prayerTime ?: task.dueTimeMin
                if (time != null) localized.getString(R.string.pin_due_time, date, Fmt.time(localized, time))
                else if (task.prayerAnchor.isNotEmpty())
                    localized.getString(R.string.pin_due_time, date, localized.getString(R.string.prayer_anchor))
                else date
            } ?: localized.getString(R.string.no_date)
            val presentation = "signature:" + localized.resources.configuration.locales.toLanguageTags()
            val existing = active[tag]?.notification?.extras
            if (existing != null && existing.getCharSequence(Notification.EXTRA_TITLE) == task.title &&
                existing.getCharSequence(Notification.EXTRA_TEXT) == due &&
                existing.getString(PRESENTATION) == presentation) continue
            val notification = alert(localized, Notification.Builder(localized, PINNED_CHANNEL), task.title, due,
                TaskScheduler.action(localized, task.id, TaskReminderReceiver.COMPLETE, R.string.notification_done),
                TaskScheduler.action(localized, task.id, TaskReminderReceiver.SNOOZE_15, R.string.snooze_15),
                TaskScheduler.action(localized, task.id, TaskReminderReceiver.UNPIN, R.string.notification_unpin))
                .setContentIntent(TaskScheduler.detail(context, task.id))
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addExtras(Bundle().apply { putString(PRESENTATION, presentation) })
                .build()
            try { manager.notify(tag, 0, notification) } catch (_: SecurityException) { }
        }
    }
}

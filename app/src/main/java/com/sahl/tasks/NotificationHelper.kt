package com.sahl.tasks

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import java.time.Instant
import java.time.ZoneId

internal object NotificationHelper {
    const val PERMISSION_REQUEST = 212
    const val PINNED_CHANNEL = "sahl_pinned_tasks"
    const val BRIEFING_CHANNEL = "sahl_daily_briefing"
    private const val PIN_PREFIX = "pinned:"
    private const val PRESENTATION = "sahl_pin_presentation"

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
            val presentation = localized.resources.configuration.locales.toLanguageTags()
            val existing = active[tag]?.notification?.extras
            if (existing != null && existing.getCharSequence(Notification.EXTRA_TITLE) == task.title &&
                existing.getCharSequence(Notification.EXTRA_TEXT) == due &&
                existing.getString(PRESENTATION) == presentation) continue
            val notification = Notification.Builder(localized, PINNED_CHANNEL)
                .setSmallIcon(R.drawable.ic_pin)
                .setContentTitle(task.title)
                .setContentText(due)
                .setContentIntent(TaskScheduler.detail(context, task.id))
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addExtras(Bundle().apply { putString(PRESENTATION, presentation) })
                .addAction(TaskScheduler.action(localized, task.id, TaskReminderReceiver.COMPLETE, R.string.notification_done))
                .addAction(TaskScheduler.action(localized, task.id, TaskReminderReceiver.SNOOZE_15, R.string.snooze_15))
                .addAction(TaskScheduler.action(localized, task.id, TaskReminderReceiver.UNPIN, R.string.notification_unpin))
                .build()
            try { manager.notify(tag, 0, notification) } catch (_: SecurityException) { }
        }
    }
}

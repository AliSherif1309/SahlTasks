package com.sahl.tasks

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout

class TasksToolsHub(private val activity: Activity, private val sync: FolderSyncManager, private val pickFolder: () -> Unit) {
    enum class Status(val label: Int) {
        READY(R.string.health_ready), SETUP(R.string.health_setup), UNRESTRICTED(R.string.health_unrestricted),
        CONNECTED(R.string.sync_status_connected), OPTIONAL(R.string.health_optional),
    }

    data class Readiness(
        val notifications: Status, val alarms: Status, val battery: Status, val folder: Status, val adhan: Status,
    )

    companion object {
        const val NOTIFICATION_REQUEST = 211
        private const val ASKED_NOTIFICATIONS = "asked_notifications"

        fun evaluate(sdk: Int, permission: Boolean, enabled: Boolean, exact: Boolean, unrestricted: Boolean,
                     folder: Boolean, adhan: Boolean) = Readiness(
            notifications = if (enabled && (sdk < 33 || permission)) Status.READY else Status.SETUP,
            alarms = if (sdk < 31 || exact) Status.READY else Status.SETUP,
            battery = if (unrestricted) Status.UNRESTRICTED else Status.SETUP,
            folder = if (folder) Status.CONNECTED else Status.OPTIONAL,
            adhan = if (adhan) Status.CONNECTED else Status.OPTIONAL,
        )
    }

    private val p get() = SahlUi.palette(activity)
    private var body: LinearLayout? = null
    private var adhanReady = false

    fun show() {
        val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body = container
        render(container)
        // bottomSheet supplies the bounded ScrollView and navigation/IME insets.
        SahlUi.bottomSheet(activity, activity.getString(R.string.health_title), container, onDismiss = {
            body = null
        })
        refresh()
    }

    fun refresh() {
        val container = body ?: return
        render(container)
        TaskRepo.get(activity).io({ AdhanUnionBridge.query(activity.applicationContext).isNotEmpty() }, { available ->
            adhanReady = available
            if (body === container && !activity.isDestroyed) render(container)
        })
    }

    private fun render(container: LinearLayout) {
        val sdk = Build.VERSION.SDK_INT
        val notifications = activity.getSystemService(NotificationManager::class.java)
        val notificationChannel = notifications.getNotificationChannel(TaskScheduler.CHANNEL)
        val state = evaluate(
            sdk,
            sdk < 33 || activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
            notifications.areNotificationsEnabled() && notificationChannel?.importance != NotificationManager.IMPORTANCE_NONE,
            TaskScheduler.canUseExact(activity.getSystemService(AlarmManager::class.java)),
            activity.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(activity.packageName),
            sync.folderUri?.let { folder ->
                activity.contentResolver.persistedUriPermissions.any { it.uri == folder && it.isReadPermission && it.isWritePermission }
            } == true,
            adhanReady,
        )
        container.removeAllViews()
        container.addView(row(R.string.health_notifications, state.notifications, action = R.string.health_fix, onClick = {
            fixNotifications(notificationChannel?.importance == NotificationManager.IMPORTANCE_NONE)
        }.takeIf { state.notifications == Status.SETUP }))
        container.addView(row(R.string.health_exact_alarms, state.alarms, action = R.string.health_fix, onClick = {
            launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appUri()))
        }.takeIf { state.alarms == Status.SETUP }))
        container.addView(row(R.string.health_background, state.battery, activity.getString(R.string.health_background_hint),
            R.string.health_setup, {
                launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.takeIf { state.battery == Status.SETUP }))
        container.addView(row(R.string.section_sync, state.folder,
            if (state.folder == Status.CONNECTED) activity.getString(R.string.sync_device_id, sync.deviceId) else null,
            R.string.health_setup, pickFolder))
        container.addView(row(R.string.health_adhan, state.adhan))
        SahlUi.applyFont(container)
    }

    private fun row(title: Int, status: Status, hint: String? = null, action: Int = 0, onClick: (() -> Unit)? = null): LinearLayout {
        val d = SahlUi.dp(activity, 8)
        val color = when (status) {
            Status.OPTIONAL -> p.muted
            Status.SETUP -> p.orange
            else -> p.green
        }
        return SahlUi.card(activity, p, padDp = 8).apply {
            val heading = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                val column = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(SahlUi.label(activity, activity.getString(title), p, 15f, bold = true))
                    if (hint != null) addView(SahlUi.label(activity, hint, p, 12.5f, color = p.muted))
                }
                addView(column, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = d })
                addView(SahlUi.label(activity, activity.getString(status.label), p, 12.5f, bold = true, color = color).apply {
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = null
                    setPaddingRelative(d, d / 2, d, d / 2)
                    background = SahlUi.shape(p.surface, d * 2, 1, color)
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }
            addView(heading, SahlUi.lp())
            if (onClick != null) {
                val button = SahlUi.pillButton(activity, activity.getString(action), false, p, onClick = onClick)
                addView(button, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, top = d).apply { gravity = Gravity.END })
            }
            layoutParams = SahlUi.lp(bottom = d)
        }
    }

    private fun fixNotifications(channelBlocked: Boolean) {
        val prefs = SahlUi.prefs(activity)
        if (Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!prefs.getBoolean(ASKED_NOTIFICATIONS, false) ||
                activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            prefs.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply()
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST)
        } else {
            val intent = if (channelBlocked) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_CHANNEL_ID, TaskScheduler.CHANNEL) else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            launch(intent.putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        }
    }

    private fun appUri() = Uri.fromParts("package", activity.packageName, null)

    private fun launch(intent: Intent) {
        runCatching { activity.startActivity(intent) }.onFailure {
            runCatching { activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri())) }
        }
    }
}

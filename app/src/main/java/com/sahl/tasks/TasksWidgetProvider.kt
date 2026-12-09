package com.sahl.tasks

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews

class TasksWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        requestRefresh(context)

    override fun onDisabled(context: Context) = requestRefresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            REFRESH -> requestRefresh(context)
            else -> super.onReceive(context, intent)
        }
    }

    private fun requestRefresh(context: Context) {
        val result = goAsync()
        val repo = TaskRepo.get(context)
        repo.io({ repo.refreshSurfaces(it) }, { result?.finish() }, { result?.finish() })
    }

    companion object {
        private const val REFRESH = "com.sahl.tasks.WIDGET_REFRESH"
        internal const val TASK_ID = "widget_task_id"
        internal const val CHECKED = "widget_task_complete"

        private fun ids(context: Context, manager: AppWidgetManager): IntArray =
            manager.getAppWidgetIds(ComponentName(context, TasksWidgetProvider::class.java))

        fun hasWidgets(context: Context): Boolean = ids(context, AppWidgetManager.getInstance(context)).isNotEmpty()

        fun todayTasks(db: TaskDb): List<Task> {
            val today = Fmt.today()
            return TaskRules.sort(db.tasks().filter { TaskRules.isVisibleIn(it, SmartView.TODAY, null, today) }, SortMode.DUE, SmartView.TODAY)
        }

        fun refresh(context: Context, db: TaskDb): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            val ids = ids(context, manager)
            if (ids.isEmpty()) return false
            val localized = SahlUi.localize(context)
            val count = todayTasks(db).size
            ids.forEach { widgetId -> manager.updateAppWidget(widgetId, views(localized, widgetId, count)) }
            @Suppress("DEPRECATION")
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_tasks_list)
            return true
        }

        internal fun fill(id: String, complete: Boolean) =
            Intent().putExtra(TASK_ID, id).putExtra(CHECKED, complete)

        @Suppress("DEPRECATION") // RemoteViewsService supports the entire API 26–35 range.
        internal fun views(context: Context, widgetId: Int, count: Int): RemoteViews {
            val quick = Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_QUICK_ADD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val refresh = Intent(context, TasksWidgetProvider::class.java).setAction(REFRESH)
            val row = Intent(context, TasksWidgetClickActivity::class.java)
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            return widgetCard(context, R.string.widget_today_tasks, R.string.widget_empty,
                context.getString(R.string.widget_pending, Fmt.number(context, count))).apply {
                setContentDescription(R.id.widget_add, context.getString(R.string.widget_quick_add))
                setOnClickPendingIntent(R.id.widget_add, PendingIntent.getActivity(context, widgetId, quick, PendingIntent.FLAG_IMMUTABLE))
                setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(context, widgetId, refresh, PendingIntent.FLAG_IMMUTABLE))
                setPendingIntentTemplate(R.id.widget_tasks_list, PendingIntent.getActivity(context, widgetId, row, mutable))
                setRemoteAdapter(R.id.widget_tasks_list, Intent(context, TasksWidgetService::class.java)
                    .setData(Uri.parse("sahltasks://widget/$widgetId")))
            }
        }
    }
}

internal const val WIDGET_EMERALD_DEEP = 0xFF0E4D3B.toInt()
internal const val WIDGET_EMERALD = 0xFF0D9488.toInt()
internal const val WIDGET_GOLD = 0xFFD4A359.toInt()

internal fun widgetCard(context: Context, title: Int, empty: Int, count: String): RemoteViews {
    val p = SahlUi.palette(context)
    return RemoteViews(context.packageName, R.layout.widget_tasks).apply {
        setInt(R.id.widget_tasks_root, "setLayoutDirection", if (SahlUi.isArabic(context)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
        setInt(R.id.widget_tasks_root, "setBackgroundResource", if (p.dark) R.drawable.widget_tasks_bg_dark else R.drawable.widget_tasks_bg)
        setTextViewText(R.id.widget_title, context.getString(title))
        setTextViewText(R.id.widget_count, count)
        setTextViewText(R.id.widget_empty, context.getString(empty))
        setInt(R.id.widget_header, "setBackgroundColor", WIDGET_EMERALD_DEEP)
        setTextColor(R.id.widget_count, WIDGET_GOLD)
        setInt(R.id.widget_refresh, "setColorFilter", WIDGET_GOLD)
        setTextColor(R.id.widget_empty, p.muted)
        setContentDescription(R.id.widget_refresh, context.getString(R.string.widget_refresh))
        setEmptyView(R.id.widget_tasks_list, R.id.widget_empty)
    }
}

/** A collection has one intent template. Route either fill-in without showing a launcher screen. */
class TasksWidgetClickActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(TasksWidgetProvider.TASK_ID)?.let { id ->
            if (intent.getBooleanExtra(TasksWidgetProvider.CHECKED, false)) {
                sendBroadcast(Intent(this, TaskReminderReceiver::class.java)
                    .setAction(TaskReminderReceiver.COMPLETE).setData(TaskScheduler.taskUri(id)))
            } else startActivity(TaskScheduler.detailIntent(this, id))
        }
        finish()
    }
}

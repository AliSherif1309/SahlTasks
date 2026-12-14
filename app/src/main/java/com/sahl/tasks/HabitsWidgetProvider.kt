package com.sahl.tasks

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate

class HabitsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshAsync(context)

    override fun onDisabled(context: Context) = refreshAsync(context)

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            REFRESH -> refreshAsync(context)
            LOG -> refreshAsync(
                context, intent.getStringExtra(HABIT_ID) ?: return, intent.getLongExtra(DAY, Long.MIN_VALUE),
            )
            else -> super.onReceive(context, intent)
        }
    }

    private fun refreshAsync(context: Context, id: String? = null, day: Long = Long.MIN_VALUE) {
        val pending = goAsync()
        val repo = TaskRepo.get(context)
        repo.io({ db ->
            val today = LocalDate.now()
            val changed = id != null && day == today.toEpochDay() && logToday(repo.app, db, id, today, repo.stamp())
            repo.refreshSurfaces(db)
            changed
        }, { changed ->
            try {
                if (changed) FolderSyncManager.get(repo.app).scheduleExport()
            } finally {
                pending?.finish()
            }
        }, { pending?.finish() })
    }

    companion object {
        private const val REFRESH = "com.sahl.tasks.HABITS_WIDGET_REFRESH"
        private const val LOG = "com.sahl.tasks.HABITS_WIDGET_LOG"
        private const val HABIT_ID = "widget_habit_id"
        private const val DAY = "widget_habit_day"

        internal data class Row(val habit: Habit, val value: Int, val target: Int, val day: Long) {
            val done get() = value >= target
        }

        private fun ids(context: Context, manager: AppWidgetManager): IntArray =
            manager.getAppWidgetIds(ComponentName(context, HabitsWidgetProvider::class.java))

        fun hasWidgets(context: Context): Boolean = ids(context, AppWidgetManager.getInstance(context)).isNotEmpty()

        private fun target(habit: Habit): Int =
            if (habit.goalType == HabitGoal.CHECK) 1 else habit.targetCount.coerceAtLeast(1)

        private fun scheduled(habit: Habit, date: LocalDate): Boolean =
            !habit.isArchived && habit.deletedAt == 0L && HabitEngine.scheduled(habit, date)

        internal fun rows(db: TaskDb, date: LocalDate): List<Row> {
            val day = date.toEpochDay()
            val logs = db.habitLogs(from = day, to = day).associateBy { it.habitId }
            return db.habits().filter { scheduled(it, date) }.map { habit ->
                Row(habit, logs[habit.id]?.value ?: 0, target(habit), day)
            }
        }

        private fun logToday(context: Context, db: TaskDb, id: String, date: LocalDate, stamp: Long): Boolean {
            val habit = db.habits().firstOrNull { it.id == id && scheduled(it, date) } ?: return false
            val day = date.toEpochDay()
            val previous = db.habitLogs(id, day, day).firstOrNull()
            val value = previous?.value ?: 0
            if (value >= target(habit)) return false
            db.upsert(HabitLog(id, day, value + 1, previous?.note.orEmpty(), stamp))
            if (value + 1 == target(habit)) {
                SahlSound.playComplete(context)
                TaskScheduler.dismissHabit(context, id)
            }
            return true
        }

        @Suppress("DEPRECATION") // Platform collections support Android 8 and later.
        fun refresh(context: Context, db: TaskDb): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            val ids = ids(context, manager)
            if (ids.isEmpty()) return false
            val localized = SahlUi.localize(context)
            val rows = rows(db, LocalDate.now())
            val count = localized.getString(R.string.widget_checklist,
                Fmt.number(localized, rows.count { it.done }), Fmt.number(localized, rows.size))
            val receiver = Intent(context, HabitsWidgetProvider::class.java)
            val refresh = Intent(receiver).setAction(REFRESH)
            val log = Intent(receiver).setAction(LOG)
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            ids.forEach { id ->
                val views = widgetCard(localized, R.string.widget_today_habits, R.string.widget_habits_empty, count).apply {
                    setViewVisibility(R.id.widget_add, View.GONE)
                    setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(context, id, refresh, PendingIntent.FLAG_IMMUTABLE))
                    setPendingIntentTemplate(R.id.widget_tasks_list, PendingIntent.getBroadcast(context, id, log, mutable))
                    setRemoteAdapter(R.id.widget_tasks_list, Intent(context, HabitsWidgetService::class.java)
                        .setData(Uri.parse("sahltasks://habit-widget/$id")))
                }
                manager.updateAppWidget(id, views)
            }
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_tasks_list)
            return true
        }

        internal fun fill(row: Row): Intent = Intent().putExtra(HABIT_ID, row.habit.id).putExtra(DAY, row.day)
    }
}

class HabitsWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val app: Context) : RemoteViewsFactory {
        private var context = SahlUi.localize(app)
        @Volatile private var rows = emptyList<HabitsWidgetProvider.Companion.Row>()

        override fun onCreate() = Unit
        override fun onDestroy() { rows = emptyList() }
        override fun getCount() = rows.size
        override fun getViewTypeCount() = 1
        override fun hasStableIds() = false
        override fun getItemId(position: Int) = position.toLong()
        override fun getLoadingView(): RemoteViews? = null

        override fun onDataSetChanged() {
            context = SahlUi.localize(app)
            rows = runCatching { TaskDb(app).use { HabitsWidgetProvider.rows(it, LocalDate.now()) } }
                .getOrDefault(emptyList())
        }

        override fun getViewAt(position: Int): RemoteViews? {
            val row = rows.getOrNull(position) ?: return null
            val p = SahlUi.palette(context)
            val badge = when {
                row.habit.goalType == HabitGoal.COUNT -> context.getString(R.string.widget_checklist,
                    Fmt.number(context, row.value), Fmt.number(context, row.target))
                row.done -> context.getString(R.string.widget_habit_done)
                else -> context.getString(R.string.widget_habit_pending)
            }
            return RemoteViews(context.packageName, R.layout.widget_task_item).apply {
                setTextViewText(R.id.widget_task_title, row.habit.name)
                setTextViewText(R.id.widget_task_subtitle, badge)
                setTextColor(R.id.widget_task_title, p.ink)
                setTextColor(R.id.widget_task_subtitle, if (row.done) p.green else p.muted)
                setViewVisibility(R.id.widget_task_priority, View.GONE)
                setImageViewResource(R.id.widget_task_checkbox, if (row.done) R.drawable.ic_check else R.drawable.ic_radio_off)
                setInt(R.id.widget_task_checkbox, "setColorFilter", WIDGET_EMERALD)
                setContentDescription(R.id.widget_task_checkbox, context.getString(
                    if (row.done) R.string.widget_habit_done_description else R.string.widget_log_habit, row.habit.name,
                ))
                if (!row.done) setOnClickFillInIntent(R.id.widget_task_checkbox, HabitsWidgetProvider.fill(row))
            }
        }
    }
}

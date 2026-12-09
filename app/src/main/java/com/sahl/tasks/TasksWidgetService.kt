package com.sahl.tasks

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.Instant
import java.time.ZoneId

class TasksWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val app: Context) : RemoteViewsFactory {
        private data class Row(val task: Task, val detail: String)
        @Volatile private var rows = emptyList<Row>()
        private var context = SahlUi.localize(app)

        override fun onCreate() = Unit

        override fun onDataSetChanged() {
            context = SahlUi.localize(app)
            val localized = context
            rows = runCatching {
                TaskDb(app).use { db ->
                    val progress = db.progress()
                    val tasks = TasksWidgetProvider.todayTasks(db)
                    val prayers = if (tasks.any { it.prayerAnchor.isNotEmpty() }) AdhanUnionBridge.query(app) else emptyList()
                    val zone = ZoneId.systemDefault()
                    tasks.map { task ->
                        val day = requireNotNull(task.dueDateEpochDay)
                        val due = Fmt.date(localized, day)
                        val anchor = AdhanUnionBridge.resolve(task.prayerAnchor, day, prayers, zone)
                        val dueMinute = anchor?.let { Instant.ofEpochMilli(it).atZone(zone).let { time -> time.hour * 60 + time.minute } }
                            ?: task.dueTimeMin
                        val time = dueMinute?.let { Fmt.time(localized, it) }
                        val checklist = progress[task.id]?.let { (done, total) ->
                            localized.getString(R.string.widget_checklist,
                                Fmt.number(localized, done), Fmt.number(localized, total))
                        }
                        Row(task, listOfNotNull(due, time, checklist).joinToString("  "))
                    }
                }
            }.getOrDefault(emptyList())
        }

        override fun onDestroy() { rows = emptyList() }
        override fun getCount() = rows.size
        override fun getViewTypeCount() = 1
        override fun hasStableIds() = false
        override fun getItemId(position: Int) = position.toLong()
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews? {
            val row = rows.getOrNull(position) ?: return null
            val p = SahlUi.palette(context)
            val task = row.task
            return RemoteViews(context.packageName, R.layout.widget_task_item).apply {
                setTextViewText(R.id.widget_task_title, task.title)
                setTextViewText(R.id.widget_task_subtitle, row.detail)
                setTextColor(R.id.widget_task_title, p.ink)
                setTextColor(R.id.widget_task_subtitle, p.muted)
                setInt(R.id.widget_task_priority, "setColorFilter", p.priorityColor(task.priority))
                setInt(R.id.widget_task_checkbox, "setColorFilter", WIDGET_EMERALD)
                setContentDescription(R.id.widget_task_checkbox, context.getString(R.string.widget_complete_task, task.title))
                setOnClickFillInIntent(R.id.widget_task_row, TasksWidgetProvider.fill(task.id, false))
                setOnClickFillInIntent(R.id.widget_task_checkbox, TasksWidgetProvider.fill(task.id, true))
            }
        }
    }
}

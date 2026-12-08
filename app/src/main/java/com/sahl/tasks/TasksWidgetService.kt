package com.sahl.tasks

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService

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
                    TasksWidgetProvider.todayTasks(db).map { task ->
                        val due = task.dueDateEpochDay?.let { Fmt.date(localized, it) }
                        val time = task.dueTimeMin?.let { Fmt.time(localized, it) }
                        val checklist = progress[task.id]?.let { (done, total) ->
                            localized.getString(R.string.widget_checklist,
                                TasksWidgetProvider.number(localized, done), TasksWidgetProvider.number(localized, total))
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
                setInt(R.id.widget_task_checkbox, "setColorFilter", p.green)
                setContentDescription(R.id.widget_task_checkbox, context.getString(R.string.widget_complete_task, task.title))
                setOnClickFillInIntent(R.id.widget_task_row, TasksWidgetProvider.fill(task.id, false))
                setOnClickFillInIntent(R.id.widget_task_checkbox, TasksWidgetProvider.fill(task.id, true))
            }
        }
    }
}

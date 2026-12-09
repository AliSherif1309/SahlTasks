package com.sahl.tasks

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView

internal enum class MatrixQuadrant(val title: Int, val priority: Int, val dueToday: Boolean) {
    DO_FIRST(R.string.matrix_do_first, 3, true),
    SCHEDULE(R.string.matrix_schedule, 2, false),
    DELEGATE(R.string.matrix_delegate, 1, true),
    LATER(R.string.matrix_later, 0, false);

    companion object {
        fun of(task: Task, today: Long): MatrixQuadrant = when (task.priority) {
            3 -> DO_FIRST
            2 -> SCHEDULE
            1 -> if (task.dueDateEpochDay?.let { it <= today + 1 } == true) DELEGATE else LATER
            else -> LATER
        }
    }
}

internal class TaskMatrixView(
    context: Context,
    private val p: SahlUi.Palette,
    private val onAdd: (MatrixQuadrant) -> Unit,
    private val onOpen: (Task) -> Unit,
    private val onComplete: (Task) -> Unit,
) : LinearLayout(context) {
    private val headings = mutableMapOf<MatrixQuadrant, android.widget.TextView>()
    private val lists = mutableMapOf<MatrixQuadrant, LinearLayout>()
    private fun dp(value: Int) = SahlUi.dp(context, value)

    init {
        orientation = VERTICAL
        setPadding(dp(10), dp(4), dp(10), dp(10))
        MatrixQuadrant.entries.chunked(2).forEach { quadrants ->
            val row = LinearLayout(context)
            quadrants.forEach { quadrant ->
                row.addView(buildCard(quadrant), SahlUi.lp(0, MATCH_PARENT, 1f, start = dp(4), end = dp(4)))
            }
            addView(row, SahlUi.lp(MATCH_PARENT, 0, 1f, top = dp(4), bottom = dp(4)))
        }
    }

    private fun buildCard(quadrant: MatrixQuadrant): LinearLayout {
        val accent = when (quadrant) {
            MatrixQuadrant.DO_FIRST -> p.red
            MatrixQuadrant.SCHEDULE -> p.gold
            MatrixQuadrant.DELEGATE -> p.green
            MatrixQuadrant.LATER -> p.muted
        }
        val card = SahlUi.card(context, p, padDp = 6).apply {
            background = SahlUi.shape(p.surface, dp(16), dp(1), accent)
        }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val heading = SahlUi.label(context, "", p, 13f, bold = true)
        headings[quadrant] = heading
        header.addView(heading, SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(4)))
        header.addView(SahlUi.iconButton(context, R.drawable.ic_add,
            context.getString(R.string.matrix_add_to, context.getString(quadrant.title)), p, accent) {
            onAdd(quadrant)
        })
        card.addView(header, SahlUi.lp())
        val list = LinearLayout(context).apply { orientation = VERTICAL }
        lists[quadrant] = list
        card.addView(ScrollView(context).apply { addView(list) }, SahlUi.lp(MATCH_PARENT, 0, 1f))
        return card
    }

    fun render(tasks: List<Task>, today: Long) {
        val groups = tasks.groupBy { MatrixQuadrant.of(it, today) }
        MatrixQuadrant.entries.forEach { quadrant ->
            val entries = groups[quadrant].orEmpty()
            headings.getValue(quadrant).text = context.getString(
                R.string.matrix_heading, context.getString(quadrant.title), Fmt.number(context, entries.size),
            )
            val list = lists.getValue(quadrant)
            list.removeAllViews()
            entries.forEach { task ->
                val row = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = SahlUi.ripple(null, p.green, dp(10))
                }
                row.addView(SahlUi.iconButton(context, R.drawable.ic_check,
                    context.getString(R.string.matrix_complete_task, task.title), p, p.green) { onComplete(task) })
                row.addView(SahlUi.label(context, task.title, p, 14f).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    minHeight = dp(44)
                    gravity = Gravity.CENTER_VERTICAL
                    isFocusable = true
                    setOnClickListener { onOpen(task) }
                }, SahlUi.lp(0, WRAP_CONTENT, 1f))
                list.addView(row)
            }
        }
        SahlUi.applyFont(this)
    }
}

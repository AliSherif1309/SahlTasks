package com.sahl.tasks

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * Shared styling, labels, and wrapping legend for habit calendar grids.
 */
internal object HabitCalendarUi {
    const val EMERALD = 0xFF0D9488.toInt()
    const val GOLD = 0xFFD4A359.toInt()

    private fun tint(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    fun dayColors(p: SahlUi.Palette, status: HabitDayStatus, scheduledIndicator: Boolean = false): Pair<Int, Int> = when (status) {
        HabitDayStatus.DONE -> tint(EMERALD, 56) to EMERALD
        HabitDayStatus.PARTIAL -> tint(GOLD, 51) to GOLD
        HabitDayStatus.MISSED -> tint(p.red, 36) to tint(p.red, 155)
        HabitDayStatus.CATCH_UP -> tint(p.blue, 46) to tint(p.blue, 215)
        HabitDayStatus.FUTURE, HabitDayStatus.NOT_SCHEDULED ->
            if (scheduledIndicator) p.surfaceAlt to tint(EMERALD, 128)
            else p.surfaceAlt to Color.TRANSPARENT
    }

    fun statusLabel(status: HabitDayStatus): Int = when (status) {
        HabitDayStatus.DONE -> R.string.hd_done
        HabitDayStatus.PARTIAL -> R.string.hd_partial
        HabitDayStatus.MISSED -> R.string.hd_missed
        HabitDayStatus.CATCH_UP -> R.string.habit_badge_catchup
        HabitDayStatus.NOT_SCHEDULED -> R.string.hd_not_scheduled
        HabitDayStatus.FUTURE -> R.string.hd_future
    }

    fun tileBackground(
        context: Context,
        p: SahlUi.Palette,
        status: HabitDayStatus,
        scheduledIndicator: Boolean = false,
        cornerDp: Int = 10,
    ): GradientDrawable {
        val dp = { v: Int -> SahlUi.dp(context, v) }
        val (fill, border) = dayColors(p, status, scheduledIndicator)
        return SahlUi.shape(fill, dp(cornerDp), dp(1), border).apply {
            if (status == HabitDayStatus.CATCH_UP) {
                setStroke(dp(1), border, dp(3).toFloat(), dp(2).toFloat())
            }
        }
    }

    fun legend(context: Context, p: SahlUi.Palette): ViewGroup {
        val dp = { v: Int -> SahlUi.dp(context, v) }
        val hGap = dp(10)
        val vGap = dp(6)
        return object : ViewGroup(context) {
            private val lines = mutableListOf<MutableList<View>>()
            private val lineWidths = mutableListOf<Int>()
            private val lineHeights = mutableListOf<Int>()

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                val unbounded = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                lines.clear()
                lineWidths.clear()
                lineHeights.clear()
                var currentLine = mutableListOf<View>()
                var currentW = 0
                var currentH = 0
                var maxLineW = 0
                val childWidthSpec = MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST)
                val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                for (i in 0 until childCount) {
                    val child = getChildAt(i)
                    if (child.visibility == View.GONE) continue
                    child.measure(if (unbounded) childHeightSpec else childWidthSpec, childHeightSpec)
                    val cw = child.measuredWidth
                    val ch = child.measuredHeight
                    val needed = if (currentLine.isEmpty()) cw else currentW + hGap + cw
                    if (!unbounded && currentLine.isNotEmpty() && needed > maxWidth) {
                        lines.add(currentLine)
                        lineWidths.add(currentW)
                        lineHeights.add(currentH)
                        maxLineW = maxOf(maxLineW, currentW)
                        currentLine = mutableListOf(child)
                        currentW = cw
                        currentH = ch
                    } else {
                        currentLine.add(child)
                        currentW = needed
                        currentH = maxOf(currentH, ch)
                    }
                }
                if (currentLine.isNotEmpty()) {
                    lines.add(currentLine)
                    lineWidths.add(currentW)
                    lineHeights.add(currentH)
                    maxLineW = maxOf(maxLineW, currentW)
                }
                val totalH = paddingTop + paddingBottom + lineHeights.sum() +
                    (lineHeights.size - 1).coerceAtLeast(0) * vGap
                val totalW = paddingLeft + paddingRight + maxLineW
                setMeasuredDimension(
                    resolveSize(totalW, widthMeasureSpec),
                    resolveSize(totalH, heightMeasureSpec),
                )
            }

            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val availW = (r - l) - paddingLeft - paddingRight
                val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
                var y = paddingTop
                for (idx in lines.indices) {
                    val line = lines[idx]
                    val lw = lineWidths[idx]
                    val lh = lineHeights[idx]
                    val startOffset = ((availW - lw) / 2).coerceAtLeast(0)
                    if (isRtl) {
                        var x = (r - l) - paddingRight - startOffset
                        for (child in line) {
                            val cw = child.measuredWidth
                            val ch = child.measuredHeight
                            val top = y + (lh - ch) / 2
                            child.layout(x - cw, top, x, top + ch)
                            x -= cw + hGap
                        }
                    } else {
                        var x = paddingLeft + startOffset
                        for (child in line) {
                            val cw = child.measuredWidth
                            val ch = child.measuredHeight
                            val top = y + (lh - ch) / 2
                            child.layout(x, top, x + cw, top + ch)
                            x += cw + hGap
                        }
                    }
                    y += lh + vGap
                }
            }
        }.apply {
            tag = "habit_calendar_legend"
            fun addItem(dot: GradientDrawable, labelRes: Int) {
                val item = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(View(context).apply { background = dot }, SahlUi.lp(dp(8), dp(8), end = dp(4)))
                    addView(SahlUi.label(context, context.getString(labelRes), p, 11f, color = p.muted))
                }
                addView(item)
            }
            listOf(HabitDayStatus.DONE, HabitDayStatus.PARTIAL, HabitDayStatus.MISSED).forEach { status ->
                addItem(SahlUi.oval(dayColors(p, status).second), statusLabel(status))
            }
            val (catchFill, catchBorder) = dayColors(p, HabitDayStatus.CATCH_UP)
            val density = context.resources.displayMetrics.density
            addItem(
                SahlUi.oval(catchFill, dp(1), catchBorder).apply {
                    setStroke(dp(1), catchBorder, 2.5f * density, 1.5f * density)
                },
                statusLabel(HabitDayStatus.CATCH_UP),
            )
            addItem(SahlUi.oval(Color.TRANSPARENT, dp(1), tint(EMERALD, 165)), R.string.hd_scheduled)
        }
    }
}

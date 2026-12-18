package com.sahl.tasks

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Shared compact UI helpers for per-day habit check-in notes:
 * - Floating Sahl snackbar/banner with action button (Add note / Edit note)
 * - Compact quick-note bottom sheet (Save, Clear if existing, Cancel or Skip)
 * - Subtle calendar tile note badge
 */
internal object HabitNoteUi {
    class BannerHost(private val activity: Activity, p: SahlUi.Palette, private val bottomMarginDp: Int = 16) {
        private val dp = { v: Int -> SahlUi.dp(activity, v) }
        val view: LinearLayout
        private val msgView: TextView
        private val actionView: TextView
        private val banner: SahlUi.Banner

        init {
            view = LinearLayout(activity).apply {
                tag = "habit_checkin_banner"
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(12), dp(12))
                background = SahlUi.shape(if (p.dark) 0xFF22302B.toInt() else SahlUi.EMERALD_DEEP, dp(16))
                elevation = dp(6).toFloat()
                visibility = View.GONE
            }
            msgView = SahlUi.label(activity, "", p, 14f, color = Color.WHITE).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            view.addView(msgView, SahlUi.lp(0, WRAP_CONTENT, 1f))
            actionView = SahlUi.label(activity, "", p, 14f, bold = true, color = SahlUi.GOLD).apply {
                tag = "habit_checkin_banner_action"
                setPadding(dp(12), dp(6), dp(8), dp(6))
                isClickable = true
                isFocusable = true
            }
            view.addView(actionView, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT))
            banner = SahlUi.Banner(view)
        }

        fun layoutParams(): FrameLayout.LayoutParams =
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
                setMargins(dp(14), 0, dp(14), dp(bottomMarginDp))
            }

        fun show(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
            msgView.text = message
            if (actionLabel != null && onAction != null) {
                actionView.text = actionLabel
                actionView.visibility = View.VISIBLE
                actionView.setOnClickListener {
                    banner.dismiss()
                    onAction()
                }
            } else {
                actionView.visibility = View.GONE
                actionView.setOnClickListener(null)
            }
            banner.show()
            SahlUi.applyFont(view)
        }

        fun dismiss() = banner.dismiss()
    }

    fun showNoteSheet(
        activity: Activity,
        p: SahlUi.Palette,
        habit: Habit,
        epochDay: Long,
        existingNote: String,
        isAutoPrompt: Boolean = false,
        onSave: (String) -> Unit,
        onClear: (() -> Unit)? = null,
    ): Dialog {
        val dp = { v: Int -> SahlUi.dp(activity, v) }
        val trimmedExisting = existingNote.trim()
        val hasExisting = trimmedExisting.isNotEmpty()
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        container.addView(
            SahlUi.label(
                activity,
                "${habit.name} · ${Fmt.date(activity, epochDay)}",
                p,
                13f,
                color = p.muted,
            ).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            },
            SahlUi.lp(bottom = dp(10)),
        )
        val input = SahlUi.field(activity, activity.getString(R.string.habit_note_hint), p, multiline = true).apply {
            tag = "habit_note_input"
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setText(trimmedExisting)
            setSelection(text.length)
            requestFocus()
        }
        container.addView(input, SahlUi.lp())
        lateinit var sheet: Dialog
        if (hasExisting && onClear != null) {
            val clearRow = LinearLayout(activity).apply {
                gravity = Gravity.END
            }
            clearRow.addView(
                SahlUi.chip(
                    activity,
                    activity.getString(R.string.habit_note_clear),
                    R.drawable.ic_delete,
                    p,
                    tint = p.red,
                ) {
                    sheet.dismiss()
                    onClear()
                }.apply { tag = "habit_note_clear_btn" },
                SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT),
            )
            container.addView(clearRow, SahlUi.lp(top = dp(8)))
        }
        val cancelLabel = activity.getString(if (isAutoPrompt) R.string.habit_note_skip else R.string.cancel)
        val title = activity.getString(if (hasExisting) R.string.habit_note_edit else R.string.habit_note_add)
        sheet = SahlUi.bottomSheet(
            activity,
            title,
            container,
            listOf(
                SahlUi.Action(cancelLabel),
                SahlUi.Action(activity.getString(R.string.save), primary = true) {
                    onSave(input.text.toString().trim())
                },
            ),
        )
        return sheet
    }

    /** Wraps a calendar day label in a tile container with a subtle note icon when [hasNote] is true. */
    fun wrapCalendarTile(
        activity: Activity,
        dayLabel: TextView,
        hasNote: Boolean,
        badgeTint: Int,
    ): View {
        if (!hasNote) return dayLabel
        val dp = { v: Int -> SahlUi.dp(activity, v) }
        val bg = dayLabel.background
        dayLabel.background = null
        return FrameLayout(activity).apply {
            background = bg
            contentDescription = dayLabel.contentDescription
            isFocusable = dayLabel.isFocusable
            isClickable = dayLabel.isClickable
            dayLabel.isFocusable = false
            dayLabel.isClickable = false
            dayLabel.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(dayLabel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(
                SahlUi.icon(activity, R.drawable.ic_notes, badgeTint, 10).apply {
                    tag = "habit_calendar_note_dot"
                },
                FrameLayout.LayoutParams(dp(10), dp(10), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(4)
                    marginEnd = dp(4)
                },
            )
        }
    }
}

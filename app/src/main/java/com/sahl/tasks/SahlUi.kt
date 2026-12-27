package com.sahl.tasks

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aly.typography.ArabicFonts
import java.util.Locale

/**
 * Sahl UI kit for Sahl Tasks: pure platform Views only (no AndroidX / Material). Dialogs and sheets are
 * plain [Dialog]s drawn with [GradientDrawable] / [RippleDrawable] in Sahl emerald and gold. Every window
 * goes through [applyFont] so the bundled Thmanyah Arabic typography applies.
 */
object SahlUi {
    const val EMERALD = 0xFF0B5D4B.toInt()
    const val EMERALD_DEEP = 0xFF073D32.toInt()
    const val EMERALD_LIGHT = 0xFF1E8A70.toInt()
    const val GOLD = 0xFFD4AF37.toInt()

    const val PREFS = "sahl_tasks"

    /** Light/dark surface and ink tokens. */
    class Palette(val dark: Boolean) {
        val bg = if (dark) 0xFF0E1513.toInt() else 0xFFF4F1EA.toInt()
        val surface = if (dark) 0xFF17201D.toInt() else 0xFFFFFFFF.toInt()
        val surfaceAlt = if (dark) 0xFF1E2925.toInt() else 0xFFF9F7F2.toInt()
        val ink = if (dark) 0xFFE9EEEB.toInt() else 0xFF1D2421.toInt()
        val muted = if (dark) 0xFF9AA7A1.toInt() else 0xFF68716C.toInt()
        val ring = if (dark) 0xFF2A3531.toInt() else 0xFFDDD8CC.toInt()
        val green = if (dark) EMERALD_LIGHT else EMERALD
        val greenSoft = if (dark) 0xFF16342A.toInt() else 0xFFE2F2EA.toInt()
        val primaryFill = if (dark) EMERALD_LIGHT else EMERALD
        val gold = GOLD
        val goldSoft = if (dark) 0xFF3A3015.toInt() else 0xFFFFF4D6.toInt()
        val orange = if (dark) 0xFFE7A15B.toInt() else 0xFFB5621A.toInt()
        val blue = if (dark) 0xFF7FA8E8.toInt() else 0xFF3A6CB5.toInt()
        val red = if (dark) 0xFFEF7B7B.toInt() else 0xFFB23A3A.toInt()
        val redSoft = if (dark) 0xFF3A1D1D.toInt() else 0xFFF8E3E3.toInt()

        fun priorityColor(p: Int) = when (p) { 3 -> red; 2 -> orange; 1 -> blue; else -> muted }
    }

    class Action(val label: String, val primary: Boolean = false, val dismiss: Boolean = true, val danger: Boolean = false, val onClick: () -> Unit = {})

    class Option(val label: String, val icon: Int = 0, val selected: Boolean = false, val tint: Int? = null, val onClick: () -> Unit)

    // ------------------------------------------------------------------ preferences / configuration

    fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    const val PREF_OVERDUE_SORT_ORDER = "overdue_sort_order"

    /** "system" | "en" | "ar". */
    fun langPref(c: Context): String = prefs(c).getString("lang", "system") ?: "system"
    /** "system" | "light" | "dark". */
    fun themePref(c: Context): String = prefs(c).getString("theme", "system") ?: "system"

    fun overdueSortOrderPref(c: Context): OverdueSortOrder =
        when (prefs(c).getString(PREF_OVERDUE_SORT_ORDER, OverdueSortOrder.CLOSEST_FIRST.name)) {
            OverdueSortOrder.OLDEST_FIRST.name -> OverdueSortOrder.OLDEST_FIRST
            else -> OverdueSortOrder.CLOSEST_FIRST
        }

    fun setOverdueSortOrderPref(c: Context, order: OverdueSortOrder) {
        prefs(c).edit().putString(PREF_OVERDUE_SORT_ORDER, order.name).apply()
    }

    /** Wraps a base context with the in-app language override (used from attachBaseContext). */
    fun localize(base: Context): Context {
        val lang = langPref(base)
        if (lang == "system") return base
        val cfg = Configuration(base.resources.configuration)
        val locale = Locale(lang)
        cfg.setLocale(locale)
        cfg.setLayoutDirection(locale)
        return base.createConfigurationContext(cfg)
    }

    fun isArabic(ctx: Context): Boolean = ctx.resources.configuration.locales[0].language == "ar"

    fun isDark(ctx: Context): Boolean = when (themePref(ctx)) {
        "dark" -> true
        "light" -> false
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun palette(ctx: Context) = Palette(isDark(ctx))

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    // ------------------------------------------------------------------ typography & system bars

    /** Applies the bundled Thmanyah Arabic font to a view tree (and to every later child/edit). */
    fun applyFont(root: View) { runCatching { ArabicFonts.watchRoot(root) } }

    fun applyFont(window: Window?) { runCatching { ArabicFonts.watch(window) } }

    /** Draw behind status/navigation bars and display cutouts. Call before setContentView. */
    fun edgeToEdge(a: Activity) {
        val w = a.window
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        @Suppress("DEPRECATION")
        run { w.statusBarColor = Color.TRANSPARENT; w.navigationBarColor = Color.TRANSPARENT }
        if (Build.VERSION.SDK_INT >= 28) {
            w.attributes = w.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        if (Build.VERSION.SDK_INT >= 29) { w.isNavigationBarContrastEnforced = false }
    }

    /** Light/dark status & navigation bar icons. MUST run after setContentView (the decor must exist). */
    fun applySystemBarAppearance(a: Activity, p: Palette) {
        val light = !p.dark
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            a.window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else {
            @Suppress("DEPRECATION")
            run {
                var f = a.window.decorView.systemUiVisibility
                val bits = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                f = if (light) f or bits else f and bits.inv()
                a.window.decorView.systemUiVisibility = f
            }
        }
    }

    /**
     * Pads [view] by the status bar + display cutout (top/sides) and navigation bar + IME (bottom), on top
     * of its own padding.
     */
    fun applyInsets(view: View) {
        val l = view.paddingLeft; val t = view.paddingTop; val r = view.paddingRight; val b = view.paddingBottom
        view.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.navigationBars())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(l + bars.left, t + bars.top, r + bars.right, b + maxOf(bars.bottom, ime.bottom))
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(l + insets.systemWindowInsetLeft, t + insets.systemWindowInsetTop, r + insets.systemWindowInsetRight, b + insets.systemWindowInsetBottom)
            }
            insets
        }
        view.requestApplyInsets()
    }

    // ------------------------------------------------------------------ drawables

    fun shape(fill: Int, radiusPx: Int, strokePx: Int = 0, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx.toFloat()
        if (strokePx > 0) setStroke(strokePx, stroke)
    }

    fun oval(fill: Int, strokePx: Int = 0, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (strokePx > 0) setStroke(strokePx, stroke)
    }

    fun ripple(content: Drawable?, color: Int, radiusPx: Int): Drawable {
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = radiusPx.toFloat() }
        val rippleColor = Color.argb(48, Color.red(color), Color.green(color), Color.blue(color))
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun parseColor(hex: String, fallback: Int = EMERALD_LIGHT): Int = runCatching { Color.parseColor(hex) }.getOrDefault(fallback)

    // ------------------------------------------------------------------ building blocks

    fun label(ctx: Context, text: CharSequence, p: Palette, sizeSp: Float = 14f, bold: Boolean = false, color: Int = p.ink) =
        TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }

    fun icon(ctx: Context, res: Int, tint: Int, sizeDp: Int = 24) = ImageView(ctx).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** 44dp circular touch target with a 24dp vector icon. */
    fun iconButton(ctx: Context, res: Int, desc: String, p: Palette, tint: Int = p.ink, onClick: () -> Unit) = ImageView(ctx).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = desc
        background = ripple(null, p.green, dp(ctx, 22))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44))
    }

    fun pillButton(ctx: Context, text: String, primary: Boolean, p: Palette, danger: Boolean = false, onClick: () -> Unit): TextView {
        val r = dp(ctx, 22)
        val fg = when { primary -> Color.WHITE; danger -> p.red; else -> p.green }
        return TextView(ctx).apply {
            this.text = text
            textSize = 14.5f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(fg)
            minHeight = dp(ctx, 44)
            setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 18), dp(ctx, 10))
            background = ripple(
                if (primary) shape(if (danger) p.red else p.primaryFill, r) else shape(Color.TRANSPARENT, r, dp(ctx, 1), if (danger) p.red else p.ring),
                if (primary) Color.WHITE else fg, r
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    /** Compact chip with optional leading icon; "selected" chips get the soft emerald fill. */
    fun chip(ctx: Context, text: String, iconRes: Int, p: Palette, selected: Boolean = false, tint: Int? = null, onClick: () -> Unit): LinearLayout {
        val r = dp(ctx, 16)
        val fg = tint ?: if (selected) p.green else p.muted
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 34)
            setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 12), dp(ctx, 4))
            background = ripple(shape(if (selected) p.greenSoft else Color.TRANSPARENT, r, dp(ctx, 1), if (selected) p.green else p.ring), p.green, r)
            if (iconRes != 0) addView(icon(ctx, iconRes, fg, 18).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 6)
            })
            addView(label(ctx, text, p, 13f, bold = selected, color = if (selected || tint != null) fg else p.ink).apply { isSingleLine = true })
            isClickable = true
            isFocusable = true
            contentDescription = text
            setOnClickListener { onClick() }
        }
    }

    fun field(ctx: Context, hint: String, p: Palette, multiline: Boolean = false) = EditText(ctx).apply {
        this.hint = hint
        setHintTextColor(p.muted)
        setTextColor(p.ink)
        textSize = 15f
        background = shape(p.surfaceAlt, dp(ctx, 14), dp(ctx, 1), p.ring)
        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        inputType = if (multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        if (!multiline) isSingleLine = true
    }

    /** Wrapping single-action text input: wraps long text across lines while keeping IME action keys (e.g. Done). */
    fun wrappingField(ctx: Context, hint: String, p: Palette, maxLines: Int = 4) =
        field(ctx, hint, p, multiline = false).apply {
            isSingleLine = false
            setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            setHorizontallyScrolling(false)
            this.maxLines = maxLines
        }

    fun card(ctx: Context, p: Palette, padDp: Int = 14) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(p.surface, dp(ctx, 18), dp(ctx, 1), p.ring)
        setPadding(dp(ctx, padDp), dp(ctx, padDp), dp(ctx, padDp), dp(ctx, padDp))
    }

    fun lp(w: Int = MATCH_PARENT, h: Int = WRAP_CONTENT, weight: Float = 0f, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top; bottomMargin = bottom; marginStart = start; marginEnd = end }

    /** Rounded live progress bar (custom View; no stock ProgressBar/SeekBar). */
    class ProgressBarView(ctx: Context, private val p: Palette) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        var fraction = 0f
            set(v) { field = v.coerceIn(0f, 1f); invalidate() }

        override fun onDraw(canvas: Canvas) {
            val h = height.toFloat(); val w = width.toFloat(); val r = h / 2
            paint.color = p.ring
            rect.set(0f, 0f, w, h); canvas.drawRoundRect(rect, r, r, paint)
            if (fraction > 0f) {
                paint.color = if (fraction >= 1f) p.gold else p.green
                val fw = maxOf(h, w * fraction)
                if (layoutDirection == LAYOUT_DIRECTION_RTL) rect.set(w - fw, 0f, w, h) else rect.set(0f, 0f, fw, h)
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
    }

    // ------------------------------------------------------------------ dialogs & sheets

    private class MaxHeightScrollView(ctx: Context, private val maxPx: Int) : ScrollView(ctx) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST))
        }
    }

    private fun actionsRow(ctx: Context, dialog: Dialog, actions: List<Action>, p: Palette): View {
        val stack = actions.size > 2
        val row = LinearLayout(ctx).apply { orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        actions.forEachIndexed { i, a ->
            val b = pillButton(ctx, a.label, a.primary, p, a.danger) {
                if (a.dismiss) dialog.dismiss()
                a.onClick()
            }
            row.addView(b, if (stack) lp(top = if (i > 0) dp(ctx, 8) else 0) else lp(0, WRAP_CONTENT, 1f, start = if (i > 0) dp(ctx, 8) else 0))
        }
        return row
    }

    private fun baseDialog(activity: Activity): Dialog = Dialog(activity).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.apply {
            setBackgroundDrawable(shape(Color.TRANSPARENT, 0))
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    private fun show(dialog: Dialog, root: View, activity: Activity, bottom: Boolean) {
        root.layoutDirection = if (isArabic(activity)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        dialog.setContentView(root)
        dialog.window?.apply {
            val dm = activity.resources.displayMetrics
            val w = if (bottom) MATCH_PARENT else minOf((dm.widthPixels * 0.92f).toInt(), dp(activity, 460))
            setLayout(w, WRAP_CONTENT)
            setGravity(if (bottom) Gravity.BOTTOM else Gravity.CENTER)
        }
        applyFont(dialog.window)
        if (!activity.isFinishing && !activity.isDestroyed) dialog.show()
    }

    /** Centered Sahl dialog with title, optional message / custom content and pill actions. */
    fun dialog(
        activity: Activity,
        title: String,
        message: CharSequence? = null,
        content: View? = null,
        actions: List<Action> = listOf(Action(activity.getString(R.string.ok), primary = true)),
        onDismiss: (() -> Unit)? = null,
    ): Dialog {
        val p = palette(activity)
        val dialog = baseDialog(activity)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 20), dp(activity, 20), dp(activity, 16))
            background = shape(p.surface, dp(activity, 24), dp(activity, 1), p.ring)
        }
        card.addView(label(activity, title, p, 19f, bold = true))
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if (!message.isNullOrEmpty()) body.addView(label(activity, message, p, 14.5f, color = p.muted).apply { setPadding(0, dp(activity, 10), 0, 0) })
        if (content != null) body.addView(content, lp(top = dp(activity, 12)))
        val maxH = (activity.resources.displayMetrics.heightPixels * 0.62f).toInt()
        card.addView(MaxHeightScrollView(activity, maxH).apply { addView(body) }, lp())
        if (actions.isNotEmpty()) card.addView(actionsRow(activity, dialog, actions, p), lp(top = dp(activity, 18)))
        if (onDismiss != null) dialog.setOnDismissListener { onDismiss() }
        show(dialog, card, activity, false)
        return dialog
    }

    fun confirm(activity: Activity, title: String, message: CharSequence, confirmLabel: String, danger: Boolean = false, onConfirm: () -> Unit) =
        dialog(activity, title, message, actions = listOf(
            Action(activity.getString(R.string.cancel)),
            Action(confirmLabel, primary = true, danger = danger, onClick = onConfirm),
        ))

    /** Bottom sheet with a drag handle; padded by navigation bar + IME insets. */
    fun bottomSheet(
        activity: Activity,
        title: String,
        content: View,
        actions: List<Action> = emptyList(),
        onDismiss: (() -> Unit)? = null,
    ): Dialog {
        val p = palette(activity)
        val dialog = baseDialog(activity)
        val top = dp(activity, 26).toFloat()
        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 10), dp(activity, 18), dp(activity, 16))
            background = GradientDrawable().apply {
                setColor(p.surface)
                cornerRadii = floatArrayOf(top, top, top, top, 0f, 0f, 0f, 0f)
                setStroke(dp(activity, 1), p.ring)
            }
        }
        sheet.addView(View(activity).apply { background = shape(p.ring, dp(activity, 3)) },
            LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(activity, 10) })
        sheet.addView(label(activity, title, p, 18f, bold = true).apply { setPadding(dp(activity, 4), 0, dp(activity, 4), dp(activity, 8)) })
        val maxH = (activity.resources.displayMetrics.heightPixels * 0.75f).toInt()
        sheet.addView(MaxHeightScrollView(activity, maxH).apply { addView(content) }, lp())
        if (actions.isNotEmpty()) sheet.addView(actionsRow(activity, dialog, actions, p), lp(top = dp(activity, 12)))
        val base = dp(activity, 16)
        sheet.setOnApplyWindowInsetsListener { v, insets ->
            val b = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.ime()).bottom
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, base + b)
            insets
        }
        if (onDismiss != null) dialog.setOnDismissListener { onDismiss() }
        show(dialog, sheet, activity, true)
        return dialog
    }

    /** A row for sheets: leading icon, label, optional trailing text and radio state. */
    fun sheetRow(ctx: Context, p: Palette, text: String, iconRes: Int, trailing: String? = null, selected: Boolean? = null,
                 iconTint: Int? = null, onClick: () -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(ctx, 50)
        setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
        background = ripple(if (selected == true) shape(p.greenSoft, dp(ctx, 14)) else null, p.green, dp(ctx, 14))
        if (iconRes != 0) addView(icon(ctx, iconRes, iconTint ?: if (selected == true) p.green else p.muted).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 14)
        })
        addView(label(ctx, text, p, 15.5f, bold = selected == true), lp(0, WRAP_CONTENT, 1f))
        if (trailing != null) addView(label(ctx, trailing, p, 13.5f, color = p.muted))
        if (selected != null) addView(icon(ctx, if (selected) R.drawable.ic_radio_on else R.drawable.ic_radio_off, if (selected) p.green else p.muted, 22).apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(ctx, 10)
        })
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    fun toggleRow(ctx: Context, p: Palette, text: String, iconRes: Int, checked: Boolean, onClick: () -> Unit): LinearLayout =
        sheetRow(ctx, p, text, iconRes, onClick = onClick).apply {
            val thumb = dp(ctx, 16)
            val track = FrameLayout(ctx).apply {
                background = shape(if (checked) p.green else p.surfaceAlt, dp(ctx, 12), dp(ctx, 1), if (checked) p.green else p.ring)
                addView(View(ctx).apply {
                    background = oval(if (checked) Color.WHITE else p.muted)
                }, FrameLayout.LayoutParams(thumb, thumb, Gravity.CENTER_VERTICAL or (if (checked) Gravity.END else Gravity.START))
                    .apply { marginStart = dp(ctx, 4); marginEnd = dp(ctx, 4) })
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(track, lp(dp(ctx, 42), dp(ctx, 24), start = dp(ctx, 10)))
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Switch"
                    info.text = text
                    info.isCheckable = true
                    info.isChecked = checked
                }
            }
        }

    /** Single-choice option sheet (language, theme, sort, priority, …). */
    fun optionsSheet(activity: Activity, title: String, options: List<Option>): Dialog {
        val p = palette(activity)
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        lateinit var d: Dialog
        options.forEach { o ->
            col.addView(sheetRow(activity, p, o.label, o.icon, selected = o.selected, iconTint = o.tint) { d.dismiss(); o.onClick() })
        }
        d = bottomSheet(activity, title, col)
        return d
    }

    /** Inline banner helper: shows [banner] for [ms] then hides it (undo / status messages). */
    class Banner(private val view: View) {
        private val handler = Handler(Looper.getMainLooper())
        private val hide = Runnable { view.visibility = View.GONE }
        fun show(ms: Long = 4500) {
            handler.removeCallbacks(hide)
            view.visibility = View.VISIBLE
            handler.postDelayed(hide, ms)
        }
        fun dismiss() { handler.removeCallbacks(hide); view.visibility = View.GONE }
    }

    fun FrameLayout.addCentered(v: View) = addView(v, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

    fun removeFromParent(v: View) { (v.parent as? ViewGroup)?.removeView(v) }

    /** Tactile haptic feedback honoring the user's system settings. */
    fun haptic(v: View, confirm: Boolean = false) {
        val code = if (confirm && Build.VERSION.SDK_INT >= 30) {
            android.view.HapticFeedbackConstants.CONFIRM
        } else {
            android.view.HapticFeedbackConstants.CLOCK_TICK
        }
        runCatching { v.performHapticFeedback(code) }
    }
}

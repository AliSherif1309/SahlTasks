package com.sahl.tasks

import android.annotation.TargetApi
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Sahl Core (light): crash capture + report screen, the shared base activity (language, theme,
 * edge-to-edge, system-bar appearance, Thmanyah font) and an isolated predictive-back helper.
 */
object SahlCore {
    const val UNION = "com.sahl.permission.UNION"

    /** Saves any crash and opens a minimal report screen (works even when the main screen crashes). */
    fun catchCrashes(c: Context) {
        if (Build.FINGERPRINT == "robolectric") return // never kill the JVM under unit tests
        val app = c.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, prev))
    }

    private class Handler(val app: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                val v = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName } catch (x: Exception) { "?" }
                val log = "${app.packageName} v$v (API ${Build.VERSION.SDK_INT})\n" + android.util.Log.getStackTraceString(e).take(8000)
                app.startActivity(Intent(app, SahlCrashActivity::class.java).putExtra(SahlCrashActivity.EXTRA_LOG, log)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            } catch (x: Exception) { prev?.uncaughtException(t, e) }
        }
    }
}

/**
 * Predictive back on API 33+ via [OnBackInvokedCallback], kept in its own class so older runtimes never
 * load the new types. Enable it only while there is something in-screen to close.
 */
class SahlBack(private val activity: Activity, private val onBack: () -> Unit) {
    private val impl: Any? = if (Build.VERSION.SDK_INT >= 33) Api33(activity, onBack) else null
    var enabled = false
        private set

    fun setEnabled(on: Boolean) {
        if (on == enabled) return
        enabled = on
        if (Build.VERSION.SDK_INT >= 33) (impl as Api33).set(on)
    }

    @TargetApi(33)
    private class Api33(val activity: Activity, onBack: () -> Unit) {
        private val callback = OnBackInvokedCallback { onBack() }
        fun set(on: Boolean) {
            runCatching {
                val d = activity.onBackInvokedDispatcher
                if (on) d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                else d.unregisterOnBackInvokedCallback(callback)
            }
        }
    }
}

/** Base for every themed screen: in-app language, Sahl palette, edge-to-edge and Thmanyah font. */
abstract class SahlActivity : Activity() {
    lateinit var p: SahlUi.Palette
        private set
    private var configStamp = ""

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(SahlUi.localize(newBase))
    }

    private fun currentStamp() = SahlUi.langPref(this) + "/" + SahlUi.themePref(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SahlCore.catchCrashes(this)
        p = SahlUi.palette(this)
        configStamp = currentStamp()
        SahlUi.edgeToEdge(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(p.bg))
    }

    /** setContentView + insets + system bar appearance (strictly after setContentView) + font. */
    fun setRoot(root: View) {
        root.layoutDirection = if (SahlUi.isArabic(this)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        setContentView(root)
        SahlUi.applyInsets(root)
        SahlUi.applySystemBarAppearance(this, p)
        SahlUi.applyFont(root)
    }

    override fun onResume() {
        super.onResume()
        if (configStamp != currentStamp()) recreate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        recreate()
    }

    fun dp(v: Int) = SahlUi.dp(this, v)
}

/** Localized date/time labels shared by the list and detail screens. */
object Fmt {
    fun today(): Long = LocalDate.now().toEpochDay()

    fun number(c: Context, count: Int): String =
        java.text.NumberFormat.getIntegerInstance(c.resources.configuration.locales[0]).format(count)

    fun date(c: Context, epochDay: Long, today: Long = today()): String = when (epochDay - today) {
        0L -> c.getString(R.string.today)
        1L -> c.getString(R.string.tomorrow)
        -1L -> c.getString(R.string.yesterday)
        else -> {
            val d = LocalDate.ofEpochDay(epochDay)
            val loc = c.resources.configuration.locales[0] ?: Locale.getDefault()
            val todayDate = LocalDate.ofEpochDay(today)
            val showYear = d.year != todayDate.year || (epochDay < today && d.monthValue != todayDate.monthValue)
            val pattern = if (showYear) "d MMM yyyy" else "EEE d MMM"
            d.format(DateTimeFormatter.ofPattern(pattern, loc))
        }
    }

    fun time(c: Context, minutes: Int): String {
        val loc = c.resources.configuration.locales[0] ?: Locale.getDefault()
        val t = java.time.LocalTime.of(minutes / 60, minutes % 60)
        val is24 = android.text.format.DateFormat.is24HourFormat(c)
        return t.format(DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", loc))
    }

    fun dateTime(c: Context, ms: Long): String {
        if (ms <= 0) return c.getString(R.string.never)
        val loc = c.resources.configuration.locales[0] ?: Locale.getDefault()
        val z = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        return z.format(DateTimeFormatter.ofPattern("d MMM, HH:mm", loc))
    }
}

/**
 * Crash report screen: bare platform Views with hard-coded colors, ZERO SahlUi dependency and every
 * step guarded by runCatching so the report itself can never crash.
 */
class SahlCrashActivity : Activity() {
    companion object { const val EXTRA_LOG = "log" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ar = runCatching { resources.configuration.locales[0].language == "ar" }.getOrDefault(false)
        val dark = runCatching {
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }.getOrDefault(false)
        val bg = if (dark) 0xFF0E1513.toInt() else 0xFFF4F1EA.toInt()
        val ink = if (dark) 0xFFE9EEEB.toInt() else 0xFF1D2421.toInt()
        val green = 0xFF0B5D4B.toInt()
        fun t(en: String, arabic: String) = if (ar) arabic else en
        val density = runCatching { resources.displayMetrics.density }.getOrDefault(2f)
        fun dp(v: Int) = (v * density + 0.5f).toInt()
        val log = runCatching { intent?.getStringExtra(EXTRA_LOG) }.getOrNull() ?: t("No report", "لا يوجد تقرير")

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(20), dp(40), dp(20), dp(24))
            layoutDirection = if (ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        runCatching {
            box.addView(TextView(this).apply {
                text = t("Sahl Tasks stopped", "توقف سهل للمهام")
                textSize = 22f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
            })
            box.addView(TextView(this).apply {
                text = t("Copy report", "نسخ التقرير")
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(12), dp(18), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply { setColor(green); cornerRadius = dp(22).toFloat() }
                setOnClickListener {
                    runCatching {
                        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("crash", log))
                        android.widget.Toast.makeText(this@SahlCrashActivity, t("Copied", "تم النسخ"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12); bottomMargin = dp(12)
            })
            box.addView(ScrollView(this).apply {
                addView(TextView(this@SahlCrashActivity).apply {
                    text = log
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(ink)
                    setTextIsSelectable(true)
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    textDirection = View.TEXT_DIRECTION_LTR
                })
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        runCatching { window.decorView.setBackgroundColor(bg) }
        setContentView(box)
    }
}

package com.sahl.tasks

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import java.util.Locale

/**
 * Lightweight Android Auto connection detection and preference/reply helpers.
 * Uses only platform APIs (no Car App Library dependency).
 */
internal object CarConnectionDetector {
    const val CAR_CONNECTION_URI = "content://androidx.car.app.connection"
    const val CAR_CONNECTION_STATE_COLUMN = "CarConnectionState"
    const val CAR_CONNECTION_TYPE_NOT_CONNECTED = 0

    private const val PREFS = "sahl_car_alerts"
    private const val KEY_ENABLED = "enabled"

    private val TRIM_CHARS = charArrayOf('.', '!', '?', '،', '؟', ';', '؛', ',', ' ', '\t', '\n', '\r', '"', '\'', '«', '»')

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    /** Returns true when car notifications should be used for a due reminder or explicit test alert. */
    fun shouldUseCarNotification(enabled: Boolean, carConnected: Boolean, isTest: Boolean = false): Boolean =
        enabled && (carConnected || isTest)

    fun shouldUseCarNotification(context: Context, isTest: Boolean = false): Boolean =
        shouldUseCarNotification(
            enabled = isEnabled(context),
            carConnected = if (isTest) false else isCarConnected(context),
            isTest = isTest,
        )

    /** Detects Android Auto projection or native car UI mode safely without throwing. */
    fun isCarConnected(context: Context): Boolean =
        isUiModeCar(context) || isContentProviderCarConnected(context)

    internal fun isUiModeCar(context: Context): Boolean = try {
        val uiMode = context.getSystemService(UiModeManager::class.java)
        uiMode?.currentModeType == Configuration.UI_MODE_TYPE_CAR
    } catch (_: Throwable) {
        false
    }

    internal fun isContentProviderCarConnected(context: Context): Boolean = try {
        val uri = Uri.parse(CAR_CONNECTION_URI)
        context.contentResolver.query(uri, arrayOf(CAR_CONNECTION_STATE_COLUMN), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return false
            val col = cursor.getColumnIndex(CAR_CONNECTION_STATE_COLUMN).let { if (it >= 0) it else 0 }
            if (cursor.isNull(col)) false
            else cursor.getInt(col) != CAR_CONNECTION_TYPE_NOT_CONNECTED
        } ?: false
    } catch (_: Throwable) {
        false
    }

    /** Returns true when an Android Auto voice/text reply means "mark done". */
    fun isCompleteReply(reply: CharSequence?): Boolean {
        val normalized = reply?.toString()
            ?.trim(*TRIM_CHARS)
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() }
            ?: return false
        return normalized == "done" || normalized == "تم"
    }
}

package com.sahl.tasks

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Sahl Union reader for `content://com.sahl.adhan.union/prayer_state`.
 *
 * Call [query] on a background thread. When SahlAdhan is absent, outdated, or denies the
 * shared permission (e.g., debug builds), every method falls back gracefully to local clock
 * periods and sensible default anchor hours.
 */
object SahlPrayerStateClient {
    const val AUTHORITY = "com.sahl.adhan.union"
    const val PRAYER_STATE_URI_STRING = "content://com.sahl.adhan.union/prayer_state"

    const val PKG_SAHL_ADHAN = "com.sahl.adhan"
    const val PKG_SAHL_PHONE = "com.sahl.phone"
    const val PKG_SAHL_QURAN = "com.aly.sahlquran"

    const val COL_NEXT_PRAYER_NAME = "next_prayer_name"
    const val COL_NEXT_PRAYER_EPOCH_MS = "next_prayer_epoch_ms"
    const val COL_IN_PRAYER_WINDOW = "in_prayer_window"
    const val COL_TIME_OF_DAY_PERIOD = "time_of_day_period"
    const val COL_IS_FRIDAY = "is_friday"
    const val COL_GENTLE_REMEMBRANCE_ENABLED = "gentle_remembrance_enabled"

    const val PREF_GENTLE_REMEMBRANCE = "gentle_remembrance_enabled"
    const val DEFAULT_AFTER_PRAYER_OFFSET_MIN = 15

    enum class TimeOfDayPeriod {
        MORNING,
        MIDDAY,
        AFTERNOON,
        EVENING,
        NIGHT,
    }

    enum class WhisperKind {
        MORNING,
        FRIDAY,
        GENERAL,
    }

    data class PrayerState(
        val nextPrayerName: String,
        val nextPrayerEpochMs: Long,
        val inPrayerWindow: Boolean,
        val timeOfDayPeriod: TimeOfDayPeriod,
        val isFriday: Boolean,
        val gentleRemembranceEnabled: Boolean,
        val fromUnion: Boolean,
    )

    val defaultPrayerMinutes: Map<String, Int> = linkedMapOf(
        "FAJR" to 5 * 60 + 30,     // 05:30
        "DHUHR" to 12 * 60 + 30,   // 12:30
        "ASR" to 15 * 60 + 45,     // 15:45
        "MAGHRIB" to 18 * 60 + 15, // 18:15
        "ISHA" to 20 * 60,         // 20:00
    )

    fun query(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): PrayerState {
        val fallback = fallbackState(nowMs, zone)
        return runCatching {
            val uri = Uri.parse(PRAYER_STATE_URI_STRING)
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) parseCursor(cursor, fallback) else fallback
            } ?: fallback
        }.getOrDefault(fallback)
    }

    internal fun parseCursor(cursor: Cursor, fallback: PrayerState): PrayerState {
        val nextName = cursor.readString(COL_NEXT_PRAYER_NAME)?.trim().orEmpty()
        val nextEpoch = cursor.readLong(COL_NEXT_PRAYER_EPOCH_MS) ?: fallback.nextPrayerEpochMs
        val inWindow = cursor.readBoolean(COL_IN_PRAYER_WINDOW) ?: false
        val periodRaw = cursor.readString(COL_TIME_OF_DAY_PERIOD)
        val period = parsePeriod(periodRaw) ?: fallback.timeOfDayPeriod
        val isFriday = cursor.readBoolean(COL_IS_FRIDAY) ?: fallback.isFriday
        val gentleEnabled = cursor.readBoolean(COL_GENTLE_REMEMBRANCE_ENABLED) ?: true
        return PrayerState(
            nextPrayerName = nextName.uppercase(),
            nextPrayerEpochMs = nextEpoch,
            inPrayerWindow = inWindow,
            timeOfDayPeriod = period,
            isFriday = isFriday,
            gentleRemembranceEnabled = gentleEnabled,
            fromUnion = true,
        )
    }

    /** Pure-JVM parsing helper used by unit tests and cursor mappers. */
    fun parseMap(
        row: Map<String, Any?>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): PrayerState {
        val fallback = fallbackState(nowMs, zone)
        if (row.isEmpty()) return fallback
        val nextName = (row[COL_NEXT_PRAYER_NAME] as? String)?.trim().orEmpty().uppercase()
        val nextEpoch = row[COL_NEXT_PRAYER_EPOCH_MS].asLongOrNull() ?: fallback.nextPrayerEpochMs
        val inWindow = row[COL_IN_PRAYER_WINDOW].asBooleanOrNull() ?: false
        val period = parsePeriod(row[COL_TIME_OF_DAY_PERIOD] as? String) ?: fallback.timeOfDayPeriod
        val isFriday = row[COL_IS_FRIDAY].asBooleanOrNull() ?: fallback.isFriday
        val gentleEnabled = row[COL_GENTLE_REMEMBRANCE_ENABLED].asBooleanOrNull() ?: true
        return PrayerState(
            nextPrayerName = nextName,
            nextPrayerEpochMs = nextEpoch,
            inPrayerWindow = inWindow,
            timeOfDayPeriod = period,
            isFriday = isFriday,
            gentleRemembranceEnabled = gentleEnabled,
            fromUnion = true,
        )
    }

    fun fallbackState(
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): PrayerState {
        val zoned = Instant.ofEpochMilli(nowMs).atZone(zone)
        val minutes = zoned.hour * 60 + zoned.minute
        val period = localPeriodForMinutes(minutes)
        val isFriday = zoned.dayOfWeek == DayOfWeek.FRIDAY
        val nextPrayer = nextPrayerNameForMinutes(minutes)
        return PrayerState(
            nextPrayerName = nextPrayer,
            nextPrayerEpochMs = 0L,
            inPrayerWindow = false,
            timeOfDayPeriod = period,
            isFriday = isFriday,
            gentleRemembranceEnabled = true,
            fromUnion = false,
        )
    }

    fun localPeriodForMinutes(minutesOfDay: Int): TimeOfDayPeriod = when (minutesOfDay.coerceIn(0, 1439)) {
        in 4 * 60 until 12 * 60 -> TimeOfDayPeriod.MORNING
        in 12 * 60 until 15 * 60 -> TimeOfDayPeriod.MIDDAY
        in 15 * 60 until 18 * 60 -> TimeOfDayPeriod.AFTERNOON
        in 18 * 60 until 21 * 60 -> TimeOfDayPeriod.EVENING
        else -> TimeOfDayPeriod.NIGHT
    }

    fun parsePeriod(raw: String?): TimeOfDayPeriod? = when (raw?.trim()?.uppercase()) {
        "FAJR", "SUNRISE", "DHUHA", "MORNING", "EARLY_MORNING", "DAWN" -> TimeOfDayPeriod.MORNING
        "DHUHR", "MIDDAY", "NOON" -> TimeOfDayPeriod.MIDDAY
        "ASR", "AFTERNOON" -> TimeOfDayPeriod.AFTERNOON
        "MAGHRIB", "EVENING", "SUNSET", "DUSK" -> TimeOfDayPeriod.EVENING
        "ISHA", "NIGHT", "QIYAM", "TAHAJJUD", "LAST_THIRD" -> TimeOfDayPeriod.NIGHT
        else -> null
    }

    private fun nextPrayerNameForMinutes(minutesOfDay: Int): String = when {
        minutesOfDay < (defaultPrayerMinutes["FAJR"] ?: 330) -> "FAJR"
        minutesOfDay < (defaultPrayerMinutes["DHUHR"] ?: 750) -> "DHUHR"
        minutesOfDay < (defaultPrayerMinutes["ASR"] ?: 945) -> "ASR"
        minutesOfDay < (defaultPrayerMinutes["MAGHRIB"] ?: 1095) -> "MAGHRIB"
        minutesOfDay < (defaultPrayerMinutes["ISHA"] ?: 1200) -> "ISHA"
        else -> "FAJR"
    }

    fun isLocalGentleRemembranceEnabled(context: Context): Boolean =
        SahlUi.prefs(context).getBoolean(PREF_GENTLE_REMEMBRANCE, true)

    fun setLocalGentleRemembranceEnabled(context: Context, enabled: Boolean) {
        SahlUi.prefs(context).edit().putBoolean(PREF_GENTLE_REMEMBRANCE, enabled).apply()
    }

    /**
     * Unified gating: active only when the local SahlTasks toggle is ON AND SahlAdhan
     * (when installed/connected) has not disabled `gentle_remembrance_enabled`.
     */
    fun isGentleRemembranceActive(localEnabled: Boolean, state: PrayerState): Boolean =
        localEnabled && (!state.fromUnion || state.gentleRemembranceEnabled)

    fun isGentleRemembranceActive(context: Context, state: PrayerState): Boolean =
        isGentleRemembranceActive(isLocalGentleRemembranceEnabled(context), state)

    /** Selects the calm single-line daily whisper for empty Today / Inbox states. */
    fun selectWhisper(state: PrayerState): WhisperKind = when {
        state.isFriday -> WhisperKind.FRIDAY
        state.timeOfDayPeriod == TimeOfDayPeriod.MORNING -> WhisperKind.MORNING
        else -> WhisperKind.GENERAL
    }

    fun whisperRes(kind: WhisperKind): Int = when (kind) {
        WhisperKind.MORNING -> R.string.whisper_morning
        WhisperKind.FRIDAY -> R.string.whisper_friday
        WhisperKind.GENERAL -> R.string.whisper_general
    }

    /** Normalizes bare prayer keys like "fajr" or anchored keys like "FAJR:+15". */
    fun normalizeAnchor(anchor: String, defaultOffsetMin: Int = DEFAULT_AFTER_PRAYER_OFFSET_MIN): String {
        val clean = anchor.trim()
        if (clean.isEmpty()) return ""
        val prayer = clean.substringBefore(':').uppercase()
        if (prayer !in AdhanUnionBridge.prayers) return ""
        val offset = clean.substringAfter(':', "").toIntOrNull()?.coerceIn(-120, 120) ?: defaultOffsetMin
        return if (offset >= 0) "$prayer:+$offset" else "$prayer:$offset"
    }

    /**
     * Resolves a prayer anchor (e.g. "FAJR:+15") to local minute-of-day (0..1439).
     * Uses exact live times from SahlAdhan when available, or sensible default hours offline.
     */
    fun resolveAnchorTimeMinutes(
        anchor: String,
        dayEpoch: Long,
        entries: List<AdhanUnionBridge.Prayer>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int? {
        val normalized = normalizeAnchor(anchor)
        if (normalized.isEmpty()) return null
        val live = AdhanUnionBridge.resolve(normalized, dayEpoch, entries, zone)
        if (live != null) {
            val zdt = Instant.ofEpochMilli(live).atZone(zone)
            return zdt.hour * 60 + zdt.minute
        }
        val prayer = normalized.substringBefore(':')
        val offset = normalized.substringAfter(':', "0").toIntOrNull() ?: 0
        val base = defaultPrayerMinutes[prayer] ?: return null
        return (base + offset).coerceIn(0, 1439)
    }

    /**
     * Resolves a prayer anchor to epoch millis, preferring SahlAdhan and falling back to
     * default local hours when SahlAdhan is unavailable.
     */
    fun resolveAnchorEpochMillis(
        anchor: String,
        dayEpoch: Long,
        entries: List<AdhanUnionBridge.Prayer>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val normalized = normalizeAnchor(anchor)
        if (normalized.isEmpty()) return null
        AdhanUnionBridge.resolve(normalized, dayEpoch, entries, zone)?.let { return it }
        val minutes = resolveAnchorTimeMinutes(normalized, dayEpoch, entries, zone) ?: return null
        return LocalDate.ofEpochDay(dayEpoch)
            .atStartOfDay()
            .plusMinutes(minutes.toLong())
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
    }

    fun isPackageInstalled(context: Context, packageName: String): Boolean = try {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Throwable) {
        false
    }

    fun launchCompanionApp(context: Context, packageName: String): Boolean =
        SahlUnionDiscovery.launch(context, packageName)

    private fun Cursor.readString(name: String): String? {
        val idx = getColumnIndex(name)
        if (idx < 0 || isNull(idx)) return null
        return runCatching { getString(idx) }.getOrNull()
    }

    private fun Cursor.readLong(name: String): Long? {
        val idx = getColumnIndex(name)
        if (idx < 0 || isNull(idx)) return null
        return runCatching { getLong(idx) }.getOrNull()
    }

    private fun Cursor.readBoolean(name: String): Boolean? {
        val idx = getColumnIndex(name)
        if (idx < 0 || isNull(idx)) return null
        return runCatching {
            when (getType(idx)) {
                Cursor.FIELD_TYPE_INTEGER -> getInt(idx) != 0
                Cursor.FIELD_TYPE_STRING -> getString(idx)?.asBooleanOrNull()
                else -> null
            }
        }.getOrNull()
    }

    private fun Any?.asLongOrNull(): Long? = when (this) {
        is Long -> this
        is Number -> this.toLong()
        is String -> this.trim().toLongOrNull()
        else -> null
    }

    private fun Any?.asBooleanOrNull(): Boolean? = when (this) {
        is Boolean -> this
        is Number -> this.toInt() != 0
        is String -> when (this.trim().lowercase()) {
            "1", "true", "yes" -> true
            "0", "false", "no" -> false
            else -> null
        }
        else -> null
    }
}

package com.sahl.tasks

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure-JVM prayer-anchored scheduling & prayer-window conflict guard helper.
 *
 * Uses live prayer times from [AdhanUnionBridge] when available and gracefully falls back
 * to [SahlPrayerStateClient.defaultPrayerMinutes] when offline or unlinked.
 */
object PrayerScheduleHelper {
    const val DEFAULT_AFTER_PRAYER_MIN = 20
    const val FRIDAY_DHUHR_AFTER_MIN = 45
    const val DEFAULT_BEFORE_PRAYER_MIN = 10

    enum class PrayerSlot(val key: String, val prayerIndex: Int) {
        AFTER_FAJR("FAJR", 0),
        AFTER_DHUHR("DHUHR", 1),
        AFTER_ASR("ASR", 2),
        AFTER_MAGHRIB("MAGHRIB", 3),
        AFTER_ISHA("ISHA", 4),
    }

    data class ResolvedSlot(
        val slot: PrayerSlot,
        val anchor: String,
        val prayerTimeMin: Int,
        val offsetMin: Int,
        val resolvedTimeMin: Int,
        val resolvedEpochMs: Long,
        val isJumuah: Boolean,
        val fromUnion: Boolean,
    )

    data class PrayerConflict(
        val prayerKey: String,
        val prayerIndex: Int,
        val prayerTimeMin: Int,
        val windowMinutes: Int,
        val isJumuah: Boolean,
        val shiftAfterMin: Int,
        val shiftAfterMs: Long,
        val shiftBeforeMin: Int,
        val shiftBeforeMs: Long,
        val suggestedAfterAnchor: String,
        val fromUnion: Boolean,
    )

    private data class BasePrayer(
        val key: String,
        val index: Int,
        val timeMin: Int,
        val epochMs: Long,
        val fromUnion: Boolean,
    )

    fun isFriday(dayEpoch: Long): Boolean =
        LocalDate.ofEpochDay(dayEpoch).dayOfWeek == DayOfWeek.FRIDAY

    fun afterPrayerOffsetMin(
        prayerKey: String,
        dayEpoch: Long,
        defaultAfterMin: Int = DEFAULT_AFTER_PRAYER_MIN,
        fridayDhuhrMin: Int = FRIDAY_DHUHR_AFTER_MIN,
    ): Int = if (isFriday(dayEpoch) && prayerKey.equals("DHUHR", ignoreCase = true)) {
        fridayDhuhrMin
    } else {
        defaultAfterMin
    }

    /** Resolves the 5 daily 1-tap prayer-anchored slots for [dayEpoch]. */
    fun resolveSlots(
        dayEpoch: Long,
        entries: List<AdhanUnionBridge.Prayer>,
        zone: ZoneId = ZoneId.systemDefault(),
        defaultAfterMin: Int = DEFAULT_AFTER_PRAYER_MIN,
        fridayDhuhrMin: Int = FRIDAY_DHUHR_AFTER_MIN,
    ): List<ResolvedSlot> {
        val bases = resolveBasePrayers(dayEpoch, entries, zone)
        return PrayerSlot.entries.map { slot ->
            val base = bases[slot.prayerIndex]
            val offset = afterPrayerOffsetMin(slot.key, dayEpoch, defaultAfterMin, fridayDhuhrMin)
            val isJumuah = slot == PrayerSlot.AFTER_DHUHR && isFriday(dayEpoch)
            ResolvedSlot(
                slot = slot,
                anchor = "${slot.key}:+$offset",
                prayerTimeMin = base.timeMin,
                offsetMin = offset,
                resolvedTimeMin = (base.timeMin + offset).coerceIn(0, 1439),
                resolvedEpochMs = base.epochMs + offset * 60_000L,
                isJumuah = isJumuah,
                fromUnion = base.fromUnion,
            )
        }
    }

    /**
     * Checks whether a manually chosen [timeMin] (0..1439) on [dayEpoch] overlaps any fard
     * prayer window `[Adhan, Adhan + windowMin)`.
     *
     * Exclusive upper bound ensures that tapping "Shift After Prayer" (which lands exactly at
     * `Adhan + windowMin`) immediately clears the warning.
     */
    fun detectConflict(
        timeMin: Int,
        dayEpoch: Long,
        entries: List<AdhanUnionBridge.Prayer>,
        zone: ZoneId = ZoneId.systemDefault(),
        windowMin: Int = DEFAULT_AFTER_PRAYER_MIN,
        fridayDhuhrWindowMin: Int = FRIDAY_DHUHR_AFTER_MIN,
        beforeBufferMin: Int = DEFAULT_BEFORE_PRAYER_MIN,
    ): PrayerConflict? {
        if (timeMin !in 0..1439) return null
        val bases = resolveBasePrayers(dayEpoch, entries, zone)
        val friday = isFriday(dayEpoch)
        for (base in bases) {
            val isJumuah = base.key == "DHUHR" && friday
            val effectiveWindow = if (isJumuah) fridayDhuhrWindowMin else windowMin
            val start = base.timeMin
            val end = base.timeMin + effectiveWindow
            if (timeMin in start until end) {
                return PrayerConflict(
                    prayerKey = base.key,
                    prayerIndex = base.index,
                    prayerTimeMin = base.timeMin,
                    windowMinutes = effectiveWindow,
                    isJumuah = isJumuah,
                    shiftAfterMin = end.coerceIn(0, 1439),
                    shiftAfterMs = base.epochMs + effectiveWindow * 60_000L,
                    shiftBeforeMin = (start - beforeBufferMin).coerceIn(0, 1439),
                    shiftBeforeMs = base.epochMs - beforeBufferMin * 60_000L,
                    suggestedAfterAnchor = "${base.key}:+$effectiveWindow",
                    fromUnion = base.fromUnion,
                )
            }
        }
        return null
    }

    private fun resolveBasePrayers(
        dayEpoch: Long,
        entries: List<AdhanUnionBridge.Prayer>,
        zone: ZoneId,
    ): List<BasePrayer> {
        val date = LocalDate.ofEpochDay(dayEpoch)
        return AdhanUnionBridge.prayers.mapIndexed { index, key ->
            val live = entries.firstOrNull {
                it.index == index &&
                    Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate().toEpochDay() == dayEpoch
            }
            if (live != null) {
                val zdt = Instant.ofEpochMilli(live.timeMillis).atZone(zone)
                BasePrayer(
                    key = key,
                    index = index,
                    timeMin = zdt.hour * 60 + zdt.minute,
                    epochMs = live.timeMillis,
                    fromUnion = true,
                )
            } else {
                val fallbackMin = SahlPrayerStateClient.defaultPrayerMinutes[key] ?: (12 * 60)
                val fallbackEpoch = date.atStartOfDay()
                    .plusMinutes(fallbackMin.toLong())
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli()
                BasePrayer(
                    key = key,
                    index = index,
                    timeMin = fallbackMin,
                    epochMs = fallbackEpoch,
                    fromUnion = false,
                )
            }
        }
    }
}

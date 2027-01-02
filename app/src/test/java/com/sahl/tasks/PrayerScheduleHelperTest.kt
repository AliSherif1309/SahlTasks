package com.sahl.tasks

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerScheduleHelperTest {

    private val zone = ZoneId.of("Africa/Cairo")
    private val thursday = LocalDate.of(2026, 12, 24)
    private val friday = LocalDate.of(2026, 12, 25)

    private fun prayersFor(date: LocalDate): List<AdhanUnionBridge.Prayer> {
        fun ms(h: Int, m: Int) = LocalDateTime.of(date.year, date.monthValue, date.dayOfMonth, h, m)
            .atZone(zone).toInstant().toEpochMilli()
        return listOf(
            AdhanUnionBridge.Prayer(0, ms(5, 10)),  // Fajr
            AdhanUnionBridge.Prayer(1, ms(12, 0)),  // Dhuhr
            AdhanUnionBridge.Prayer(2, ms(14, 40)), // Asr
            AdhanUnionBridge.Prayer(3, ms(17, 2)),  // Maghrib
            AdhanUnionBridge.Prayer(4, ms(18, 25)), // Isha
        )
    }

    @Test
    fun resolvesAllFiveAfterPrayerSlotsWithDefault20MinBuffer() {
        val day = thursday.toEpochDay()
        val entries = prayersFor(thursday)
        val slots = PrayerScheduleHelper.resolveSlots(day, entries, zone)

        assertEquals(5, slots.size)
        assertEquals(
            listOf("FAJR:+20", "DHUHR:+20", "ASR:+20", "MAGHRIB:+20", "ISHA:+20"),
            slots.map { it.anchor }
        )
        assertEquals(
            listOf(5 * 60 + 30, 12 * 60 + 20, 15 * 60, 17 * 60 + 22, 18 * 60 + 45),
            slots.map { it.resolvedTimeMin }
        )
        assertTrue(slots.all { it.fromUnion && !it.isJumuah })
    }

    @Test
    fun fridayDhuhrUses45MinJumuahBuffer() {
        val day = friday.toEpochDay()
        val entries = prayersFor(friday)
        val slots = PrayerScheduleHelper.resolveSlots(day, entries, zone)
        val dhuhr = slots.first { it.slot == PrayerScheduleHelper.PrayerSlot.AFTER_DHUHR }

        assertEquals("DHUHR:+45", dhuhr.anchor)
        assertEquals(45, dhuhr.offsetMin)
        assertEquals(12 * 60 + 45, dhuhr.resolvedTimeMin)
        assertTrue(dhuhr.isJumuah)

        // Other prayers still use 20m on Friday.
        val asr = slots.first { it.slot == PrayerScheduleHelper.PrayerSlot.AFTER_ASR }
        assertEquals("ASR:+20", asr.anchor)
        assertFalse(asr.isJumuah)
    }

    @Test
    fun detectsConflictInsideWindowAndClearsOutsideBoundaries() {
        val day = thursday.toEpochDay()
        val entries = prayersFor(thursday) // Asr = 14:40

        // 1 min before Asr is safe.
        assertNull(PrayerScheduleHelper.detectConflict(14 * 60 + 39, day, entries, zone))

        // At Asr adhan -> conflict.
        val atAsr = PrayerScheduleHelper.detectConflict(14 * 60 + 40, day, entries, zone)
        assertNotNull(atAsr)
        assertEquals("ASR", atAsr!!.prayerKey)
        assertFalse(atAsr.isJumuah)
        assertEquals(15 * 60, atAsr.shiftAfterMin)
        assertEquals(14 * 60 + 30, atAsr.shiftBeforeMin)
        assertEquals("ASR:+20", atAsr.suggestedAfterAnchor)
        assertEquals(entries[2].timeMillis + 20 * 60_000L, atAsr.shiftAfterMs)
        assertEquals(entries[2].timeMillis - 10 * 60_000L, atAsr.shiftBeforeMs)

        // Last minute inside window (14:59) -> conflict.
        assertNotNull(PrayerScheduleHelper.detectConflict(14 * 60 + 59, day, entries, zone))

        // Exact shiftAfterMin (15:00) -> safe (no re-trigger after 1-tap shift).
        assertNull(PrayerScheduleHelper.detectConflict(15 * 60, day, entries, zone))
    }

    @Test
    fun fridayJumuahConflictWindowSpans45Minutes() {
        val day = friday.toEpochDay()
        val entries = prayersFor(friday) // Dhuhr = 12:00

        // 12:30 is outside a normal 20m Dhuhr window, but inside Friday's 45m Jumuah window!
        val conflict = PrayerScheduleHelper.detectConflict(12 * 60 + 30, day, entries, zone)
        assertNotNull(conflict)
        assertEquals("DHUHR", conflict!!.prayerKey)
        assertTrue(conflict.isJumuah)
        assertEquals(45, conflict.windowMinutes)
        assertEquals(12 * 60 + 45, conflict.shiftAfterMin)
        assertEquals(11 * 60 + 50, conflict.shiftBeforeMin)
        assertEquals("DHUHR:+45", conflict.suggestedAfterAnchor)
        assertEquals(entries[1].timeMillis + 45 * 60_000L, conflict.shiftAfterMs)
        assertEquals(entries[1].timeMillis - 10 * 60_000L, conflict.shiftBeforeMs)

        // 12:45 (exact shift after) is safe.
        assertNull(PrayerScheduleHelper.detectConflict(12 * 60 + 45, day, entries, zone))

        // On Thursday, 12:30 is NOT a conflict.
        assertNull(PrayerScheduleHelper.detectConflict(12 * 60 + 30, thursday.toEpochDay(), prayersFor(thursday), zone))
    }

    @Test
    fun fallsBackToDefaultPrayerTimesWhenUnionIsEmpty() {
        val day = thursday.toEpochDay()
        val slots = PrayerScheduleHelper.resolveSlots(day, emptyList(), zone)
        assertEquals(5, slots.size)
        assertTrue(slots.none { it.fromUnion })
        val fajr = slots.first()
        assertEquals(5 * 60 + 50, fajr.resolvedTimeMin) // default 05:30 + 20m
    }
}

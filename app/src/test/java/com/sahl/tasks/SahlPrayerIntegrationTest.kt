package com.sahl.tasks

import android.database.MatrixCursor
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SahlPrayerIntegrationTest {

    private val zone = ZoneId.of("Africa/Cairo")

    @Test
    fun parseMapHandlesFullUnionRow() {
        val nextEpoch = LocalDateTime.of(2026, 12, 25, 15, 5).atZone(zone).toInstant().toEpochMilli()
        val parsed = SahlPrayerStateClient.parseMap(
            mapOf(
                SahlPrayerStateClient.COL_NEXT_PRAYER_NAME to "asr",
                SahlPrayerStateClient.COL_NEXT_PRAYER_EPOCH_MS to nextEpoch,
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW to 1,
                SahlPrayerStateClient.COL_TIME_OF_DAY_PERIOD to "midday",
                SahlPrayerStateClient.COL_IS_FRIDAY to 1,
                SahlPrayerStateClient.COL_GENTLE_REMEMBRANCE_ENABLED to 0,
            ),
            nowMs = nextEpoch - 30 * 60_000L,
            zone = zone,
        )
        assertTrue(parsed.fromUnion)
        assertEquals("ASR", parsed.nextPrayerName)
        assertEquals(nextEpoch, parsed.nextPrayerEpochMs)
        assertTrue(parsed.inPrayerWindow)
        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.MIDDAY, parsed.timeOfDayPeriod)
        assertTrue(parsed.isFriday)
        assertFalse(parsed.gentleRemembranceEnabled)
    }

    @Test
    fun parseCursorGracefullyUsesDefaultsForMissingColumns() {
        val now = LocalDateTime.of(2026, 12, 25, 8, 0).atZone(zone).toInstant().toEpochMilli() // Friday morning
        val fallback = SahlPrayerStateClient.fallbackState(now, zone)
        val cursor = MatrixCursor(
            arrayOf(
                SahlPrayerStateClient.COL_NEXT_PRAYER_NAME,
                SahlPrayerStateClient.COL_IN_PRAYER_WINDOW,
            )
        )
        cursor.addRow(arrayOf("DHUHR", 0))
        cursor.moveToFirst()
        val parsed = SahlPrayerStateClient.parseCursor(cursor, fallback)
        cursor.close()

        assertTrue(parsed.fromUnion)
        assertEquals("DHUHR", parsed.nextPrayerName)
        assertFalse(parsed.inPrayerWindow)
        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.MORNING, parsed.timeOfDayPeriod)
        assertTrue(parsed.isFriday)
        assertTrue(parsed.gentleRemembranceEnabled)
    }

    @Test
    fun standaloneFallbackComputesLocalPeriodAndFriday() {
        val fridayMorning = LocalDateTime.of(2026, 12, 25, 7, 30).atZone(zone).toInstant().toEpochMilli()
        val state = SahlPrayerStateClient.fallbackState(fridayMorning, zone)
        assertFalse(state.fromUnion)
        assertTrue(state.isFriday)
        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.MORNING, state.timeOfDayPeriod)
        assertEquals("DHUHR", state.nextPrayerName)
        assertTrue(state.gentleRemembranceEnabled)

        val mondayNight = LocalDateTime.of(2026, 12, 28, 22, 15).atZone(zone).toInstant().toEpochMilli()
        val nightState = SahlPrayerStateClient.fallbackState(mondayNight, zone)
        assertFalse(nightState.isFriday)
        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.NIGHT, nightState.timeOfDayPeriod)
        assertEquals("FAJR", nightState.nextPrayerName)

        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.MIDDAY, SahlPrayerStateClient.localPeriodForMinutes(13 * 60))
        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.AFTERNOON, SahlPrayerStateClient.localPeriodForMinutes(16 * 60))
        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.EVENING, SahlPrayerStateClient.localPeriodForMinutes(19 * 60))
    }

    @Test
    fun queryWithoutInstalledProviderFallsBackCleanly() {
        val context = RuntimeEnvironment.getApplication()
        val now = LocalDateTime.of(2026, 12, 28, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val state = SahlPrayerStateClient.query(context, now, zone)
        assertFalse(state.fromUnion)
        assertEquals(SahlPrayerStateClient.TimeOfDayPeriod.MORNING, state.timeOfDayPeriod)
        assertTrue(state.gentleRemembranceEnabled)
    }

    @Test
    fun worshipHabitTemplatesCreateAnchoredHabitsAndCompanionLinks() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(5, WorshipHabitTemplates.all.size)

        val day = LocalDate.of(2026, 12, 25).toEpochDay()
        val liveFajr = LocalDateTime.of(2026, 12, 25, 5, 10).atZone(zone).toInstant().toEpochMilli()
        val entries = listOf(AdhanUnionBridge.Prayer(0, liveFajr))

        val adhkarTpl = WorshipHabitTemplates.all.first { it.id == "adhkar" }
        val adhkar = WorshipHabitTemplates.toHabit(adhkarTpl, "Morning & Evening Adhkar", "h1", day, entries, zone)
        assertEquals("FAJR:+15", adhkar.prayerAnchor)
        assertEquals(5 * 60 + 25, adhkar.reminderTimeMin)
        assertEquals(HabitFrequency.DAILY, adhkar.frequencyType)
        assertEquals(HabitGoal.CHECK, adhkar.goalType)
        assertEquals(SahlPrayerStateClient.PKG_SAHL_ADHAN, WorshipHabitTemplates.companionFor(context, adhkar)?.first)

        val quranTpl = WorshipHabitTemplates.all.first { it.id == "quran_wird" }
        val quran = WorshipHabitTemplates.toHabit(quranTpl, "ورد القرآن اليومي", "h2", day, emptyList(), zone)
        assertEquals("FAJR:+30", quran.prayerAnchor)
        assertEquals(6 * 60, quran.reminderTimeMin) // fallback 05:30 + 30m
        assertEquals(SahlPrayerStateClient.PKG_SAHL_QURAN, WorshipHabitTemplates.companionFor(context, quran)?.first)

        val silatTpl = WorshipHabitTemplates.all.first { it.id == "silat_rahim" }
        val silat = WorshipHabitTemplates.toHabit(silatTpl, "Custom Family Call", "h3", day, emptyList(), zone)
        assertNull(WorshipHabitTemplates.companionFor(context, silat))
        WorshipHabitTemplates.bindCompanion(context, silat.id, SahlPrayerStateClient.PKG_SAHL_PHONE)
        assertEquals(SahlPrayerStateClient.PKG_SAHL_PHONE, WorshipHabitTemplates.companionFor(context, silat)?.first)

        val duhaTpl = WorshipHabitTemplates.all.first { it.id == "duha" }
        val duha = WorshipHabitTemplates.toHabit(duhaTpl, "Duha Prayer", "h4", day, emptyList(), zone)
        assertEquals("FAJR:+120", duha.prayerAnchor)
        assertEquals(7 * 60 + 30, duha.reminderTimeMin)

        val witrTpl = WorshipHabitTemplates.all.first { it.id == "witr" }
        val witr = WorshipHabitTemplates.toHabit(witrTpl, "Witr Prayer", "h5", day, emptyList(), zone)
        assertEquals("ISHA:+60", witr.prayerAnchor)
        assertEquals(21 * 60, witr.reminderTimeMin)
    }

    @Test
    fun prayerAnchorTimeResolutionPrefersLiveAdhanAndFallsBackToDefaults() {
        val day = LocalDate.of(2026, 12, 25).toEpochDay()
        val liveMaghrib = LocalDateTime.of(2026, 12, 25, 17, 2).atZone(zone).toInstant().toEpochMilli()
        val liveEntries = listOf(AdhanUnionBridge.Prayer(3, liveMaghrib))

        assertEquals(17 * 60 + 17, SahlPrayerStateClient.resolveAnchorTimeMinutes("MAGHRIB:+15", day, liveEntries, zone))
        assertEquals(18 * 60 + 30, SahlPrayerStateClient.resolveAnchorTimeMinutes("MAGHRIB:+15", day, emptyList(), zone))
        assertEquals("FAJR:+15", SahlPrayerStateClient.normalizeAnchor("fajr"))
        assertNull(SahlPrayerStateClient.resolveAnchorTimeMinutes("UNKNOWN:+15", day, liveEntries, zone))

        val epochLive = SahlPrayerStateClient.resolveAnchorEpochMillis("MAGHRIB:+15", day, liveEntries, zone)
        assertNotNull(epochLive)
        assertEquals(liveMaghrib + 15 * 60_000L, epochLive)

        val epochFallback = SahlPrayerStateClient.resolveAnchorEpochMillis("ISHA:+15", day, emptyList(), zone)
        assertEquals(
            LocalDateTime.of(2026, 12, 25, 20, 15).atZone(zone).toInstant().toEpochMilli(),
            epochFallback,
        )
    }

    @Test
    fun gentleRemembranceGatingRespectsBothLocalToggleAndSahlAdhan() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(SahlPrayerStateClient.isLocalGentleRemembranceEnabled(context))

        val standalone = SahlPrayerStateClient.fallbackState()
        val unionOn = standalone.copy(fromUnion = true, gentleRemembranceEnabled = true)
        val unionOff = standalone.copy(fromUnion = true, gentleRemembranceEnabled = false)

        assertTrue(SahlPrayerStateClient.isGentleRemembranceActive(true, standalone))
        assertFalse(SahlPrayerStateClient.isGentleRemembranceActive(false, standalone))
        assertTrue(SahlPrayerStateClient.isGentleRemembranceActive(true, unionOn))
        assertFalse(SahlPrayerStateClient.isGentleRemembranceActive(true, unionOff))
        assertFalse(SahlPrayerStateClient.isGentleRemembranceActive(false, unionOn))

        SahlPrayerStateClient.setLocalGentleRemembranceEnabled(context, false)
        assertFalse(SahlPrayerStateClient.isGentleRemembranceActive(context, unionOn))
        SahlPrayerStateClient.setLocalGentleRemembranceEnabled(context, true)
        assertTrue(SahlPrayerStateClient.isGentleRemembranceActive(context, unionOn))
        assertFalse(SahlPrayerStateClient.isGentleRemembranceActive(context, unionOff))
    }

    @Test
    fun whisperSelectionMatchesFridayMorningAndGeneralStates() {
        val fridayMorning = SahlPrayerStateClient.PrayerState(
            nextPrayerName = "DHUHR",
            nextPrayerEpochMs = 0L,
            inPrayerWindow = false,
            timeOfDayPeriod = SahlPrayerStateClient.TimeOfDayPeriod.MORNING,
            isFriday = true,
            gentleRemembranceEnabled = true,
            fromUnion = false,
        )
        assertEquals(SahlPrayerStateClient.WhisperKind.FRIDAY, SahlPrayerStateClient.selectWhisper(fridayMorning))
        assertEquals(SahlPrayerStateClient.WhisperKind.MORNING, SahlPrayerStateClient.selectWhisper(fridayMorning.copy(isFriday = false)))
        assertEquals(
            SahlPrayerStateClient.WhisperKind.GENERAL,
            SahlPrayerStateClient.selectWhisper(fridayMorning.copy(isFriday = false, timeOfDayPeriod = SahlPrayerStateClient.TimeOfDayPeriod.EVENING)),
        )
    }
}

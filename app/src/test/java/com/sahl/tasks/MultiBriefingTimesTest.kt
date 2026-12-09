package com.sahl.tasks

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MultiBriefingTimesTest {
    @Test fun normalizesAndCapsTimes() {
        assertEquals(listOf(0, 60, 480, 720, 900),
            MorningBriefingScheduler.normalize(listOf(900, 480, 720, 60, 0, 480, 1439, -1, 1440)))
        assertEquals("08:00", MorningBriefingScheduler.format(480))
    }

    @Test fun migratesLegacyAndKeepsPrimarySlot() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("morning_briefing", Context.MODE_PRIVATE)
        prefs.edit().clear().putInt("minutes", 545).commit()
        assertEquals(listOf(545), MorningBriefingScheduler.times(app))
        assertEquals("09:05", prefs.getString("times", null))
        prefs.edit().putString("times", "18:00,07:00,07:00").commit()
        assertEquals(listOf(420, 1080), MorningBriefingScheduler.times(app))
        assertEquals(420, prefs.getInt("minutes", -1))
        assertEquals("07:00,18:00", prefs.getString("times", null))
    }

    @Test fun requestCodesAreUniqueAndStable() {
        val codes = (0..4).map(MorningBriefingScheduler::requestCode)
        assertEquals(5, codes.toSet().size)
        assertEquals(codes, (0..4).map(MorningBriefingScheduler::requestCode))
        assertEquals(0, codes.first())
    }
}

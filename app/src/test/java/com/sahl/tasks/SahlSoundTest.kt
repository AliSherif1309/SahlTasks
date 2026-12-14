package com.sahl.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SahlSoundTest {
    @Test fun completionSoundDefaultsEnabledAndPersistsPreference() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(SahlSound.isEnabled(context))

        SahlSound.setEnabled(context, false)
        assertFalse(SahlSound.isEnabled(context))

        SahlSound.setEnabled(context, true)
        assertTrue(SahlSound.isEnabled(context))
    }

    @Test fun sahlBloomRawWavResourceExistsWithRiffHeader() {
        val context = RuntimeEnvironment.getApplication()
        val bytes = context.resources.openRawResource(R.raw.sahl_bloom).use { it.readBytes() }
        assertTrue("Expected non-empty WAV asset", bytes.size > 44)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
    }

    @Test fun preloadAndPlayCompleteDoNotThrowInRobolectric() {
        val context = RuntimeEnvironment.getApplication()
        SahlSound.preload(context)
        SahlSound.playComplete(context)
        SahlSound.setEnabled(context, false)
        SahlSound.playComplete(context)
    }
}

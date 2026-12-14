package com.sahl.tasks

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build

/**
 * Plays the motivating "Sahl Bloom" completion chime when a task or habit is completed.
 */
object SahlSound {
    private const val KEY_ENABLED = "completion_sound_enabled"

    @Volatile
    private var pool: SoundPool? = null
    @Volatile
    private var soundId: Int = 0
    @Volatile
    private var loaded: Boolean = false
    @Volatile
    private var pendingPlay: Boolean = false

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(SahlUi.PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(SahlUi.PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun preload(context: Context) {
        if (Build.FINGERPRINT == "robolectric" || !isEnabled(context)) return
        runCatching { ensurePool(context.applicationContext) }
    }

    fun playComplete(context: Context) {
        if (!isEnabled(context)) return
        if (Build.FINGERPRINT == "robolectric") return

        val app = context.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null && (am.ringerMode == AudioManager.RINGER_MODE_SILENT || am.ringerMode == AudioManager.RINGER_MODE_VIBRATE)) {
            return
        }

        runCatching {
            val sp = ensurePool(app)
            if (loaded && soundId != 0) {
                sp.play(soundId, 1f, 1f, 1, 0, 1f)
            } else {
                pendingPlay = true
            }
        }
    }

    @Synchronized
    private fun ensurePool(appContext: Context): SoundPool {
        pool?.let { return it }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val sp = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(attrs)
            .build()
        sp.setOnLoadCompleteListener { loadedPool, sampleId, status ->
            if (status == 0 && sampleId == soundId) {
                loaded = true
                if (pendingPlay) {
                    pendingPlay = false
                    loadedPool.play(sampleId, 1f, 1f, 1, 0, 1f)
                }
            }
        }
        soundId = sp.load(appContext, R.raw.sahl_bloom, 1)
        pool = sp
        return sp
    }
}

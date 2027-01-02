package com.sahl.tasks

import android.content.Context
import android.net.Uri
import java.time.Instant
import java.time.ZoneId

/** Query on a background thread. A debug build ordinarily lacks the shared signing permission. */
object AdhanUnionBridge {
    private val uri by lazy { Uri.parse("content://com.sahl.adhan.union/prayers") }
    val prayers = listOf("FAJR", "DHUHR", "ASR", "MAGHRIB", "ISHA")
    data class Prayer(val index: Int, val timeMillis: Long)

    fun query(context: Context): List<Prayer> = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndexOrThrow("index")
            val time = cursor.getColumnIndexOrThrow("time")
            buildList {
                while (cursor.moveToNext()) add(Prayer(cursor.getInt(index), cursor.getLong(time)))
            }
        }.orEmpty()
    }.getOrDefault(emptyList())

    fun resolve(anchor: String, day: Long, entries: List<Prayer>, zone: ZoneId): Long? {
        val index = prayers.indexOf(anchor.substringBefore(':'))
        val offset = anchor.substringAfter(':', "").toIntOrNull()?.takeIf { it in -120..120 } ?: return null
        if (index < 0) return null
        val prayer = entries.firstOrNull {
            it.index == index && Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate().toEpochDay() == day
        } ?: return null
        return prayer.timeMillis + offset * 60_000L
    }
}

package com.sahl.tasks

import android.content.Context
import java.time.ZoneId

/**
 * One-tap worship & goodness habit templates offered inside the Add Habit bottom sheet.
 * Zero schema migration required: companion app links resolve by known localized titles
 * and a lightweight per-habit preference entry if the user customizes the title.
 */
object WorshipHabitTemplates {
    data class Template(
        val id: String,
        val titleRes: Int,
        val prayerAnchor: String,
        val colorHex: String,
        val frequencyType: HabitFrequency = HabitFrequency.DAILY,
        val goalType: HabitGoal = HabitGoal.CHECK,
        val targetCount: Int = 1,
        val companionPackage: String? = null,
        val companionActionRes: Int = 0,
    )

    val all: List<Template> = listOf(
        Template(
            id = "adhkar",
            titleRes = R.string.tpl_habit_adhkar,
            prayerAnchor = "FAJR:+15",
            colorHex = "#0D9488",
            companionPackage = SahlPrayerStateClient.PKG_SAHL_ADHAN,
            companionActionRes = R.string.companion_open_adhan,
        ),
        Template(
            id = "quran_wird",
            titleRes = R.string.tpl_habit_quran,
            prayerAnchor = "FAJR:+30",
            colorHex = "#D4A359",
            companionPackage = SahlPrayerStateClient.PKG_SAHL_QURAN,
            companionActionRes = R.string.companion_open_quran,
        ),
        Template(
            id = "duha",
            titleRes = R.string.tpl_habit_duha,
            prayerAnchor = "FAJR:+120",
            colorHex = "#157A86",
        ),
        Template(
            id = "witr",
            titleRes = R.string.tpl_habit_witr,
            prayerAnchor = "ISHA:+60",
            colorHex = "#5757A9",
        ),
        Template(
            id = "silat_rahim",
            titleRes = R.string.tpl_habit_silat_rahim,
            prayerAnchor = "ASR:+30",
            colorHex = "#B86B12",
            companionPackage = SahlPrayerStateClient.PKG_SAHL_PHONE,
            companionActionRes = R.string.companion_open_phone,
        ),
    )

    private const val PREF_COMPANION_PREFIX = "habit_companion_pkg_"

    /** Creates a new [Habit] instance pre-filled from the selected template. */
    fun toHabit(
        template: Template,
        title: String,
        id: String = Ids.uuid(),
        dayEpoch: Long = java.time.LocalDate.now().toEpochDay(),
        prayers: List<AdhanUnionBridge.Prayer> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Habit {
        val resolvedReminder = SahlPrayerStateClient.resolveAnchorTimeMinutes(
            template.prayerAnchor, dayEpoch, prayers, zone
        )
        return Habit(
            id = id,
            name = title,
            frequencyType = template.frequencyType,
            weekdaysCsv = "1,2,3,4,5,6,7",
            goalType = template.goalType,
            targetCount = template.targetCount,
            colorHex = template.colorHex,
            reminderTimeMin = resolvedReminder,
            prayerAnchor = template.prayerAnchor,
        )
    }

    fun bindCompanion(context: Context, habitId: String, packageName: String?) {
        val editor = SahlUi.prefs(context).edit()
        if (packageName.isNullOrBlank()) editor.remove(PREF_COMPANION_PREFIX + habitId)
        else editor.putString(PREF_COMPANION_PREFIX + habitId, packageName)
        editor.apply()
    }

    fun companionFor(context: Context, habit: Habit): Pair<String, Int>? {
        val saved = SahlUi.prefs(context).getString(PREF_COMPANION_PREFIX + habit.id, null)
        if (!saved.isNullOrBlank()) {
            val res = all.firstOrNull { it.companionPackage == saved }?.companionActionRes ?: 0
            if (res != 0) return saved to res
        }
        val normalized = habit.name.trim().lowercase()
        val matched = when {
            normalized == "morning & evening adhkar" || normalized == "أذكار الصباح والمساء" -> "adhkar"
            normalized == "daily quran wird" || normalized == "ورد القرآن اليومي" -> "quran_wird"
            normalized == "silat al-rahim" || normalized == "صلة الرحم" -> "silat_rahim"
            else -> null
        } ?: return null
        val tpl = all.firstOrNull { it.id == matched } ?: return null
        val pkg = tpl.companionPackage ?: return null
        return pkg to tpl.companionActionRes
    }
}

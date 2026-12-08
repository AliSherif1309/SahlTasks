package com.sahl.tasks

import android.content.Intent
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LaunchSmokeTest {

    private fun bootMain(lang: String, theme: String) {
        val app = RuntimeEnvironment.getApplication()
        SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", theme).commit()
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertNotNull(ctrl.get().window.decorView)
        // Exercise rotation persistence
        val state = Bundle()
        ctrl.saveInstanceState(state).pause().stop().destroy()
        val rotated = Robolectric.buildActivity(MainActivity::class.java)
            .create(state).start().restoreInstanceState(state).resume().visible()
        assertNotNull(rotated.get().window.decorView)
        rotated.pause().stop().destroy()
    }

    @Test @Config(sdk = [30])
    fun mainActivityBootsEnArLightDarkAndRotatesApi30() {
        bootMain("en", "light")
        bootMain("en", "dark")
        bootMain("ar", "light")
        bootMain("ar", "dark")
    }

    @Test @Config(sdk = [34])
    fun mainActivityBootsEnArLightDarkAndRotatesApi34() {
        bootMain("en", "light")
        bootMain("en", "dark")
        bootMain("ar", "light")
        bootMain("ar", "dark")
    }

    private fun bootDetailWithUnlimitedChecklist() {
        val app = RuntimeEnvironment.getApplication()
        val db = TaskRepo.get(app).db
        val taskId = Ids.uuid()
        db.upsert(Task(id = taskId, title = "Launch checklist", notes = "Notes", priority = 2, createdAt = 1, updatedAt = 1))
        // Verify strictly unlimited checklist items (30 items)
        repeat(30) { idx ->
            db.upsert(ChecklistItem(Ids.uuid(), taskId, "Item #$idx", isDone = idx % 2 == 0, sortOrder = idx.toLong(), updatedAt = 2))
        }
        assertEquals(30, db.checklist(taskId).size)

        val intent = Intent(app, TaskDetailActivity::class.java).putExtra(TaskDetailActivity.EXTRA_TASK_ID, taskId)
        val ctrl = Robolectric.buildActivity(TaskDetailActivity::class.java, intent).setup()
        assertNotNull(ctrl.get().window.decorView)
        val state = Bundle()
        ctrl.saveInstanceState(state).pause().stop().destroy()
        val rotated = Robolectric.buildActivity(TaskDetailActivity::class.java, intent)
            .create(state).start().restoreInstanceState(state).resume().visible()
        assertNotNull(rotated.get().window.decorView)
        rotated.pause().stop().destroy()
    }

    @Test @Config(sdk = [30])
    fun taskDetailActivityBootsApi30() = bootDetailWithUnlimitedChecklist()

    @Test @Config(sdk = [34])
    fun taskDetailActivityBootsApi34() = bootDetailWithUnlimitedChecklist()

    @Test @Config(sdk = [30, 34])
    fun settingsAndCrashActivitiesBootCleanly() {
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        assertNotNull(settings.get().window.decorView)
        settings.pause().stop().destroy()

        val crashIntent = Intent(RuntimeEnvironment.getApplication(), SahlCrashActivity::class.java)
            .putExtra(SahlCrashActivity.EXTRA_LOG, "java.lang.RuntimeException: test crash")
        val crash = Robolectric.buildActivity(SahlCrashActivity::class.java, crashIntent).setup()
        assertNotNull(crash.get().window.decorView)
        crash.pause().stop().destroy()
    }

    @Test @Config(sdk = [34])
    fun enAndArStringsHaveExactKeyParity() {
        val keyRe = Regex("""<string\s+name="([^"]+)"""")
        val enFile = File("src/main/res/values/strings.xml")
        val arFile = File("src/main/res/values-ar/strings.xml")
        assertTrue("EN strings.xml missing", enFile.isFile)
        assertTrue("AR strings.xml missing", arFile.isFile)
        val enKeys = keyRe.findAll(enFile.readText()).map { it.groupValues[1] }.toSet()
        val arKeys = keyRe.findAll(arFile.readText()).map { it.groupValues[1] }.toSet()
        assertEquals("EN/AR strings.xml keys must match 100%", enKeys, arKeys)
    }
}

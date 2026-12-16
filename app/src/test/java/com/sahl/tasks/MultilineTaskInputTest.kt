package com.sahl.tasks

import android.content.Intent
import android.os.Looper
import android.text.method.SingleLineTransformationMethod
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class MultilineTaskInputTest {

    @Test
    @Config(sdk = [30, 34])
    fun quickAddInputWrapsLongTextAndKeepsDoneAction() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        for (lang in listOf("en", "ar")) {
            SahlUi.prefs(app).edit().putString("lang", lang).putString("theme", "light").commit()
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            drainRepository()

            val activity = ctrl.get()
            val quickInput = descendants(activity.window.decorView)
                .filterIsInstance<EditText>()
                .single { it.hint?.toString() == activity.getString(R.string.quick_add_hint) }

            assertEquals(4, quickInput.maxLines)
            assertFalse(quickInput.transformationMethod is SingleLineTransformationMethod)
            assertEquals(EditorInfo.IME_ACTION_DONE, quickInput.imeOptions)

            val editorInfo = EditorInfo()
            assertNotNull(quickInput.onCreateInputConnection(editorInfo))
            assertEquals(0, editorInfo.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION)

            val longTitle = if (lang == "ar") {
                "مراجعة تفاصيل خطة العمل الأسبوعية وتنسيق المهام المشتركة مع الفريق قبل نهاية اليوم"
            } else {
                "Review the weekly project plan and coordinate shared deliverables with the team before end of day"
            }
            quickInput.setText(longTitle)
            quickInput.onEditorAction(EditorInfo.IME_ACTION_DONE)
            drainRepository()

            assertEquals("", quickInput.text.toString())
            val saved = repo.db.tasks().firstOrNull { it.title == longTitle }
            assertNotNull("Expected long task to be saved for lang=$lang", saved)

            if (saved != null) repo.db.upsert(saved.copy(deletedAt = 1))
            ctrl.pause().stop().destroy()
        }
    }

    @Test
    @Config(sdk = [30, 34])
    fun taskDetailTitleWrapsLongTextAndSavesEdits() {
        val app = RuntimeEnvironment.getApplication()
        val repo = TaskRepo.get(app)
        SahlUi.prefs(app).edit().putString("lang", "en").putString("theme", "light").commit()

        val id = Ids.uuid()
        val initialTitle = "Initial task"
        val updatedTitle = "Updated long task title that should wrap naturally onto multiple lines instead of scrolling horizontally on one line"
        repo.db.upsert(Task(id, title = initialTitle))

        val intent = Intent(app, TaskDetailActivity::class.java)
            .putExtra(TaskDetailActivity.EXTRA_TASK_ID, id)
        val ctrl = Robolectric.buildActivity(TaskDetailActivity::class.java, intent).setup()
        drainRepository()
        drainRepository()

        val activity = ctrl.get()
        val titleField = descendants(activity.window.decorView)
            .filterIsInstance<EditText>()
            .single { it.hint?.toString() == activity.getString(R.string.task_title_hint) }

        assertEquals(6, titleField.maxLines)
        assertFalse(titleField.transformationMethod is SingleLineTransformationMethod)
        assertEquals(initialTitle, titleField.text.toString())

        titleField.setText(updatedTitle)
        ctrl.pause()
        drainRepository()

        val stored = repo.db.task(id)
        assertNotNull(stored)
        assertEquals(updatedTitle, stored?.title)
        assertTrue(stored != null && stored.title.length > 80)

        repo.db.upsert(stored!!.copy(deletedAt = 1))
        ctrl.stop().destroy()
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
        }
    }

    private fun drainRepository() {
        val latch = CountDownLatch(1)
        TaskRepo.get(RuntimeEnvironment.getApplication()).io({ latch.countDown() })
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
    }
}

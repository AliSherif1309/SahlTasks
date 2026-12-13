package com.sahl.tasks

import android.app.Notification
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PriorityNotificationTest {

    private val whitelistedTags = setOf(
        "LinearLayout",
        "FrameLayout",
        "RelativeLayout",
        "TextView",
        "ImageView",
    )

    private fun parseXml(relative: String): Element {
        val file = listOf(File(relative), File("app/$relative")).first { it.isFile }
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.isExpandEntityReferences = false
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun assertWhitelistedLayout(relative: String) {
        val root = parseXml(relative)
        fun walk(el: Element) {
            assertTrue("Disallowed tag <${el.tagName}> in $relative", el.tagName in whitelistedTags)
            val attrs = el.attributes
            for (i in 0 until attrs.length) {
                val name = attrs.item(i).nodeName
                assertFalse("Disallowed app: attribute '$name' in $relative", name.startsWith("app:"))
            }
            val children = el.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node is Element) walk(node)
            }
        }
        walk(root)
    }

    @Test
    fun drawablesDeclareExplicitRectangleAndAngleZero() {
        listOf(
            "src/main/res/drawable/bg_sahl_notif_amber.xml",
            "src/main/res/drawable/bg_sahl_notif_urgent.xml",
        ).forEach { path ->
            val shape = parseXml(path)
            assertEquals("shape", shape.tagName)
            assertEquals("rectangle", shape.getAttribute("android:shape"))
            val gradient = shape.getElementsByTagName("gradient").item(0) as Element
            assertEquals("0", gradient.getAttribute("android:angle"))
        }
        listOf(
            "src/main/res/drawable/bg_sahl_notif_badge_amber.xml",
            "src/main/res/drawable/bg_sahl_notif_badge_urgent.xml",
        ).forEach { path ->
            val shape = parseXml(path)
            assertEquals("shape", shape.tagName)
            assertEquals("rectangle", shape.getAttribute("android:shape"))
        }
    }

    @Test
    fun layoutsUseOnlyWhitelistedPlatformTags() {
        assertWhitelistedLayout("src/main/res/layout/sahl_notif_priority_collapsed.xml")
        assertWhitelistedLayout("src/main/res/layout/sahl_notif_priority_expanded.xml")
    }

    @Test
    fun resolveTaskTierClassifiesRoutineTimeSensitiveAndUrgentTasks() {
        val today = 20_000L
        val nowMin = 600 // 10:00

        val routine = Task("r", title = "Routine", priority = 1, dueDateEpochDay = today, dueTimeMin = 700)
        assertEquals(NotificationHelper.AlertTier.ROUTINE, NotificationHelper.resolveTaskTier(routine, today, nowMin))

        val highPriority = Task("hp", title = "Submit Report", priority = 3, dueDateEpochDay = today, dueTimeMin = 700)
        assertEquals(NotificationHelper.AlertTier.TIME_SENSITIVE, NotificationHelper.resolveTaskTier(highPriority, today, nowMin))

        val mediumTimed = Task("mt", title = "Call Doctor", priority = 2, dueDateEpochDay = today, dueTimeMin = 700)
        assertEquals(NotificationHelper.AlertTier.TIME_SENSITIVE, NotificationHelper.resolveTaskTier(mediumTimed, today, nowMin))

        val overdue = Task("ov", title = "Pay Bill", priority = 1, dueDateEpochDay = today - 1)
        assertEquals(NotificationHelper.AlertTier.URGENT, NotificationHelper.resolveTaskTier(overdue, today, nowMin))
    }

    @Test
    fun taskAlertAppliesTier2AndTier3WithDistinctRemoteViews() {
        val app = RuntimeEnvironment.getApplication()
        val today = 20_000L
        val nowMin = 600

        val highTask = Task("t2", title = "Prepare Slides", priority = 3, dueDateEpochDay = today, dueTimeMin = 720)
        val tier2Notif = NotificationHelper.taskAlert(
            app,
            Notification.Builder(app, "sahl_task_reminders"),
            highTask,
            today,
            nowMin,
        ).build()
        assertEquals(NotificationHelper.AMBER, tier2Notif.color)
        assertNotNull(tier2Notif.contentView)
        assertNotNull(tier2Notif.bigContentView)
        assertNotSame(tier2Notif.contentView, tier2Notif.bigContentView)
        val t2Collapsed = tier2Notif.contentView.apply(app, FrameLayout(app))
        assertEquals("Prepare Slides", t2Collapsed.findViewById<TextView>(R.id.sahl_notif_title).text.toString())

        val overdueTask = Task("t3", title = "Urgent Invoice", priority = 3, dueDateEpochDay = today - 1)
        val tier3Notif = NotificationHelper.taskAlert(
            app,
            Notification.Builder(app, "sahl_task_reminders"),
            overdueTask,
            today,
            nowMin,
        ).build()
        assertEquals(NotificationHelper.URGENT, tier3Notif.color)
        assertNotNull(tier3Notif.contentView)
        assertNotNull(tier3Notif.bigContentView)
        assertNotSame(tier3Notif.contentView, tier3Notif.bigContentView)
        val t3Expanded = tier3Notif.bigContentView.apply(app, FrameLayout(app))
        assertEquals("Urgent Invoice", t3Expanded.findViewById<TextView>(R.id.sahl_notif_title).text.toString())
        assertTrue(t3Expanded.findViewById<TextView>(R.id.sahl_notif_badge).text.isNotBlank())
    }
}

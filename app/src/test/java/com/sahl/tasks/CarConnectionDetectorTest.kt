package com.sahl.tasks

import android.app.Notification
import android.app.UiModeManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CarConnectionDetectorTest {

    @Test
    fun isCarConnectedFallsBackToFalseWhenUnavailable() {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(CarConnectionDetector.isCarConnected(context))
    }

    @Test
    fun isCarConnectedFallsBackToFalseWhenUiModeThrows() {
        val base = RuntimeEnvironment.getApplication()
        val throwingContext = object : ContextWrapper(base) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.UI_MODE_SERVICE) throw SecurityException("denied")
                return super.getSystemService(name)
            }
        }
        assertFalse(CarConnectionDetector.isUiModeCar(throwingContext))
        assertFalse(CarConnectionDetector.isCarConnected(throwingContext))
    }

    @Test
    fun isCarConnectedDetectsUiModeCar() {
        val context = RuntimeEnvironment.getApplication()
        val uiMode = context.getSystemService(UiModeManager::class.java)
        shadowOf(uiMode).currentModeType = Configuration.UI_MODE_TYPE_CAR
        assertTrue(CarConnectionDetector.isUiModeCar(context))
        assertTrue(CarConnectionDetector.isCarConnected(context))
    }

    @Test
    fun replyToCompleteMatchesDoneAndArabicTam() {
        assertTrue(CarConnectionDetector.isCompleteReply("done"))
        assertTrue(CarConnectionDetector.isCompleteReply("DONE"))
        assertTrue(CarConnectionDetector.isCompleteReply("  Done! "))
        assertTrue(CarConnectionDetector.isCompleteReply("تم"))
        assertTrue(CarConnectionDetector.isCompleteReply(" تم. "))
        assertTrue(CarConnectionDetector.isCompleteReply("«تم»"))

        assertFalse(CarConnectionDetector.isCompleteReply(null))
        assertFalse(CarConnectionDetector.isCompleteReply(""))
        assertFalse(CarConnectionDetector.isCompleteReply("   "))
        assertFalse(CarConnectionDetector.isCompleteReply("later"))
        assertFalse(CarConnectionDetector.isCompleteReply("not done"))
        assertFalse(CarConnectionDetector.isCompleteReply("لا"))
        assertFalse(CarConnectionDetector.isCompleteReply("تمام"))
    }

    @Test
    fun toggleGatingRespectsEnabledConnectionAndTestFlag() {
        assertFalse(CarConnectionDetector.shouldUseCarNotification(enabled = false, carConnected = false, isTest = false))
        assertFalse(CarConnectionDetector.shouldUseCarNotification(enabled = false, carConnected = true, isTest = false))
        assertFalse(CarConnectionDetector.shouldUseCarNotification(enabled = false, carConnected = false, isTest = true))
        assertFalse(CarConnectionDetector.shouldUseCarNotification(enabled = true, carConnected = false, isTest = false))
        assertTrue(CarConnectionDetector.shouldUseCarNotification(enabled = true, carConnected = true, isTest = false))
        assertTrue(CarConnectionDetector.shouldUseCarNotification(enabled = true, carConnected = false, isTest = true))
    }

    @Test
    fun carAlertsToggleDefaultsToOnAndPersists() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(CarConnectionDetector.isEnabled(context))
        CarConnectionDetector.setEnabled(context, false)
        assertFalse(CarConnectionDetector.isEnabled(context))
        assertFalse(CarConnectionDetector.shouldUseCarNotification(context, isTest = true))
        CarConnectionDetector.setEnabled(context, true)
        assertTrue(CarConnectionDetector.isEnabled(context))
        assertTrue(CarConnectionDetector.shouldUseCarNotification(context, isTest = true))
    }

    @Test
    fun buildCarReminderNotificationSetsMessagingStyleAndSemanticActions() {
        val context = RuntimeEnvironment.getApplication()
        val markRead = NotificationHelper.carMarkReadIntent(context, 1, null, "t1", 0)
        val reply = NotificationHelper.carReplyIntent(context, 2, null, "task", "t1", 0)
        val notification = NotificationHelper.buildCarReminderNotification(
            context = context,
            title = "Pay bills",
            body = "10:00",
            markReadIntent = markRead,
            replyIntent = reply,
        )

        assertEquals(Notification.CATEGORY_MESSAGE, notification.category)
        assertEquals(NotificationHelper.CAR_CHANNEL, notification.channelId)
        assertEquals(R.drawable.ic_sahl_notif, notification.smallIcon.resId)
        val actions = notification.actions
        assertNotNull(actions)
        assertEquals(2, actions.size)
        assertEquals(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ, actions[0].semanticAction)
        assertFalse(actions[0].extras.getBoolean(NotificationHelper.EXTRA_SHOWS_USER_INTERFACE, true))
        assertEquals(Notification.Action.SEMANTIC_ACTION_REPLY, actions[1].semanticAction)
        assertFalse(actions[1].extras.getBoolean(NotificationHelper.EXTRA_SHOWS_USER_INTERFACE, true))
        assertEquals(1, actions[1].remoteInputs?.size)
        assertEquals(NotificationHelper.CAR_REPLY_KEY, actions[1].remoteInputs!![0].resultKey)
    }
}

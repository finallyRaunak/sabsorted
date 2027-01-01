package com.itoolverse.sabsorted.messaging.alert

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AndroidActionsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun intent(kind: TapKind) =
        Intent().setAction(kind.name).putExtra(EXTRA_TAG, "SMS:1:10").putExtra(EXTRA_HEARD, 7L)

    @Test
    fun aCopiedCodeIsMarkedSensitive() {
        AndroidCodeClipboard(context).put("482913")

        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals("482913", clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    @Test
    fun theTypedAnswerIsReadFromWhatArrives() {
        val answered = intent(TapKind.REPLY).putExtra(EXTRA_SUB, 2)
        val typed = Bundle().apply { putCharSequence(REPLY_TEXT, "made-up answer") }
        RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(REPLY_TEXT).build()), answered, typed)

        val want = answered.alertWant()!!

        assertEquals("made-up answer", want.text)
        assertEquals(2, want.subId)
        // An alert posted before this was carried: its button is taken to have named none.
        assertFalse(want.isSimShown)
        assertNull(intent(TapKind.REPLY).alertWant()!!.text)
    }

    // A text put beside the answer by whoever holds the intent is not an answer.
    @Test
    fun aTextInTheExtrasIsNoAnswer() {
        assertNull(intent(TapKind.REPLY).putExtra(REPLY_TEXT, "made-up").alertWant()!!.text)
    }

    // Android keeps the spinner of a typed answer until the alert is posted again.
    @Test
    fun aListedAlertIsPostedAgainWithoutASound() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("made", "Made", NotificationManager.IMPORTANCE_HIGH))
        val posted = Notification.Builder(context, "made").setSmallIcon(android.R.drawable.ic_dialog_info).build()
        manager.notify("SMS:1:10", 1, posted)

        AlertRefresh(context).again("SMS:1:10")
        AlertRefresh(context).again("SMS:2:10")

        val listed = manager.activeNotifications.single()
        assertEquals("SMS:1:10", listed.tag)
        assertTrue(listed.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }
}

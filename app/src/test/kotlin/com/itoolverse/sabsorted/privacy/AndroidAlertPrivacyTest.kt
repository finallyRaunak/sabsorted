// The alerts as Android is given them: the app's own builder, intents and poster over Android's manager.

package com.itoolverse.sabsorted.privacy

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertPrivacy
import com.itoolverse.sabsorted.messaging.alert.AlertSources
import com.itoolverse.sabsorted.messaging.alert.AlertTexts
import com.itoolverse.sabsorted.messaging.alert.AndroidAlertBuilder
import com.itoolverse.sabsorted.messaging.alert.AndroidShownAlerts
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.EXTRA_CHAT
import com.itoolverse.sabsorted.messaging.alert.EXTRA_CODE
import com.itoolverse.sabsorted.messaging.alert.ExplicitAlertIntents
import com.itoolverse.sabsorted.messaging.alert.KeyedChatGroups
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.ReplySim
import com.itoolverse.sabsorted.messaging.alert.ReplySims
import com.itoolverse.sabsorted.messaging.alert.StoredSummaryFile
import com.itoolverse.sabsorted.messaging.fake.FakeAlertClock
import com.itoolverse.sabsorted.messaging.fake.FakeAlertWords
import com.itoolverse.sabsorted.messaging.fake.FakeSeenMarks
import com.itoolverse.sabsorted.messaging.fake.ManualExecutor
import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

private class MarkedScreen : Activity()

private abstract class MarkedReceiver : BroadcastReceiver()

/** What an intent may carry beside its address: the code to copy, and the chat to answer. */
private val MAY_CARRY = mapOf(EXTRA_CODE to setOf(Mark.CODE), EXTRA_CHAT to setOf(Mark.NUMBER))

// What a locked phone shows to anyone: no text and no code of a message.
private val NOT_ON_THE_LOCK_SCREEN = setOf(Mark.TEXT, Mark.CODE)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AndroidAlertPrivacyTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val found = mutableListOf<String>()
    private var intents = 0

    private fun look(
        surface: String,
        value: Any?,
        allowed: Set<Mark> = emptySet(),
    ) {
        val marks = marksIn(value.toString()) - allowed
        if (marks.isNotEmpty()) found += "$surface holds $marks: $value"
    }

    private fun looked(pending: PendingIntent) {
        intents++
        val intent: Intent = shadowOf(pending).savedIntent
        look("action", intent.action)
        look("address", intent.dataString)
        look("component", intent.component)
        look("type", intent.type)
        look("categories", intent.categories)
        val extras = intent.extras ?: return
        extras.keySet().forEach {
            @Suppress("DEPRECATION") // To read whatever is there.
            look("extra: $it", extras.get(it), MAY_CARRY[it].orEmpty())
        }
    }

    private fun words(bundle: Bundle): String =
        bundle.keySet().joinToString {
            @Suppress("DEPRECATION") // To read whatever is there.
            val value = bundle.get(it)
            when (value) {
                is Bundle -> words(value)
                is Array<*> -> value.joinToString()
                else -> value.toString()
            }
        }

    private fun looked(notification: Notification) {
        val all = listOfNotNull(notification, notification.publicVersion)
        all.forEach { shown ->
            listOfNotNull(shown.contentIntent, shown.deleteIntent).forEach(::looked)
            shown.actions.orEmpty().forEach { looked(it.actionIntent) }
        }
        notification.publicVersion?.let { public ->
            val said = words(public.extras) + public.actions.orEmpty().joinToString { it.title }
            look("lock screen", said, EVERY_MARK - NOT_ON_THE_LOCK_SCREEN)
        }
    }

    private fun alerts(): List<NewAlert> {
        val marked = made(madeKey(1), MARK_NUMBER, MARK_ALL, chatKey = MARK_NUMBER)
        val code = made(madeKey(2), MARK_NUMBER, MARK_OTP, codes(MARK_CODE), chatKey = MARK_NUMBER)
        return listOf(marked, code)
    }

    /** The app's own builder; [icon] may throw, for the alert that is made when the usual one cannot be. */
    private fun builder(
        isLocked: Boolean,
        icon: () -> Unit,
    ) = AndroidAlertBuilder(
        context = context,
        texts = AlertTexts(FakeAlertWords()),
        intents = ExplicitAlertIntents(context, MarkedScreen::class.java, MarkedReceiver::class.java),
        sources =
            AlertSources(
                privacy = { AlertPrivacy() },
                replySims =
                    object : ReplySims {
                        override fun of(alert: NewAlert) = ReplySim.Direct()

                        override fun drop(tag: String) = Unit
                    },
                lock = { isLocked },
                nameOf = { MARK_NAME },
            ),
        icon = {
            icon()
            android.R.drawable.ic_dialog_info
        },
    )

    @Test
    fun `no tag, group, channel or address of an alert holds anything of its message`() {
        var plain = 0
        // Also the alert that is made when the usual one cannot be.
        listOf(false, true).flatMap { listOf(it to false, it to true) }.forEach { (isLocked, isPlain) ->
            manager.cancelAll()
            val builder =
                builder(isLocked) {
                    if (isPlain) {
                        plain++
                        error("no icon")
                    }
                }
            val disk =
                object : SafeFiles() {
                    override fun sync(path: File) = Unit
                }
            val key = File(context.filesDir, "chat_group_key").apply { writeText(FIXED_KEY) }
            val executor = ManualExecutor()
            val poster =
                CheckedPoster(
                    AndroidShownAlerts(context, builder),
                    FakeSeenMarks(),
                    StoredSummaryFile(File(context.filesDir, "alert_summary"), disk),
                    KeyedChatGroups(key, disk) { it.run() },
                    FakeAlertClock(),
                    executor,
                    50,
                )
            alerts().forEach {
                poster.post(it) {}
                executor.runAll()
            }
            poster.problem(AlertKey.Problem(ProblemKind.UNSENT, 1), MARK_NUMBER)
            executor.runAll()

            val shown = manager.activeNotifications
            assertTrue("posted: ${shown.size}", shown.size >= 3)
            shown.forEach {
                look("tag", it.tag)
                look("group", it.notification.group)
                look("sort key", it.notification.sortKey)
                look("channel", it.notification.channelId)
                looked(it.notification)
            }
            manager.notificationChannels.forEach { look("channel", "${it.id} ${it.name}") }
        }

        assertTrue("$plain plain alerts", plain >= 6)
        assertTrue("$intents intents", intents > 8)
        assertEquals("", found.joinToString("\n"))
    }
}

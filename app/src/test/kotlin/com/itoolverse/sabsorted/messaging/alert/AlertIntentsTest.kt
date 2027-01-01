package com.itoolverse.sabsorted.messaging.alert

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private class MadeScreen : Activity()

private abstract class MadeReceiver : BroadcastReceiver()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AlertIntentsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val intents = ExplicitAlertIntents(context, MadeScreen::class.java, MadeReceiver::class.java)

    private fun PendingIntent.sent() = shadowOf(this).savedIntent

    private fun copy(
        tag: String,
        index: Int,
        code: String,
    ) = AlertTap(TapKind.COPY, tag, 40, index, code)

    @Test
    fun `no button ever carries another alert's code`() {
        val taps =
            listOf(
                copy("SMS:1:10", 0, "1111"),
                copy("SMS:1:10", 1, "2222"),
                copy("SMS:2:10", 0, "3333"),
                copy("SMS:2:10", 1, "4444"),
            )

        val made = taps.map(intents::of)

        assertEquals(4, made.toSet().size)
        assertEquals(taps.map { it.code }, made.map { it.sent().getStringExtra(EXTRA_CODE) })
        assertEquals(taps.map { it.tag }, made.map { it.sent().getStringExtra(EXTRA_TAG) })
    }

    @Test
    fun `a newer posting of an alert does not change what the older one tells`() {
        val older = intents.of(AlertTap(TapKind.SWIPED, "SMS:1:10", 40))
        val newer = intents.of(AlertTap(TapKind.SWIPED, "SMS:1:10", 41))

        assertEquals(40L, older.sent().getLongExtra(EXTRA_HEARD, 0))
        assertEquals(41L, newer.sent().getLongExtra(EXTRA_HEARD, 0))
    }

    // Android keeps one PendingIntent for what differs in extras alone: the newer extras have to take its place.
    @Test
    fun `a tap built again replaces what the earlier one carried`() {
        val first = intents.of(copy("SMS:1:10", 0, "1111"))

        intents.of(copy("SMS:1:10", 0, "2222"))

        assertEquals("2222", first.sent().getStringExtra(EXTRA_CODE))
    }

    @Test
    fun `every intent is explicit, and only the answer's can be filled in`() {
        TapKind.entries.forEach { kind ->
            val pending = intents.of(AlertTap(kind, "SMS:1:10", 40))
            val flags = shadowOf(pending).flags

            assertEquals(context.packageName, pending.sent().component?.packageName)
            assertEquals(kind.name, kind != TapKind.REPLY, flags and PendingIntent.FLAG_IMMUTABLE != 0)
            assertEquals(kind.name, kind == TapKind.REPLY, flags and PendingIntent.FLAG_MUTABLE != 0)
        }
    }

    @Test
    fun `what opens a screen goes to the screen, the rest to the receiver`() {
        val screen = setOf(TapKind.MESSAGE, TapKind.CHAT, TapKind.APP)

        TapKind.entries.forEach {
            assertEquals(it.name, it in screen, shadowOf(intents.of(AlertTap(it, "SMS:1:10", 40))).isActivity)
        }
        val behindAppLock = intents.of(AlertTap(TapKind.COPY, "SMS:1:10", 40, asksApp = true))
        assertTrue(shadowOf(behindAppLock).isActivity)
    }

    @Test
    fun `the address holds the tag and numbers, never the code or the chat`() {
        val tap = AlertTap(TapKind.COPY, "SMS:1:10", 40, 1, "482913", chatKey = "+910000012345", subId = 3)

        val sent: Intent = intents.of(tap).sent()

        assertTrue("482913" !in sent.dataString.orEmpty() && "0000012345" !in sent.dataString.orEmpty())
        assertEquals("+910000012345", sent.getStringExtra(EXTRA_CHAT))
        assertEquals(3, sent.getIntExtra(EXTRA_SUB, -1))
        assertEquals(1, sent.getIntExtra(EXTRA_INDEX, -1))
    }

    @Test
    fun `the answer says whether its button showed the SIM`() {
        val shown = intents.of(AlertTap(TapKind.REPLY, "SMS:1:10", 40, subId = 3, slot = 2)).sent()
        val notShown = intents.of(AlertTap(TapKind.REPLY, "SMS:2:10", 40, subId = 3)).sent()

        assertTrue(shown.getBooleanExtra(EXTRA_SIM_SHOWN, false))
        assertFalse(notShown.getBooleanExtra(EXTRA_SIM_SHOWN, true))
    }

    @Test
    fun `from Android 12 on the receiver copies, as Android asks to unlock itself`() {
        val pending = intents.of(AlertTap(TapKind.COPY, "SMS:1:10", 40, code = "1111", unlockFirst = true))

        assertEquals(MadeReceiver::class.java.name, pending.sent().component?.className)
    }

    @Test
    @Config(sdk = [30])
    fun `before Android 12 Android unlocks first for a copy that opens our screen`() {
        val asks = intents.of(AlertTap(TapKind.COPY, "SMS:1:10", 40, code = "1111", unlockFirst = true))
        val asksNot = intents.of(AlertTap(TapKind.COPY, "SMS:2:10", 40, code = "1111"))

        assertEquals(MadeScreen::class.java.name, asks.sent().component?.className)
        assertEquals("1111", asks.sent().getStringExtra(EXTRA_CODE))
        assertEquals(MadeReceiver::class.java.name, asksNot.sent().component?.className)
    }
}

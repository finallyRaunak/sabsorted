package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertMark
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

private const val AT = NOW - 1_000

class AlertUpdatesTest {
    private val world = CheckWorld()
    private val messages = mutableMapOf<MessageRef, StoredMessage>()
    private val again = mutableListOf<MessageRef>()

    private fun message(
        says: SortedAs,
        body: String = "made up line",
        box: MessageBox = MessageBox.INBOX,
        isShowing: Boolean = true,
    ): MessageRef {
        val ref = world.sms(body = body, at = AT, seen = 1)
        messages[ref] = storedSms(id = ref.id, body = body, address = SENDER, dateMs = AT, box = box)
        world.marks[ref to AT] = says
        if (isShowing) world.alerts.listed.add(AlertKey.Row(ref, AT).tag)
        return ref
    }

    private fun run(vararg refs: MessageRef) =
        runBlocking {
            AlertUpdates(
                world,
                world.inHand,
                world.phone,
                { world.sortedAs(it) },
                { asked -> asked.mapNotNull { messages[it] } },
                { again.addAll(it) },
            ).run(refs.toList())
        }

    private fun updates() = world.alerts.updated.map { Triple((it.key as AlertKey.Row).ref, it.mark, it.way) }

    @Test
    fun aMarkAndAMoveToSpamChangeTheAlertWithoutASound() {
        val scam = message(SortedAs(isScam = true))
        val moved = message(SortedAs(isSpam = true, isWordSpam = true))

        run(scam, moved)

        assertEquals(
            listOf(
                Triple(scam, AlertMark.POSSIBLE_SCAM, AlertWay.SILENT),
                Triple(moved, AlertMark.MOVED_TO_SPAM, AlertWay.SILENT),
            ),
            updates(),
        )
        assertEquals(
            "made up line",
            world.alerts.updated
                .first()
                .body,
        )
        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun aPlainOneASpamBySenderACodeASentOneAndOneNotShowingAreLeftAlone() {
        val plain = message(SortedAs())
        val bySender = message(SortedAs(isSpam = true))
        val row = message(SortedAs(isScam = true, isCode = true))
        val word = message(SortedAs(isScam = true), body = "Your OTP is in the app. Do not share the OTP.")
        val sent = message(SortedAs(isScam = true), box = MessageBox.SENT)
        val gone = message(SortedAs(isScam = true), isShowing = false)

        run(plain, bySender, row, word, sent, gone)

        assertEquals(emptyList<Any>(), updates())
    }

    @Test
    fun oneInHandIsLookedAtAgainOnceItsStepsAreOver() {
        val ref = message(SortedAs(isScam = true))
        val hand = world.inHand.take()
        hand.savedAs(ref)

        run(ref)
        assertEquals(emptyList<Any>(), updates())
        assertEquals(emptyList<MessageRef>(), again)
        hand.release()

        assertEquals(listOf(ref), again)
    }

    @Test
    fun aStartsLookAtEverythingUpdatesNothing() {
        message(SortedAs(isScam = true))

        runBlocking {
            AlertUpdates(
                world,
                world.inHand,
                world.phone,
                { world.sortedAs(it) },
                { messages.values.toList() },
            ).run(null)
        }

        assertEquals(emptyList<Any>(), updates())
    }
}

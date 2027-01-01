package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertMark
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.hand.Hand
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.concurrent.thread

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

    // A picture message keeps what was read of its text: an update without it would take it off the screen.
    @Test
    fun aPictureMessageKeepsItsTextInTheUpdate() {
        val ref = world.mms(AT)
        val date = AT / 1_000 * 1_000
        messages[ref] = storedMms(id = ref.id, dateMs = date, parts = listOf(textPart(0, "made up caption")))
        world.marks[ref to date] = SortedAs(isScam = true)
        world.alerts.listed.add(AlertKey.Row(ref, date).tag)

        run(ref)

        assertEquals(
            "made up caption",
            world.alerts.updated
                .single()
                .body,
        )
    }

    @Test
    fun theUpdateOfAGroupMessageKeepsTheKeyOfTheWholeChat() {
        val ref = world.mms(AT)
        val date = AT / 1_000 * 1_000
        val parties =
            listOf(
                Party(PartyRole.FROM, "+915550000001"),
                Party(PartyRole.TO, "+915550000002"),
                Party(PartyRole.TO, "+915550000003"),
            )
        messages[ref] = storedMms(id = ref.id, parties = parties, dateMs = date)
        world.marks[ref to date] = SortedAs(isScam = true)
        world.alerts.listed.add(AlertKey.Row(ref, date).tag)

        run(ref)

        assertEquals(
            true,
            isGroupChat(
                world.alerts.updated
                    .single()
                    .chatKey
                    .orEmpty(),
            ),
        )
    }

    // Its alert may still be on the way to it: a message not yet saved may be this very one.
    @Test
    fun itWaitsForAMessageThatHasNoRowYet() {
        val ref = message(SortedAs(isScam = true))
        lateinit var hand: Hand
        thread { hand = world.inHand.take() }.join()
        var isSaved = false
        var readAfterSaved = false
        val updating =
            thread {
                runBlocking {
                    AlertUpdates(world, world.inHand, world.phone, { world.sortedAs(it) }, { asked ->
                        readAfterSaved = isSaved
                        asked.mapNotNull { messages[it] }
                    }).run(listOf(ref))
                }
            }
        while (updating.state != Thread.State.TIMED_WAITING && updating.isAlive) Thread.yield()
        isSaved = true
        hand.release()
        updating.join()

        assertEquals(true, readAfterSaved)
        assertEquals(1, world.alerts.updated.size)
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

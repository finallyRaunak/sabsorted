package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.identity.UNKNOWN_CHAT
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Looked
import com.itoolverse.sabsorted.messaging.send.Replied
import com.itoolverse.sabsorted.messaging.send.Reply
import com.itoolverse.sabsorted.messaging.send.ReplyOutcome
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.ReplyStamp
import com.itoolverse.sabsorted.messaging.send.fromBox
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECOND = "made-up second"

class ReplyGuardTest {
    private val rig = ReplyRig()

    @After
    fun close() = rig.close()

    private fun handOvers() = rig.world.radio.handOvers.size

    private fun drafts() = runBlocking { rig.world.dao.drafts() }

    /** The process ends while the answer waits to be sent: it is noted as taken, and nothing of it is saved. */
    private fun endsBeforeSaving(want: AlertWant = rig.want()) {
        runBlocking {
            rig.world.lock.lock()
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(want) }
            waiting.cancel()
            rig.world.lock.unlock()
        }
        rig.restart()
    }

    private fun replaced(made: (ReplySends) -> ReplySends) {
        rig.replies = made
        rig.renew()
    }

    @Test
    fun theSameTextTypedAgainAfterItsDraftWasSentIsKeptAgain() {
        rig.add()
        rig.incoming.ready = false
        rig.reply()
        runBlocking { rig.world.sender.fromBox(ASKED_BY, listOf(ASKED_BY), 1) }
        assertNull(rig.world.draftText(ASKED_BY))

        rig.reply()

        assertEquals(ANSWERED, rig.world.draftText(ASKED_BY))
        assertEquals(listOf(Said.UNSENT, Said.UNSENT), rig.said)
        assertEquals(1, handOvers())
    }

    // Kept and not yet told, or not yet done with: neither the next start nor the same intent adds it again.
    @Test
    fun aDeathAnywhereWhileKeepingAddsTheAnswerToTheDraftOnce() {
        var point = 0
        var isThrough = false
        while (!isThrough) {
            ReplyRig().use { phone ->
                phone.add()
                phone.makeKey()
                phone.incoming.ready = false
                phone.world.dieAt = phone.world.points + ++point
                runCatching { phone.reply() }
                isThrough = phone.world.points < phone.world.dieAt
                phone.restart()

                // Once it is done with, the same words are another answer.
                val isOpen =
                    phone.world
                        .openReplies()
                        .all()
                        .isNotEmpty()
                if (isOpen || phone.world.draftText(ASKED_BY) == null) phone.reply()
                phone.recover()

                assertEquals("point $point", ANSWERED, phone.world.draftText(ASKED_BY))
            }
        }
    }

    @Test
    fun aKeptAnswerThatCouldNotBeToldIsNotAddedAgainAtTheNextStart() {
        rig.add()
        rig.incoming.ready = false
        rig.failsNotices = true
        rig.reply()
        rig.failsNotices = false
        rig.restart()

        rig.recover()

        assertEquals(ANSWERED, rig.world.draftText(ASKED_BY))
    }

    @Test
    fun everyAnswerThatAnEndedProcessLeftIsKept() {
        rig.add()
        rig.add(id = 2)
        runBlocking {
            rig.world.lock.lock()
            val first = launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(rig.want()) }
            val second =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    rig.action.reply(rig.want(SECOND, tag = "SMS:2:$CAME_MS"))
                }
            first.cancel()
            second.cancel()
            rig.world.lock.unlock()
        }
        rig.restart()

        rig.recover()

        assertTrue(rig.isKept())
        assertTrue(rig.isKept(SECOND))
        assertEquals(listOf(Said.UNSENT, Said.UNSENT), rig.said)
        assertEquals(0, handOvers())
    }

    @Test
    fun aSendWhoseStateCannotBeReadIsNotToldAsSure() {
        rig.add()
        rig.world.atParts = { rig.world.databasesThere.userThere = false }

        rig.reply()

        assertEquals(listOf(Said.UNSENT), rig.said)
        assertEquals(listOf(false), rig.sureness)
    }

    // The send throws, settling finds nothing it could keep, and the database cannot say how it stands.
    @Test
    fun anAnswerInDoubtIsNotToldAsLost() {
        rig.add()
        replaced { real ->
            object : ReplySends by real {
                override suspend fun send(
                    reply: Reply,
                    stamp: ReplyStamp,
                ): ReplyOutcome {
                    real.send(reply, stamp)
                    error("made-up")
                }

                override suspend fun settle(
                    reply: Reply,
                    stamp: ReplyStamp,
                ) = ReplyOutcome(Replied.LOST)

                override suspend fun look(stamp: ReplyStamp): Looked = Looked.Unknown
            }
        }

        rig.reply()

        assertEquals(emptyList<Said>(), rig.said)
        assertEquals(1, handOvers())
    }

    // Android has it and no result has come: settling counts it as kept, the record as handed over.
    @Test
    fun anAnswerThatWasHandedOverIsNotToldAsNotSentWhenItsSendThrew() {
        rig.add()
        replaced { real ->
            object : ReplySends by real {
                override suspend fun send(
                    reply: Reply,
                    stamp: ReplyStamp,
                ): ReplyOutcome {
                    real.send(reply, stamp)
                    error("made-up")
                }
            }
        }

        rig.reply()

        assertEquals(emptyList<Said>(), rig.said)
        assertEquals(1, handOvers())
    }

    // Its open entry never reached the disk, so only the note of it being taken knows its date.
    @Test
    fun theSameIntentSavesUnderTheDateOfItsFirstTry() {
        rig.add()
        rig.makeKey()
        rig.world.failsNextFiles = 1
        endsBeforeSaving()
        val startedAgain = rig.world.now

        rig.reply()

        assertTrue(
            rig.world
                .sends()
                .single()
                .messageDateMs < startedAgain,
        )
        assertEquals(0, handOvers())
    }

    // A send of it is saved and the person was not told: typing it again is another try, not the same one.
    @Test
    fun anAnswerTypedAgainForAnotherSimIsSentThoughTheLastTryIsStillOpen() {
        rig.add()
        rig.world.radio.takeOut(2)
        rig.failsNotices = true
        rig.reply(rig.want(subId = 2))
        rig.failsNotices = false
        rig.restart()

        rig.reply(rig.want(subId = 1))

        assertEquals(1, handOvers())
        // Each try has its own date, or what is saved of one would be read as the other's.
        val dates = rig.world.sends().map { it.messageDateMs }
        assertEquals(2, dates.distinct().size)
    }

    @Test
    fun anAnswerThatAnEndedProcessLeftToASenderIsASendThatSurelyDidNotGo() {
        rig.add()
        endsBeforeSaving()

        rig.recover()

        assertEquals(listOf(SendState.FAILED), rig.world.states())
        assertEquals(emptyList<Any>(), drafts())
        assertEquals(listOf(true), rig.sureness)
        assertEquals(0, handOvers())
    }

    @Test
    fun aChatThatIsNobodysGetsNoDraft() {
        rig.add()
        rig.incoming.ready = false

        rig.reply(rig.want(chat = UNKNOWN_CHAT))

        assertEquals(listOf(Said.LOST), rig.said)
        assertEquals(emptyList<Any>(), drafts())
    }

    // The same intent again, its message gone: the next start still has the text and keeps it.
    @Test
    fun anAnswerTakenBeforeWhoseMessageIsGoneIsNotToldAsLost() {
        val ref = rig.add()
        endsBeforeSaving()
        rig.incoming.remove(ref)

        rig.reply()

        assertFalse(Said.LOST in rig.said)
        rig.restart()
        rig.recover()
        assertTrue(rig.isKept())
        assertEquals(listOf(Said.UNSENT), rig.said)
    }
}

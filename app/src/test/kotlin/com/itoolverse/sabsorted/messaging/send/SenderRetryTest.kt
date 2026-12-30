package com.itoolverse.sabsorted.messaging.send

import androidx.sqlite.SQLiteException
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderRetryTest {
    private val world = SendWorld()
    private val sender get() = world.sender

    @After
    fun close() = world.close()

    private fun reply(subId: Int? = 1) = runBlocking { sender.reply(Reply(CHAT, listOf(CHAT), TEXT, subId)) }

    private fun retry(subId: Int? = null) =
        runBlocking { world.sends().single().let { sender.retry(it.id, subId, it.attempt) } }

    /** A reply that ends as [SendState.FAILED]. */
    private fun failed() {
        world.store.refused += StoreCall.SET_BOX
        reply()
        world.store.refused.clear()
    }

    /** A reply that ends as [SendState.UNKNOWN]. */
    private fun unknown() {
        world.radio.throwsAfterRecording = true
        reply()
        world.radio.throwsAfterRecording = false
    }

    @Test
    fun aReplyIsHandedOverAtOnceAndLeavesTheDraft() {
        world.undoMs = UNDO_MS
        world.draft("typed")

        assertEquals(ReplyEnd.HANDED_ON, reply())

        assertEquals(1, world.radio.handOvers.size)
        assertEquals("typed", world.draftText())
    }

    @Test
    fun aBoxThatCannotBeChangedAfterTheCommitHandsNothingOver() {
        failed()

        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(0, world.radio.handOvers.size)
        val id = world.sends().single().id
        assertEquals(emptyList<Any>(), runBlocking { world.dao.parts(id) })
    }

    @Test
    fun itStaysNotSureWhereAnEarlierTryMayHaveGone() {
        unknown()
        world.store.refused += StoreCall.SET_BOX

        assertFalse(retry())

        assertEquals(listOf(SendState.UNKNOWN), world.states())
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aHandOverThatThrowsIsNotSure() {
        unknown()

        assertEquals(listOf(SendState.UNKNOWN), world.states())
        assertEquals(listOf(MessageBox.FAILED), world.boxes())
    }

    @Test
    fun anotherTryUsesTheSameRowAndTheNextAttempt() {
        failed()

        assertTrue(retry(subId = 2))

        val send = world.sends().single()
        assertEquals(2, send.attempt)
        assertEquals(2, send.simSubId)
        assertEquals(1, world.store.rows.size)
        assertEquals(
            2,
            world.radio.handOvers
                .single()
                .subId,
        )
    }

    @Test
    fun twoTapsAtOnceHandOverOnce() {
        failed()
        val id = world.sends().single().id

        val tries = runBlocking { List(2) { async(Dispatchers.Default) { sender.retry(id, null, 1) } }.awaitAll() }

        assertEquals(1, tries.count { it })
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aSecondTapThatSawTheSameAttemptSendsNothing() {
        failed()
        val id = world.sends().single().id
        world.store.refused += StoreCall.SET_BOX
        runBlocking { sender.retry(id, null, 1) }
        world.store.refused.clear()

        assertFalse(runBlocking { sender.retry(id, null, 1) })
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun aTryThatCannotReadSendsNothing() {
        failed()
        world.failNextDatabaseCall()

        assertFalse(runBlocking { sender.retry(1, null, 1) })
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun aRowThatIsGoneIsWrittenAgainBeforeATry() {
        failed()
        world.store.rows.clear()

        assertTrue(retry())

        assertEquals(listOf(MessageBox.OUTBOX), world.boxes())
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aRowThatIsNowAnotherMessageIsLeftAlone() {
        failed()
        val id = world.store.rows.firstKey()
        world.store.rows.clear()
        world.store.put(OutgoingSms(CHAT, "another", 7, 1), MessageBox.SENT)

        assertTrue(retry())

        assertEquals(MessageBox.SENT, world.store.rows[id]?.box)
        assertEquals(2, world.store.rows.size)
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun anotherSimIsWrittenToTheRowAndTheSendStillClaimsIt() {
        unknown()

        assertTrue(retry(subId = 2))

        val send = world.sends().single()
        assertEquals(2, world.store.rows[send.providerId]?.subId)
        assertTrue(retry().not())
        assertEquals(1, world.store.rows.size)
    }

    @Test
    fun withoutADatabaseEveryRecipientIsTried() {
        world.databasesThere.userThere = false
        var inserts = 0
        world.store.beforeCall = {
            if (it == StoreCall.INSERT) {
                if (++inserts == 1) world.store.refused += it else world.store.refused -= it
            }
        }

        val to = listOf(CHAT, "+910000000002", "+910000000003")
        assertEquals(ReplyEnd.LOST, runBlocking { sender.reply(Reply(CHAT, to, TEXT, 1)) })

        assertEquals(2, world.store.rows.size)
    }

    @Test
    fun nothingButFailedAndNotSureIsTriedAgain() {
        reply()

        assertFalse(retry())
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aSimThatIsGoneLeavesTheStateAsItWas() {
        unknown()
        world.radio.takeOut(1)

        assertFalse(retry())

        assertEquals(listOf(SendState.UNKNOWN), world.states())
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aFailedCommitOfAnotherTryLeavesTheMessageAsItWas() {
        unknown()
        world.failStatement("UPDATE send SET state = 'SENDING'", 1)

        assertFalse(retry())

        assertEquals(listOf(SendState.UNKNOWN), world.states())
        assertEquals(null, world.draftText())
    }

    @Test
    fun aSendLeftWaitingByAFailedCommitCanBeTriedAgain() {
        // Neither the commit nor anything after it can be written.
        var isFull = false
        world.driver.onStep = { _, sql ->
            if (sql.startsWith("UPDATE send SET state = 'SENDING'")) isFull = true
            if (isFull) throw SQLiteException("Error code: 13, message: made-up full disk")
        }
        assertEquals(ReplyEnd.KEPT, reply())
        assertEquals(listOf(SendState.UNDO_WAIT), world.states())
        world.driver.onStep = { _, _ -> }

        assertTrue(retry())

        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aReplyWithoutASimIsKept() {
        assertEquals(ReplyEnd.KEPT, reply(subId = null))

        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun aReplyWithoutADatabaseIsKeptInTheStore() {
        world.databasesThere.userThere = false

        assertEquals(ReplyEnd.KEPT, reply())

        assertEquals(listOf(MessageBox.FAILED), world.boxes())
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun aReplyThatNothingCanHoldIsLost() {
        world.databasesThere.userThere = false
        world.store.hasAccess = false

        assertEquals(ReplyEnd.LOST, reply())
    }

    @Test
    fun aRefusedReplyGoesToTheBox() {
        world.store.refused += StoreCall.INSERT

        assertEquals(ReplyEnd.KEPT, reply())

        assertEquals(TEXT, world.draftText())
        assertEquals(emptyList<SendState>(), world.states())
    }

    @Test
    fun anOutboxRowThatNoSendOwnsIsSetToFailed() {
        world.store.put(OutgoingSms(CHAT, TEXT, 5, 1), MessageBox.OUTBOX)

        runBlocking { sender.recover() }

        assertEquals(listOf(MessageBox.FAILED), world.boxes())
        assertTrue(world.isSettled)
    }

    @Test
    fun aRowOfASendThatIsBeingSentStaysInTheOutbox() {
        reply()

        runBlocking { sender.recover() }

        assertEquals(listOf(MessageBox.OUTBOX), world.boxes())
    }
}

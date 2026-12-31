package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderBoxTest {
    private val world = SendWorld()
    private val sender get() = world.sender

    @After
    fun close() = world.close()

    private fun fromBox(vararg to: String = arrayOf(CHAT)) = runBlocking { sender.fromBox(CHAT, to.toList(), 1) }

    @Test
    fun theDraftIsHandedOverWithOneRequestForEachPart() {
        world.radio.partLength = 4
        world.reports = true
        world.draft()

        val start = fromBox() as SendStart.HandedOver

        val handOver = world.radio.handOvers.single()
        assertEquals(TEXT, handOver.parts.joinToString(""))
        assertEquals(handOver.parts.size, handOver.sent.size)
        assertEquals(handOver.parts.size, handOver.delivered?.size)
        assertEquals(start.sendIds, world.handedOverSeen)
        assertEquals(listOf(SendState.SENDING), world.states())
        assertEquals(listOf(MessageBox.OUTBOX), world.boxes())
        assertNull(world.draftText())
        val send = world.sends().single()
        assertEquals(handOver.parts.size, send.partCount)
        assertEquals(handOver.parts.size, runBlocking { world.dao.parts(send.id) }.size)
    }

    @Test
    fun aDoubleTapSendsOnce() {
        world.draft()

        val starts =
            runBlocking {
                List(2) { async(Dispatchers.Default) { sender.fromBox(CHAT, listOf(CHAT), 1) } }.awaitAll()
            }

        assertEquals(1, starts.count { it == SendStart.NoDraft })
        assertEquals(1, world.radio.handOvers.size)
        assertEquals(1, world.store.rows.size)
    }

    @Test
    fun noDraftNoSend() {
        assertEquals(SendStart.NoDraft, fromBox())
        world.draft("  ")
        assertEquals(SendStart.NoDraft, fromBox())

        assertEquals(0, world.radio.handOvers.size)
        assertEquals(emptyList<SendState>(), world.states())
    }

    @Test
    fun aSaveOfTheBoxThatArrivesAfterTheSendIsDropped() =
        runBlocking {
            world.draft()
            val mark = sender.boxRead()
            fromBox()

            assertFalse(sender.saveDraft(mark, world.draftRow(TEXT)))

            assertNull(world.draftText())
        }

    @Test
    fun onlyOneOfUndoAndTheTimerWins() {
        repeat(10) { round ->
            SendWorld().use { world ->
                world.undoMs = UNDO_MS
                world.draft()
                runBlocking {
                    val start = world.sender.fromBox(CHAT, listOf(CHAT), 1) as SendStart.Waiting
                    val (_, timeUp) = world.timers.single()
                    world.radio.elapsed += UNDO_MS
                    val acts =
                        listOf<suspend () -> Unit>({ world.sender.undo(start.sendIds.single()) }, { timeUp() })
                    val ordered = if (round % 2 == 0) acts else acts.reversed()
                    ordered.map { async(Dispatchers.Default) { it() } }.awaitAll()
                }
                val isSent = world.radio.handOvers.size == 1
                assertEquals(!isSent, world.draftText() == TEXT)
                assertEquals(if (isSent) listOf(SendState.SENDING) else emptyList<SendState>(), world.states())
            }
        }
    }

    @Test
    fun undoGivesTheTextBackAndRemovesTheRow() {
        world.undoMs = UNDO_MS
        world.draft()
        val start = fromBox() as SendStart.Waiting

        assertTrue(runBlocking { sender.undo(start.sendIds.single()) })
        world.fire()

        assertEquals(TEXT, world.draftText())
        assertEquals(0, world.store.rows.size)
        assertEquals(emptyList<SendState>(), world.states())
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun theTimerSendsAtItsTime() {
        world.undoMs = UNDO_MS
        world.draft()
        fromBox()

        world.fire(lateMs = 30_000)

        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aTimerThatFiresEarlySetsItselfAgain() {
        world.undoMs = UNDO_MS
        world.draft()
        fromBox()

        world.fire(lateMs = -1)

        assertEquals(0, world.radio.handOvers.size)
        world.fire()
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aTimerMoreThanThirtySecondsLateSendsNothing() {
        world.undoMs = UNDO_MS
        world.draft()
        fromBox()

        world.fire(lateMs = 30_001)

        assertEquals(0, world.radio.handOvers.size)
        assertEquals(listOf(SendState.FAILED), world.states())
    }

    @Test
    fun aTimerAfterARestartOfThePhoneSendsNothing() {
        world.undoMs = UNDO_MS
        world.draft()
        fromBox()
        world.radio.boot++

        world.fire()

        assertEquals(0, world.radio.handOvers.size)
        assertEquals(listOf(SendState.FAILED), world.states())
    }

    @Test
    fun leavingGivesTheTextBackBeforeNewerText() =
        runBlocking {
            world.undoMs = UNDO_MS
            world.draft()
            fromBox()
            world.draft("newer")

            sender.leftTheApp()

            assertEquals("$TEXT\nnewer", world.draftText())
            assertEquals(0, world.store.rows.size)
        }

    @Test
    fun aSaveReadBeforeTheTextCameBackDoesNotWriteOverIt() =
        runBlocking {
            world.undoMs = UNDO_MS
            world.draft()
            fromBox()
            val mark = sender.boxRead()
            sender.leftTheApp()

            assertTrue(sender.saveDraft(mark, world.draftRow("newer")))

            assertEquals("$TEXT\nnewer", world.draftText())
        }

    @Test
    fun aRefusedDeleteKeepsTheSendUntilAStartSeesTheRowGone() {
        world.undoMs = UNDO_MS
        world.draft()
        val start = fromBox() as SendStart.Waiting
        world.store.refused += StoreCall.DELETE

        runBlocking { sender.undo(start.sendIds.single()) }

        assertEquals(TEXT, world.draftText())
        assertEquals(listOf(SendState.DRAFT), world.states())

        world.store.refused.clear()
        world.restart()
        runBlocking { world.sender.recover() }

        assertEquals(TEXT, world.draftText())
        assertEquals(emptyList<SendState>(), world.states())
        assertEquals(0, world.store.rows.size)
    }

    @Test
    fun aRoleLostDuringTheUndoTimeLeavesNotSent() {
        world.undoMs = UNDO_MS
        world.draft()
        fromBox()
        world.store.hasAccess = false

        world.fire()

        assertEquals(0, world.radio.handOvers.size)
        assertEquals(listOf(SendState.FAILED), world.states())
    }

    @Test
    fun withoutTheRoleTheDraftIsLeftAlone() {
        world.draft()
        world.store.hasAccess = false

        assertEquals(SendStart.NoRole, fromBox())
        assertEquals(TEXT, world.draftText())
    }

    @Test
    fun aSimThatIsGoneSendsNothingAndNoOtherIsUsed() {
        world.radio.takeOut(1)
        world.draft()

        assertTrue(fromBox() is SendStart.NotSent)

        assertEquals(0, world.radio.handOvers.size)
        assertEquals(listOf(SendState.FAILED), world.states())
    }

    @Test
    fun aRefusedInsertSendsNoneOfSeveral() {
        world.draft()
        var inserts = 0
        world.store.beforeCall = {
            if (it == StoreCall.INSERT && ++inserts == 2) world.store.refused += StoreCall.INSERT
        }

        assertEquals(SendStart.GivenBack, fromBox(CHAT, OTHER, THIRD))

        assertEquals(TEXT, world.draftText())
        assertEquals(0, world.store.rows.size)
        assertEquals(emptyList<SendState>(), world.states())
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun anInsertWhoseAnswerIsLostWritesOneRow() {
        world.store.losesInsertAnswer = true
        world.draft()

        fromBox()

        assertEquals(1, world.store.rows.size)
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aFailedFirstCommitGivesTheTextBack() {
        world.draft()
        world.failStatement("UPDATE send SET state = 'SENDING'", 1)

        assertEquals(SendStart.GivenBack, fromBox(CHAT, OTHER))

        assertEquals(TEXT, world.draftText())
        assertEquals(0, world.radio.handOvers.size)
        assertEquals(0, world.store.rows.size)
    }

    @Test
    fun aCommitThatFailsAtTheSecondOfThreeKeepsTheOthersInTheChat() {
        world.draft()
        world.failStatement("UPDATE send SET state = 'SENDING'", 2)

        val start = fromBox(CHAT, OTHER, THIRD) as SendStart.HandedOver

        assertFalse(start.isAllHandedOver)
        assertEquals(1, world.radio.handOvers.size)
        assertEquals(
            listOf(SendState.SENDING, SendState.FAILED, SendState.FAILED),
            runBlocking { world.dao.sendsOf(world.sends().first().operationId) }.map { it.state },
        )
        assertNull(world.draftText())
    }

    @Test
    fun aPictureDraftIsLeftAlone() =
        runBlocking {
            world.dao.putDraft(
                DraftRow(CHAT, CHAT, TEXT, attachmentFiles = "a", updatedAt = 1),
            )

            assertEquals(SendStart.HasAttachments, fromBox())
            assertEquals(TEXT, world.draftText())
        }

    @Test
    fun withoutADatabaseNothingIsSent() {
        world.draft()
        world.databasesThere.userThere = false

        assertEquals(SendStart.NotSaved, fromBox())
        assertEquals(0, world.radio.handOvers.size)
        assertEquals(0, world.store.rows.size)
    }

    private companion object {
        const val OTHER = "+910000000002"
        const val THIRD = "+910000000003"
    }
}

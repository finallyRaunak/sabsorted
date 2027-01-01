package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages whose undo time runs, and what else happens meanwhile. */
class SenderPendingTest {
    private val world = SendWorld().apply { undoMs = UNDO_MS }
    private val sender get() = world.sender

    @After
    fun close() = world.close()

    private fun send(text: String): SendStart {
        world.draft(text)
        return runBlocking { sender.fromBox(CHAT, listOf(CHAT), 1) }
    }

    private fun sendTwo(): Pair<Long, Long> {
        val first = send("one") as SendStart.Waiting
        val second = send("two") as SendStart.Waiting
        return first.sendIds.single() to second.sendIds.single()
    }

    // Queues behind whoever holds the lock, in the order of the calls.
    private fun <T> queued(work: suspend () -> T): Deferred<T> =
        CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) { work() }

    @Test
    fun twoPendingMessagesComeBackWithTheOldestFirst() =
        runBlocking {
            sendTwo()
            world.draft("typed")

            sender.leftTheApp()

            assertEquals("one\ntwo\ntyped", world.draftText())
            assertEquals(0, world.store.rows.size)
        }

    @Test
    fun aSaveReadBeforeTwoGiveBacksKeepsBoth() =
        runBlocking {
            sendTwo()
            val mark = sender.boxRead()
            sender.leftTheApp()

            sender.saveDraft(mark, world.draftRow("typed"))

            assertEquals("one\ntwo\ntyped", world.draftText())
        }

    @Test
    fun aSaveReadBetweenTwoUndosGetsOnlyTheLaterText() =
        runBlocking {
            val (first, second) = sendTwo()
            sender.undo(second)
            val mark = sender.boxRead()
            sender.undo(first)

            sender.saveDraft(mark, world.draftRow("two\ntyped"))

            assertEquals("one\ntwo\ntyped", world.draftText())
        }

    @Test
    fun undoStillStopsTheSendWhenADatabaseCallFails() {
        val id = (send("one") as SendStart.Waiting).sendIds.single()
        world.failNextDatabaseCall()

        runBlocking { sender.undo(id) }
        world.fire()

        assertEquals(0, world.radio.handOvers.size)
        assertEquals(listOf(SendState.FAILED), world.states())
    }

    @Test
    fun aTimerThatCannotReadSendsNothingAndLeavesNotSent() {
        val id = (send("one") as SendStart.Waiting).sendIds.single()
        world.failNextDatabaseCall()

        world.fire()

        assertEquals(0, world.radio.handOvers.size)
        assertEquals(listOf(SendState.FAILED), world.states())
        assertFalse(runBlocking { sender.undo(id) })
    }

    @Test
    fun textTypedAfterTheTapIsKept() =
        runBlocking {
            world.undoMs = 0
            world.draft("one")
            world.lock.lock()
            val start = queued { sender.fromBox(CHAT, listOf(CHAT), 1) }
            val mark = sender.boxRead()
            val saved = queued { sender.saveDraft(mark, world.draftRow("typed")) }
            world.lock.unlock()

            assertTrue(start.await() is SendStart.HandedOver)
            assertTrue(saved.await())
            assertEquals("typed", world.draftText())
        }

    @Test
    fun leavingBeforeTheWaitStartsGivesTheTextBackAndStartsNone() =
        runBlocking {
            world.draft("one")
            world.lock.lock()
            val start = queued { sender.fromBox(CHAT, listOf(CHAT), 1) }
            val left = queued { sender.leftTheApp() }
            world.lock.unlock()
            left.await()

            assertEquals(SendStart.GivenBack, start.await())
            assertEquals(0, world.timers.size)
            assertEquals("one", world.draftText())
        }

    @Test
    fun anUndoTimeThatCannotBeReadIsNeverNone() {
        world.choicesFail = true

        val start = send("one")

        assertEquals(SendStart.Waiting::class, start::class)
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun anUndoTimeThatCannotBeReadIsTheLastOneKnown() {
        send("one")
        world.choicesFail = true

        assertEquals(UNDO_MS, (send("two") as SendStart.Waiting).undoMs)
    }

    @Test
    fun aTimerThatWaitedForTheLockWhenTheAppWasLeftSendsNothing() =
        runBlocking {
            send("one")
            world.lock.lock()
            world.radio.elapsed += UNDO_MS
            val timer = queued { world.timers.removeAt(0).second() }
            val left = queued { sender.leftTheApp() }

            world.lock.unlock()
            timer.await()
            left.await()

            assertEquals(0, world.radio.handOvers.size)
            assertEquals("one", world.draftText())
            assertEquals(0, world.store.rows.size)
        }

    @Test
    fun textsGivenBackByALateTimerKeepTheirOrder() =
        runBlocking {
            sendTwo()
            world.lock.lock()
            world.radio.elapsed += UNDO_MS
            val timer = queued { world.timers.removeAt(0).second() }
            val left = queued { sender.leftTheApp() }

            world.lock.unlock()
            timer.await()
            left.await()

            assertEquals(0, world.radio.handOvers.size)
            assertEquals("one\ntwo", world.draftText())
        }
}

package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val UNDO = 5_000L
private val TRIES = listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L)

/** The undo time ends, or the app is left, while user.db gives no answer: the chat must not stay at "Sending". */
class UndoUnreadableTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    private fun waiting() {
        world.undoMs = UNDO
        world.draft(TEXT, CHAT)
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }
    }

    /** Fires every timer there is and comes, with user.db back once [readableAfter] has passed. */
    private fun runTimers(readableAfter: Long): List<Long> {
        val delays = mutableListOf<Long>()
        while (world.timers.isNotEmpty()) {
            val delay = world.timers.first().first
            delays += delay
            if (delays.sum() >= readableAfter) world.databasesThere.userThere = true
            world.fire()
        }
        return delays
    }

    @Test
    fun itIsMarkedNotSentSoonAfterUserDbIsBackAndNothingIsHandedOver() {
        waiting()
        world.databasesThere.userThere = false
        world.fire()

        val delays = runTimers(readableAfter = 5_000)

        assertTrue("$delays", delays.sum() <= 10_000)
        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun afterFiveTriesItIsLeftToTheNextStart() {
        waiting()
        world.databasesThere.userThere = false
        world.fire()

        assertEquals(TRIES, runTimers(readableAfter = Long.MAX_VALUE))

        world.databasesThere.userThere = true
        assertEquals(listOf(SendState.UNDO_WAIT), world.states())
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun theSameWhereTheAppIsLeft() {
        waiting()
        world.timers.clear()
        world.databasesThere.userThere = false
        runBlocking { world.sender.leftTheApp() }

        runTimers(readableAfter = 5_000)

        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(0, world.radio.handOvers.size)
    }
}

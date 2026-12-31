package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private val TRIES = listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L)

/** As for an SMS: where user.db gives no answer as the wait ends, the chat must not stay at "Sending". */
class PictureUndoUnreadableTest {
    private val phone = PictureWorld()
    private val world = phone.world

    @After
    fun close() = phone.close()

    private fun waiting(): Long {
        phone.choices = PictureChoices(undoMs = 5_000)
        phone.draft("made up words")
        phone.attach()
        phone.send()
        return phone.sends().single().id
    }

    /** Fires every timer there is and comes, with user.db back once [readableAfter] has passed. */
    private fun runTimers(readableAfter: Long): List<Long> {
        val delays = mutableListOf<Long>()
        while (world.timers.isNotEmpty()) {
            delays += world.timers.first().first
            if (delays.sum() >= readableAfter) world.databasesThere.userThere = true
            world.fire()
        }
        return delays
    }

    private fun assertNotSent() {
        assertEquals(SendState.FAILED, phone.state())
        assertEquals(0, phone.given.size)
    }

    @Test
    fun theTimerEndsWhileUserDbGivesNoAnswer() {
        waiting()
        world.databasesThere.userThere = false
        world.fire()

        runTimers(readableAfter = 5_000)

        assertNotSent()
    }

    @Test
    fun afterFiveTriesItIsLeftToTheNextStart() {
        waiting()
        world.databasesThere.userThere = false
        world.fire()

        assertEquals(TRIES, runTimers(readableAfter = Long.MAX_VALUE))

        world.databasesThere.userThere = true
        assertEquals(SendState.UNDO_WAIT, phone.state())
        assertEquals(0, phone.given.size)
    }

    @Test
    fun undoWhileUserDbGivesNoAnswer() {
        val id = waiting()
        world.timers.clear()
        world.databasesThere.userThere = false
        runBlocking { phone.sender.undo(id) }

        runTimers(readableAfter = 5_000)

        assertNotSent()
    }

    @Test
    fun theAppIsLeftWhileUserDbGivesNoAnswer() {
        waiting()
        world.timers.clear()
        world.databasesThere.userThere = false
        runBlocking { phone.sender.leftTheApp() }

        runTimers(readableAfter = 5_000)

        assertNotSent()
    }
}

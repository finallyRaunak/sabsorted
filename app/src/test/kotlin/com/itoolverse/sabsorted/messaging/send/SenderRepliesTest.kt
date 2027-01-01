package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OTHER = "+910000000009"

class SenderRepliesTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    // The process ends as the first of two is handed over. The first may still go, and its alert would go with it.
    @Test
    fun aReplyToTwoIsToldByTheOneThatWasNotHandedOver() {
        val replies = world.sender.replies
        val both = Reply("x", listOf(CHAT, OTHER), TEXT, 1)
        val stamp = runBlocking { replies.stamp() }
        world.atSend = { world.dieAt = world.points + 2 }
        runCatching { runBlocking { replies.send(both, stamp) } }
        world.atSend = {}
        world.restart()

        val outcome = runBlocking { world.sender.replies.settle(both, stamp) }

        val unsent = world.sends().single { it.recipient == OTHER }
        assertEquals(listOf(CHAT), world.radio.handOvers.map { it.address })
        assertEquals(SendState.FAILED, unsent.state)
        assertEquals(unsent.id, outcome.sendId)
        assertEquals(Replied.PARTLY, outcome.end)
        assertTrue(outcome.isSure)
        val looked = runBlocking { world.sender.replies.look(stamp) } as Looked.Found
        assertEquals(unsent.id, looked.outcome.sendId)
        assertEquals(Replied.PARTLY, looked.outcome.end)
    }

    @Test
    fun aReplySettledWithoutItsRecordsIsNotSureToHaveStayed() {
        val replies = world.sender.replies
        world.databasesThere.userThere = false

        val outcome = runBlocking { replies.settle(Reply(CHAT, listOf(CHAT), TEXT, 1), replies.stamp()) }

        assertEquals(Replied.KEPT, outcome.end)
        assertFalse(outcome.isSure)
    }
}

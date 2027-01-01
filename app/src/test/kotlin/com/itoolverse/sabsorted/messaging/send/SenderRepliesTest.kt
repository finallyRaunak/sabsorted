package com.itoolverse.sabsorted.messaging.send

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SenderRepliesTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    @Test
    fun aReplySettledWithoutItsRecordsIsNotSureToHaveStayed() {
        val replies = world.sender.replies
        world.databasesThere.userThere = false

        val outcome = runBlocking { replies.settle(Reply(CHAT, listOf(CHAT), TEXT, 1), replies.stamp()) }

        assertEquals(Replied.KEPT, outcome.end)
        assertFalse(outcome.isSure)
    }
}

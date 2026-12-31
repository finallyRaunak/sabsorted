package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** A success that comes while another try is being got ready, and cannot be written. */
class RetryLateSuccessTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    @Test
    fun aSuccessThatArrivesBeforeTheCommitAndCannotBeWrittenStopsTheRetry() {
        world.radio.throwsAfterRecording = true
        runBlocking { world.sender.reply(Reply(CHAT, listOf(CHAT), TEXT, 1)) }
        world.radio.throwsAfterRecording = false
        val first =
            world.radio.handOvers
                .single()
                .sent
                .single()
        // The result waits for the send lock, which the retry holds; its write has failed by then.
        var late: Job? = null
        world.atParts = {
            world.atParts = {}
            world.failsDatabaseCall = { true }
            late =
                CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
                    world.sender.result(first, RESULT_ACCEPTED, null)
                }
            world.failsDatabaseCall = { false }
        }

        val send = world.sends().single()
        assertFalse(runBlocking { world.sender.retry(send.id, null, send.attempt) })

        assertEquals(1, world.radio.handOvers.size)
        runBlocking { checkNotNull(late).join() }
        // Once the lock is free the success is written and the message says so.
        assertEquals(listOf(SendState.SENT), world.states())
    }
}

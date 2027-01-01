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
import kotlin.concurrent.thread

/** Long enough for the result to be written and to wait for the send lock, which the retry holds. */
private const val LOCK_WAIT_MS = 500L

/** A success that comes while another try is being got ready. */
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

    // Written before the wait for the send lock, and not yet worked into the state: only the stored part says so.
    @Test
    fun aSuccessThatIsStoredBeforeTheCommitStopsTheRetry() {
        world.radio.throwsAfterRecording = true
        runBlocking { world.sender.reply(Reply(CHAT, listOf(CHAT), TEXT, 1)) }
        world.radio.throwsAfterRecording = false
        val first =
            world.radio.handOvers
                .single()
                .sent
                .single()
        var late: Thread? = null
        world.atParts = {
            world.atParts = {}
            val result = thread { runBlocking { world.sender.result(first, RESULT_ACCEPTED, null) } }
            result.join(LOCK_WAIT_MS)
            late = result
        }

        val send = world.sends().single()
        assertFalse(runBlocking { world.sender.retry(send.id, null, send.attempt) })

        assertEquals(1, world.radio.handOvers.size)
        late?.join()
        assertEquals(listOf(SendState.SENT), world.states())
    }
}

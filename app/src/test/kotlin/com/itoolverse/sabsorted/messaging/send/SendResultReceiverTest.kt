package com.itoolverse.sabsorted.messaging.send

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class HeardSending : Sending {
    val heard = mutableListOf<String>()

    override suspend fun reply(reply: Reply) = ReplyEnd.LOST

    override suspend fun simFor(chatKey: String) = SimAnswer.Ask

    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) {
        heard += "result ${address.send} $code $error"
    }

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) {
        heard += "delivery ${address.send} $status"
    }

    override suspend fun recover() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class SendResultReceiverTest {
    private val sending = HeardSending()

    @Test
    fun eachKindGoesToItsOwnCall() =
        runTest {
            sending.take(ResultAddress(5, 1, 0, false), code = -1, error = null, status = -1)
            sending.take(ResultAddress(6, 1, 0, false), code = 1, error = 34, status = -1)
            sending.take(ResultAddress(7, 1, 0, true), code = -1, error = null, status = 64)

            assertEquals(listOf("result 5 -1 null", "result 6 1 34", "delivery 7 64"), sending.heard)
        }

    @Test
    fun aReportThatCannotBeReadIsNegative() {
        val pdu = byteArrayOf(1)

        assertEquals(32, statusOf(pdu, "3gpp") { _, _ -> 32 })
        assertTrue(statusOf(null, "3gpp") { _, _ -> 32 } < 0)
        assertTrue(statusOf(pdu, "3gpp") { _, _ -> null } < 0)
        assertTrue(statusOf(pdu, null) { _, _ -> error("made up") } < 0)
    }

    @Test
    fun theBroadcastIsFinishedAfterTheWork() =
        runTest {
            val done = mutableListOf<String>()

            finishing({ done += "finished" }) { done += "worked" }
            advanceUntilIdle()

            assertEquals(listOf("worked", "finished"), done)
            assertEquals(0, currentTime)
        }

    @Test
    fun theLimitEndsTheWaitingAndTheWorkGoesOn() =
        runTest {
            val done = mutableListOf<String>()
            val held = CompletableDeferred<Unit>()

            val work =
                finishing({ done += "finished" }) {
                    held.await()
                    done += "stored"
                }
            advanceUntilIdle()

            assertEquals(listOf("finished"), done)
            // Under the ten seconds a receiver has.
            assertTrue(currentTime in 1..9_999)
            assertTrue(work.isActive)
            held.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf("finished", "stored"), done)
        }

    @Test
    fun whatTheWorkThrowsReachesTheHandlerAndTheBroadcastIsFinished() =
        runTest {
            val unhandled = mutableListOf<Throwable>()
            val handler = CoroutineExceptionHandler { _, error -> unhandled += error }
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) + handler)
            var finished = 0

            scope.finishing({ finished++ }) { error("made up") }
            advanceUntilIdle()

            assertEquals(listOf("made up"), unhandled.map { it.message })
            assertEquals(1, finished)
        }
}

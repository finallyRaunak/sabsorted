package com.itoolverse.sabsorted.messaging.send

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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
    fun theBroadcastIsFinishedAfterTheWorkAlsoWhenItThrowsOrTakesTooLong() =
        runTest {
            val done = mutableListOf<String>()

            finishing({ done += "finished" }) { done += "worked" }
            runCatching { finishing({ done += "after throw" }) { error("made up") } }
            finishing({ done += "after limit" }) { awaitCancellation() }

            assertEquals(listOf("worked", "finished", "after throw", "after limit"), done)
            // Under the ten seconds a receiver has.
            assertTrue(currentTime in 1..9_999)
        }
}

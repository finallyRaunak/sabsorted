package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.DeliveryResult
import com.itoolverse.sabsorted.data.user.DeliveryResult.DELIVERED
import com.itoolverse.sabsorted.data.user.DeliveryResult.NOT_DELIVERED
import com.itoolverse.sabsorted.data.user.DeliveryResult.STILL_TRYING
import com.itoolverse.sabsorted.data.user.SendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val OK = -1
private const val ORDERS = 500

private val ok = PartResult(OK)
private val bad = PartResult(1)
private val none = PartResult()
private val got = PartResult(OK, delivery = DELIVERED)

class ResultRulesTest {
    private class Row(
        val name: String,
        val attempts: List<List<PartResult>>,
        val waiting: SendState,
        val over: SendState = waiting,
    )

    private val table =
        listOf(
            Row("no answer", listOf(listOf(none)), SendState.SENDING, SendState.UNKNOWN),
            Row("one of two", listOf(listOf(ok, none)), SendState.SENDING, SendState.UNKNOWN),
            Row("failed and none", listOf(listOf(bad, none)), SendState.SENDING, SendState.UNKNOWN),
            Row("all accepted", listOf(listOf(ok, ok)), SendState.SENT),
            Row("all failed", listOf(listOf(bad, bad)), SendState.FAILED),
            Row("a mix", listOf(listOf(ok, bad)), SendState.UNKNOWN),
            Row("all delivered", listOf(listOf(got, got)), SendState.DELIVERED),
            Row("one delivered", listOf(listOf(got, ok)), SendState.SENT),
            Row("still trying", listOf(listOf(PartResult(OK, delivery = STILL_TRYING))), SendState.SENT),
            Row("not delivered", listOf(listOf(PartResult(OK, delivery = NOT_DELIVERED))), SendState.SENT),
            Row(
                "reports before the sent results",
                listOf(listOf(PartResult(delivery = DELIVERED))),
                SendState.SENDING,
                SendState.DELIVERED,
            ),
            Row("parts of two attempts", listOf(listOf(got, ok), listOf(ok, got)), SendState.SENT),
            Row("half of each accepted", listOf(listOf(ok, bad), listOf(bad, ok)), SendState.UNKNOWN),
            Row("earlier all failed", listOf(listOf(bad), listOf(bad)), SendState.FAILED),
            Row("earlier unanswered, later failed", listOf(listOf(none), listOf(bad)), SendState.UNKNOWN),
            Row("earlier accepted in part, later failed", listOf(listOf(ok, bad), listOf(bad, bad)), SendState.UNKNOWN),
            Row("earlier sent, later failed", listOf(listOf(ok), listOf(bad)), SendState.SENT),
            Row("earlier sent, later unanswered", listOf(listOf(ok), listOf(none)), SendState.SENT),
            Row(
                "earlier failed, later unanswered",
                listOf(listOf(bad), listOf(none)),
                SendState.SENDING,
                SendState.UNKNOWN,
            ),
            Row("earlier delivered, later failed", listOf(listOf(got), listOf(bad)), SendState.DELIVERED),
        )

    @Test
    fun everyRowOfTheStates() {
        table.forEach {
            assertEquals(it.name, it.waiting, stateOf(it.attempts))
            assertEquals("${it.name}, wait over", it.over, stateOf(it.attempts, isWaitOver = true))
        }
    }

    private class Report(
        val attempt: Int,
        val part: Int,
        val code: Int? = null,
        val delivery: DeliveryResult? = null,
    )

    private fun apply(
        parts: Array<Array<PartResult>>,
        report: Report,
    ) {
        val old = parts[report.attempt][report.part]
        parts[report.attempt][report.part] =
            if (report.code != null) old.withSent(report.code, null) else old.withDelivery(report.delivery)
    }

    @Test
    fun theSameReportsInAnyOrderGiveTheSameState() {
        val random = Random(7)
        repeat(ORDERS / 10) { case ->
            val sizes = List(1 + random.nextInt(3)) { 1 + random.nextInt(3) }
            val reports =
                sizes.flatMapIndexed { attempt, size ->
                    List(size * 3) {
                        val part = random.nextInt(size)
                        if (random.nextBoolean()) {
                            Report(attempt, part, code = if (random.nextInt(3) > 0) OK else 1)
                        } else {
                            Report(attempt, part, delivery = DeliveryResult.entries.random(random))
                        }
                    }
                }
            val ends =
                List(ORDERS) {
                    val parts = Array(sizes.size) { Array(sizes[it]) { PartResult() } }
                    reports.shuffled(random).forEach { apply(parts, it) }
                    val attempts = parts.map { it.toList() }
                    stateOf(attempts) to stateOf(attempts, isWaitOver = true)
                }.distinct()
            assertEquals("case $case", 1, ends.size)
        }
    }

    @Test
    fun aFinalReportStaysAndAnAcceptedPartStays() {
        assertEquals(got, got.withDelivery(STILL_TRYING))
        assertEquals(got, got.withDelivery(NOT_DELIVERED))
        assertEquals(got, got.withDelivery(null))
        val failed = PartResult(OK, delivery = NOT_DELIVERED)
        assertEquals(failed, failed.withDelivery(STILL_TRYING))
        assertEquals(ok, ok.withSent(1, 30))
        assertEquals(PartResult(1, 30), PartResult(1, 30).withSent(2, 40))
        assertEquals(PartResult(OK), PartResult(1, 30).withSent(OK, null))
    }

    @Test
    fun theStatusInsideAReport() {
        assertNull(deliveryOf(-1))
        assertEquals(DELIVERED, deliveryOf(0))
        assertEquals(DELIVERED, deliveryOf(31))
        assertEquals(STILL_TRYING, deliveryOf(32))
        assertEquals(STILL_TRYING, deliveryOf(63))
        assertEquals(NOT_DELIVERED, deliveryOf(64))
        assertEquals(NOT_DELIVERED, deliveryOf(255))
        // CDMA: the error class in bits 24 and 25, the code in bits 16 to 23.
        assertEquals(DELIVERED, deliveryOf(0x00020000))
        assertEquals(STILL_TRYING, deliveryOf(0x02040000))
        assertEquals(NOT_DELIVERED, deliveryOf(0x030D0000))
        assertEquals(NOT_DELIVERED, deliveryOf(0x01000000))
    }

    @Test
    fun theReasonsAreKeptApartAndAnUnknownCodeKeepsItsNumber() {
        val reasons =
            mapOf(
                2 to SendReason.FLIGHT_MODE,
                4 to SendReason.NO_SIGNAL,
                116 to SendReason.NO_SIGNAL,
                135 to SendReason.NO_SIGNAL,
                120 to SendReason.SIM_GONE,
                134 to SendReason.SIM_GONE,
                7 to SendReason.REFUSED,
                8 to SendReason.REFUSED,
                28 to SendReason.REFUSED,
                1 to SendReason.UNKNOWN,
                9999 to SendReason.UNKNOWN,
            )
        reasons.forEach { (code, reason) ->
            assertEquals(SendProblem(reason, code), problemOf(listOf(listOf(PartResult(code)))))
        }
    }

    @Test
    fun theReasonIsThatOfTheLatestFailure() {
        val attempts = listOf(listOf(PartResult(2)), listOf(ok, PartResult(4)), listOf(none))
        assertEquals(SendProblem(SendReason.NO_SIGNAL, 4), problemOf(attempts))
        assertNull(problemOf(listOf(listOf(ok, none))))
    }

    @Test
    fun aReportOfFailureIsTold() {
        assertTrue(isNotDelivered(listOf(listOf(ok, PartResult(OK, delivery = NOT_DELIVERED)))))
        assertFalse(isNotDelivered(listOf(listOf(PartResult(OK, delivery = NOT_DELIVERED)), listOf(got))))
        assertFalse(isNotDelivered(listOf(listOf(PartResult(OK, delivery = STILL_TRYING)))))
    }

    @Test
    fun onlyTheAllowedChangesAreMade() {
        val allowed =
            mapOf(
                SendState.SENDING to setOf(SendState.SENT, SendState.DELIVERED, SendState.FAILED, SendState.UNKNOWN),
                SendState.SENT to setOf(SendState.DELIVERED),
                SendState.UNKNOWN to setOf(SendState.SENT, SendState.FAILED, SendState.DELIVERED),
                SendState.FAILED to setOf(SendState.SENT, SendState.DELIVERED, SendState.UNKNOWN),
            )
        SendState.entries.forEach { from ->
            SendState.entries.forEach { to ->
                assertEquals("$from to $to", to in allowed[from].orEmpty(), from.mayBecome(to))
            }
        }
    }
}

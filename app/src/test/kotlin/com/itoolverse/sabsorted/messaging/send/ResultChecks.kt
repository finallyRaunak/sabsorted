package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.DeliveryResult
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue

private val NEVER_HANDED = listOf(SendState.FAILED, SendState.DRAFT, SendState.UNDO_WAIT)

/** What is stored of every part, by send, attempt and part. */
internal fun SendWorld.storedResults(): Map<Triple<Long, Int, Int>, Pair<Int?, DeliveryResult?>> =
    runBlocking {
        sends()
            .flatMap { dao.parts(it.id) }
            .associate { Triple(it.sendId, it.attempt, it.partIndex) to (it.sentResult to it.deliveryResult) }
    }

/** No result that was stored is gone or has become less. */
internal fun SendWorld.assertKept(
    where: String,
    before: Map<Triple<Long, Int, Int>, Pair<Int?, DeliveryResult?>>,
) {
    val now = storedResults()
    before.forEach { (part, was) ->
        val (sent, delivery) = was
        val (sentNow, deliveryNow) = now[part] ?: (null to null)
        if (sent != null) assertTrue("$where: result lost", sentNow == sent || sentNow == RESULT_ACCEPTED)
        if (delivery == DeliveryResult.DELIVERED) assertEquals("$where: report lost", delivery, deliveryNow)
    }
}

private fun SendWorld.stateFromStored(send: SendRow): SendState {
    val attempts =
        runBlocking { dao.parts(send.id) }
            .groupBy { it.attempt }
            .values
            .map { attempt -> attempt.map { PartResult(it.sentResult, it.sentError, it.deliveryResult) } }
    // With no part nothing was handed over, so it is never in doubt.
    if (attempts.isEmpty()) return send.state.takeIf { it in NEVER_HANDED } ?: SendState.FAILED
    return stateOf(attempts, isWaitOver = send.state != SendState.SENDING)
}

/**
 * Every state is what the stored parts give, and every row is in the box of its state. A row of a message being
 * sent may still be in the failed box, when the process ended before the hand-over.
 */
internal fun SendWorld.assertStatesFollow(where: String) {
    sends().forEach { send ->
        assertEquals("$where: state", stateFromStored(send), send.state)
        val box =
            when (send.state) {
                SendState.SENT, SendState.DELIVERED -> MessageBox.SENT
                SendState.FAILED, SendState.UNKNOWN -> MessageBox.FAILED
                else -> null
            }
        val row = store.rows[send.providerId]
        if (box != null && row != null) assertEquals("$where: box of ${send.state}", box, row.box)
    }
}

/** The next start, and then the end of the wait: nothing is left as being sent. */
internal fun SendWorld.startAgainAndWaitItOut(where: String) {
    val handed = radio.handOvers.size
    restart()
    runBlocking { sender.recover() }
    assertStatesFollow("$where, started")
    waitRunsOut()
    assertTrue("$where: still sending", SendState.SENDING !in states())
    assertTrue("$where: job left", work.jobs.isEmpty())
    assertStatesFollow("$where, waited")
    assertEquals("$where: handed over by a result or a start", handed, radio.handOvers.size)
    sends().forEach { assertNotEquals(where, SendState.UNDO_WAIT, it.state) }
}

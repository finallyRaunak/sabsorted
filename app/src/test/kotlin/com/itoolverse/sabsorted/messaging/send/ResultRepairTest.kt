package com.itoolverse.sabsorted.messaging.send

import androidx.sqlite.SQLiteException
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

private const val OK = -1
private const val OTHER = "+910000000002"

/** Sends that never left the phone, results that could not be written, and the job made before a hand-over. */
class ResultRepairTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    private fun send(to: List<String> = listOf(CHAT)) =
        runBlocking {
            world.draft()
            world.sender.fromBox(CHAT, to, 1)
        }

    private fun retry() =
        runBlocking {
            val send = world.sends().first { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
            world.sender.retry(send.id, null, send.attempt)
        }

    private fun parts() = runBlocking { world.sends().flatMap { world.dao.parts(it.id) } }

    private fun problem() =
        problemOf(
            parts().groupBy { it.attempt }.values.map { attempt ->
                attempt.map { PartResult(it.sentResult, it.sentError, it.deliveryResult) }
            },
        )

    private fun failStatements(start: String) {
        world.driver.onStep = { _, sql ->
            if (sql.startsWith(start)) throw SQLiteException("Error code: 13, message: made-up full disk")
        }
    }

    private fun heal() {
        world.driver.onStep = { _, _ -> }
    }

    /** Another try with the SIM gone, and one with the change of box refused. */
    private fun assertStaysNotSent() {
        val handed = world.radio.handOvers.size
        world.radio.takeOut(1)
        retry()
        assertTrue(SendState.UNKNOWN !in world.states())
        world.radio.active += SIM_ONE
        world.store.refused += StoreCall.SET_BOX
        retry()
        world.store.refused.clear()
        assertTrue(SendState.UNKNOWN !in world.states())
        assertTrue(SendState.FAILED in world.states())
        assertEquals(handed, world.radio.handOvers.size)
        world.assertStatesFollow("another try")
    }

    private fun waiting() {
        world.undoMs = UNDO_MS
        send()
    }

    @Test
    fun aSimRemovedInTheUndoTimeStaysNotSent() {
        waiting()
        world.radio.takeOut(1)
        world.fire()
        world.radio.active += SIM_ONE

        assertStaysNotSent()
    }

    @Test
    fun aLateTimerStaysNotSent() {
        waiting()
        world.fire(lateMs = 31_000)

        assertStaysNotSent()
    }

    @Test
    fun aDeathWhileWaitingStaysNotSent() {
        waiting()
        world.restart()
        runBlocking { world.sender.recover() }

        assertStaysNotSent()
    }

    @Test
    fun aRoleLostInTheUndoTimeStaysNotSent() {
        waiting()
        world.store.hasAccess = false
        world.fire()
        world.store.hasAccess = true

        assertStaysNotSent()
    }

    @Test
    fun aCommitThatFailedStaysNotSent() {
        world.failStatement("UPDATE send SET state = 'SENDING'", 2)
        send(listOf(CHAT, OTHER))
        heal()
        assertEquals(1, world.radio.handOvers.size)

        assertStaysNotSent()
    }

    @Test
    fun aBoxRefusedAtTheFirstHandOverStaysNotSent() {
        world.store.refused += StoreCall.SET_BOX
        send()
        world.store.refused.clear()

        assertStaysNotSent()
    }

    private fun assertSimGone() {
        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(SendReason.SIM_GONE, problem()?.reason)
        assertEquals(listOf(1), parts().map { it.attempt })
        world.assertStatesFollow("sim gone")
    }

    @Test
    fun aSimGoneWhenTheTimerFiresIsKept() {
        waiting()
        world.radio.takeOut(1)
        world.fire()

        assertSimGone()
    }

    @Test
    fun aSimGoneAtTheTapIsKept() {
        world.radio.takeOut(1)
        send()

        assertSimGone()
    }

    @Test
    fun aSimGoneForAReplyIsKept() {
        world.radio.takeOut(1)
        runBlocking { world.sender.reply(Reply(CHAT, listOf(CHAT), TEXT, 1)) }

        assertSimGone()
    }

    @Test
    fun aLostRoleIsNotTakenForASimGone() {
        waiting()
        world.store.hasAccess = false
        world.radio.takeOut(1)
        world.fire()

        assertNull(problem())
    }

    @Test
    fun anotherTryAfterASimGoneTakesTheNextAttempt() {
        world.radio.takeOut(1)
        send()
        world.radio.active += SIM_ONE

        retry()

        assertEquals(
            2,
            world.radio.handOvers
                .single()
                .sent
                .single()
                .attempt,
        )
        assertEquals(listOf(SendState.SENDING), world.states())
    }

    @Test
    fun androidsWordWinsOverOurOwn() =
        runBlocking {
            world.radio.takeOut(1)
            send()
            val address = ResultAddress(world.sends().single().id, 1, 0, false)

            world.sender.result(address, 4, null)
            assertEquals(SendReason.NO_SIGNAL, problem()?.reason)
            world.sender.result(address, OK, null)

            assertEquals(listOf(SendState.SENT), world.states())
        }

    @Test
    fun theJobIsThereBeforeAndroidIsCalled() {
        world.atSend = { throw Killed() }

        runCatching { send() }

        assertEquals(setOf(RESULT_WAIT_WORK), world.work.jobs.keys)
    }

    @Test
    fun workManagerIsNotWaitedFor() {
        val held = mutableListOf<Runnable>()
        world.waitRunsOn = Executor { held += it }

        send()

        assertEquals(1, world.radio.handOvers.size)
        assertEquals(emptySet<String>(), world.work.jobs.keys)
        held.forEach { it.run() }
        assertEquals(setOf(RESULT_WAIT_WORK), world.work.jobs.keys)
    }

    @Test
    fun noJobStaysWhenNothingWasHandedOver() {
        world.store.refused += StoreCall.SET_BOX

        send()

        assertEquals(emptySet<String>(), world.work.jobs.keys)
    }

    /** A result whose two writes both fail; the database works again afterwards. */
    private fun answerUnwritten() {
        failStatements("UPDATE OR ABORT `send_part`")
        world.answer(0, OK)
        heal()
        assertEquals(listOf(null), parts().map { it.sentResult })
    }

    @Test
    fun anUnwrittenResultIsWrittenAtTheNextSettle() {
        send()
        answerUnwritten()

        world.waitRunsOut(0)

        assertEquals(listOf(OK), parts().map { it.sentResult })
        assertEquals(listOf(SendState.SENT), world.states())
    }

    @Test
    fun anUnwrittenResultIsWrittenAtTheNextResult() {
        send()
        answerUnwritten()
        runBlocking { world.draft("second") }
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }

        world.answer(1, OK)

        assertEquals(listOf(SendState.SENT, SendState.SENT), world.states())
    }

    @Test
    fun anUnwrittenResultIsSeenBeforeAnotherTry() {
        send()
        world.waitRunsOut()
        answerUnwritten()

        retry()

        assertEquals(1, world.radio.handOvers.size)
        assertEquals(listOf(SendState.SENT), world.states())
    }

    @Test
    fun aStoredDeliveryStopsAnotherTry() {
        world.reports = true
        send()
        world.waitRunsOut()
        failStatements("UPDATE send SET state = ?")
        world.report(0, 0)

        retry()

        assertEquals(1, world.radio.handOvers.size)
    }

    /** Sent, the wait ran out, and from then on no part can be written. */
    private fun unwritableAfterTheWait(reports: Boolean = false) {
        world.reports = reports
        send()
        world.waitRunsOut()
        failStatements("UPDATE OR ABORT `send_part`")
    }

    private fun assertNoOtherTry() {
        assertFalse(retry())
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aSuccessThatStillCannotBeWrittenStopsAnotherTry() {
        unwritableAfterTheWait()
        world.answer(0, OK)

        assertNoOtherTry()
        heal()
        assertNoOtherTry()
        assertEquals(listOf(SendState.SENT), world.states())
    }

    @Test
    fun aDeliveryThatStillCannotBeWrittenStopsAnotherTry() {
        unwritableAfterTheWait(reports = true)
        world.report(0, 0)

        assertNoOtherTry()
    }

    @Test
    fun aSuccessOfOnePartThatCannotBeWrittenStopsAnotherTry() {
        world.radio.partLength = 4
        unwritableAfterTheWait()
        runBlocking {
            world.sender.result(
                world.radio.handOvers
                    .single()
                    .sent
                    .last(),
                OK,
                null,
            )
        }

        assertNoOtherTry()
    }

    @Test
    fun aFailureThatCannotBeWrittenDoesNotStopAnotherTry() {
        unwritableAfterTheWait()
        world.answer(0, 1)

        assertTrue(retry())
    }

    @Test
    fun aTryThatCannotReadTheResultsIsNoTry() {
        send()
        world.waitRunsOut()
        world.failNextDatabaseCall()

        assertNoOtherTry()
    }

    private fun assertNotSentWithoutAReason() {
        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(emptyList<Any>(), parts())
        assertEquals(0, world.radio.handOvers.size)
    }

    @Test
    fun simsThatAreNotKnownAtTheTapAreNotTakenForAGoneSim() {
        world.radio.simsUnknown = true
        send()

        assertNotSentWithoutAReason()
    }

    @Test
    fun simsThatAreNotKnownWhenTheTimerFiresAreNotTakenForAGoneSim() {
        waiting()
        world.radio.simsUnknown = true
        world.fire()

        assertNotSentWithoutAReason()
    }

    @Test
    fun simsThatAreNotKnownMakeNoOtherTry() {
        world.radio.simsUnknown = true
        send()

        assertFalse(retry())
        world.radio.simsUnknown = false
        assertTrue(retry())
    }

    private companion object {
        val SIM_ONE = Sim(1, 0, "SIM one")
    }
}

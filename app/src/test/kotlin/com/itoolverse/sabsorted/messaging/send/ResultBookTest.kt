package com.itoolverse.sabsorted.messaging.send

import androidx.sqlite.SQLiteException
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

private const val OK = -1
private const val OTHER = "+910000000002"

/** What the results of a message make of it. */
class ResultBookTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    private fun send(
        to: List<String> = listOf(CHAT),
        text: String = TEXT,
    ) {
        world.draft(text)
        runBlocking { world.sender.fromBox(CHAT, to, 1) }
    }

    private fun assertOne(
        state: SendState,
        box: MessageBox,
        operation: OperationState,
    ) {
        assertEquals(listOf(state), world.states())
        assertEquals(listOf(box), world.boxes())
        assertEquals(listOf(operation), world.operationStates())
    }

    private fun parts() = runBlocking { world.dao.parts(world.sends().single().id) }

    @Test
    fun everyPartAcceptedIsSent() {
        world.radio.partLength = 4
        send()

        world.answer(0, OK)

        assertOne(SendState.SENT, MessageBox.SENT, OperationState.DONE)
    }

    @Test
    fun everyPartFailedIsNotSent() {
        send()

        world.answer(0, 4)

        assertOne(SendState.FAILED, MessageBox.FAILED, OperationState.FAILED)
        assertEquals(listOf(4), parts().map { it.sentResult })
    }

    @Test
    fun aMixIsNotKnown() {
        world.radio.partLength = 4
        send()

        world.answer(0, OK, 1)

        assertOne(SendState.UNKNOWN, MessageBox.FAILED, OperationState.FAILED)
    }

    @Test
    fun theStateOfOnePersonIsNotThatOfAnother() {
        send(listOf(CHAT, OTHER))

        world.answer(0, OK)
        assertEquals(listOf(OperationState.RUNNING, OperationState.RUNNING), world.operationStates())
        world.answer(1, 1)

        val states = world.sends().associate { it.recipient to it.state }
        assertEquals(1, states.values.count { it == SendState.SENT })
        assertEquals(1, states.values.count { it == SendState.FAILED })
        assertEquals(listOf(OperationState.FAILED, OperationState.FAILED), world.operationStates())
    }

    @Test
    fun aReportOfEveryPartIsDelivered() {
        world.reports = true
        send()
        world.answer(0, OK)

        world.report(0, 0)
        world.report(0, 32)

        assertOne(SendState.DELIVERED, MessageBox.SENT, OperationState.DONE)
    }

    @Test
    fun aReportBeforeTheSentResultChangesNothingUntilItIsSent() {
        world.reports = true
        send()

        world.report(0, 0)
        assertEquals(listOf(SendState.SENDING), world.states())
        world.answer(0, OK)

        assertEquals(listOf(SendState.DELIVERED), world.states())
    }

    @Test
    fun aReportOfFailureLeavesItSent() {
        world.reports = true
        send()
        world.answer(0, OK)

        world.report(0, 64)

        assertEquals(listOf(SendState.SENT), world.states())
        assertEquals(1, parts().count { it.deliveryResult != null })
    }

    @Test
    fun theResultIsStoredBeforeTheSendLockIsFree() =
        runBlocking {
            send()
            val address =
                world.radio.handOvers
                    .single()
                    .sent
                    .single()
            world.lock.lock()

            val taking =
                CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) {
                    world.sender.result(address, OK, null)
                }

            assertEquals(listOf(OK), parts().map { it.sentResult })
            assertEquals(listOf(SendState.SENDING), world.states())
            world.lock.unlock()
            taking.await()
            assertEquals(listOf(SendState.SENT), world.states())
        }

    @Test
    fun aHandOverLeavesOneJobWithNothingInIt() {
        send()

        val job = world.work.jobs.getValue(RESULT_WAIT_WORK)
        assertEquals(setOf(RESULT_WAIT_WORK), world.work.jobs.keys)
        assertEquals(RESULT_WAIT_MS, job.workSpec.initialDelay)
        assertEquals(
            emptyMap<String, Any?>(),
            job.workSpec.input.keyValueMap,
        )
    }

    @Test
    fun theJobWaitsForTheOldest() {
        send(text = "one")
        world.radio.elapsed += 60_000
        send(text = "two")

        assertEquals(
            RESULT_WAIT_MS - 60_000,
            world.work.jobs
                .getValue(RESULT_WAIT_WORK)
                .workSpec.initialDelay,
        )
    }

    @Test
    fun noJobIsLeftWhenNothingWaits() {
        send()

        world.answer(0, OK)

        assertEquals(emptySet<String>(), world.work.jobs.keys)
    }

    @Test
    fun noResultInTheWaitIsNotKnownAndALateOneCorrectsIt() {
        send()
        world.work.jobs.clear()
        // The wall clock is nothing to go by.
        world.now += 24 * 60 * 60_000L

        world.waitRunsOut(RESULT_WAIT_MS - 1)
        assertEquals(listOf(SendState.SENDING), world.states())
        assertEquals(
            1L,
            world.work.jobs
                .getValue(RESULT_WAIT_WORK)
                .workSpec.initialDelay
                .coerceAtMost(1),
        )
        world.waitRunsOut(1)
        assertOne(SendState.UNKNOWN, MessageBox.FAILED, OperationState.FAILED)
        assertEquals(emptySet<String>(), world.work.jobs.keys)
        world.answer(0, OK)

        assertOne(SendState.SENT, MessageBox.SENT, OperationState.DONE)
    }

    @Test
    fun anotherStartOfThePhoneEndsTheWait() {
        send()
        world.radio.boot++
        world.restart()

        runBlocking { world.sender.recover() }

        assertOne(SendState.UNKNOWN, MessageBox.FAILED, OperationState.FAILED)
    }

    @Test
    fun aReportAfterTheWaitShowsItDelivered() {
        world.reports = true
        send()
        world.waitRunsOut()

        world.report(0, 0)

        assertEquals(listOf(SendState.DELIVERED), world.states())
    }

    @Test
    fun theJobEndsTheWait() =
        runBlocking {
            send()
            world.radio.elapsed += RESULT_WAIT_MS
            val source =
                object : ResultsSource {
                    override fun results(): ResultRecorder = world.book
                }

            endWaits(source)

            assertEquals(listOf(SendState.UNKNOWN), world.states())
            assertEquals(1, world.radio.handOvers.size)
        }

    @Test
    fun aLateResultOfAnEarlierTryShowsItSent() {
        send()
        world.waitRunsOut()
        val send = world.sends().single()
        runBlocking { world.sender.retry(send.id, null, send.attempt) }

        world.answer(0, OK)
        assertEquals(listOf(SendState.SENT), world.states())
        world.answer(1, 1)

        assertOne(SendState.SENT, MessageBox.SENT, OperationState.DONE)
        assertEquals(2, world.radio.handOvers.size)
    }

    @Test
    fun aStateThatCouldNotBeWrittenIsWorkedOutAtTheNextStart() {
        send()
        world.failStatement("UPDATE send SET state", 1)

        world.answer(0, OK)
        assertEquals(listOf(OK), parts().map { it.sentResult })
        world.driver.onStep = { _, _ -> }
        runBlocking { world.sender.recover() }

        assertOne(SendState.SENT, MessageBox.SENT, OperationState.DONE)
    }

    @Test
    fun aResultThatCouldNotBeStoredIsTriedAgain() {
        send()
        world.failStatement("UPDATE OR ABORT `send_part`", 1)

        world.answer(0, OK)

        assertEquals(listOf(SendState.SENT), world.states())
    }

    @Test
    fun anotherTryLooksAtTheStoredResultsFirst() {
        send()
        world.waitRunsOut()
        world.failStatement("UPDATE send SET state", 1)
        world.answer(0, OK)
        world.driver.onStep = { _, _ -> }
        val send = world.sends().single()
        assertEquals(SendState.UNKNOWN, send.state)

        runBlocking { world.sender.retry(send.id, null, send.attempt) }

        assertEquals(1, world.radio.handOvers.size)
        assertEquals(listOf(SendState.SENT), world.states())
    }

    @Test
    fun aBoxThatCouldNotBeMovedIsMovedAtTheNextStart() {
        send()
        world.store.refused += StoreCall.SET_BOX

        world.answer(0, OK)
        assertEquals(listOf(SendState.SENT), world.states())
        assertEquals(listOf(MessageBox.OUTBOX), world.boxes())
        world.store.refused.clear()
        world.restart()
        runBlocking { world.sender.recover() }

        assertOne(SendState.SENT, MessageBox.SENT, OperationState.DONE)
    }

    @Test
    fun aFailedRowOfASentMessageIsMovedAtTheNextStart() {
        send()
        world.waitRunsOut()
        world.store.refused += StoreCall.SET_BOX
        world.answer(0, OK)
        assertEquals(listOf(MessageBox.FAILED), world.boxes())
        world.store.refused.clear()

        runBlocking { world.sender.recover() }

        assertEquals(listOf(MessageBox.SENT), world.boxes())
    }

    @Test
    fun aRowThatThePersonDeletedIsNotTriedForEver() {
        send()
        world.store.rows.clear()
        world.answer(0, OK)
        world.store.calls.clear()

        runBlocking { world.sender.recover() }
        runBlocking { world.sender.recover() }

        assertEquals(0, world.store.calls.count { it == StoreCall.SET_BOX })
    }

    @Test
    fun aResultForASendThatIsGoneIsNothing() {
        send()

        runBlocking { world.sender.result(ResultAddress(12, 1, 0, false), OK, null) }

        assertEquals(listOf(SendState.SENDING), world.states())
    }

    @Test
    fun theJobStaysWhenTheDatabaseCannotBeRead() {
        send()
        world.work.jobs.clear()
        world.failsDatabaseCall = { true }

        world.waitRunsOut()

        assertEquals(setOf(RESULT_WAIT_WORK), world.work.jobs.keys)
        world.failsDatabaseCall = { false }
    }

    @Test
    fun aJobThatCannotBeMadeStopsNothing() {
        world.work.fails = true

        send()
        world.answer(0, OK)

        assertOne(SendState.SENT, MessageBox.SENT, OperationState.DONE)
    }

    @Test
    fun aStoredSuccessStopsAnotherTryEvenWhenTheStateCannotBeWritten() {
        send()
        world.waitRunsOut()
        // Both the write after the result and the one before the try.
        world.driver.onStep = { _, sql ->
            if (sql.startsWith("UPDATE send SET state = ?")) throw SQLiteException("Error code: 13, message: made up")
        }
        world.answer(0, OK)
        val send = world.sends().single()
        assertEquals(SendState.UNKNOWN, send.state)

        val isTried = runBlocking { world.sender.retry(send.id, null, send.attempt) }

        assertFalse(isTried)
        assertEquals(1, world.radio.handOvers.size)
    }

    @Test
    fun aMessageThatWasNeverHandedOverEndsItsOperation() {
        world.radio.takeOut(1)

        send(listOf(CHAT, OTHER))

        assertEquals(listOf(OperationState.FAILED, OperationState.FAILED), world.operationStates())
    }

    @Test
    fun aHandOverStoppedByTheBoxEndsItsOperation() {
        world.store.refused += StoreCall.SET_BOX

        send()

        assertEquals(listOf(OperationState.FAILED), world.operationStates())
    }
}

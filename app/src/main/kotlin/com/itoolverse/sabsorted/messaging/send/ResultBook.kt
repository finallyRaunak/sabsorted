package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val STEP = "send-results"

/** Kept with an operation while a row of its sends may be in the wrong box of Android's store. */
private const val BOX_PENDING = "box"

/** Between two looks at a wait that is over and could not be ended. */
private const val AGAIN_MS = 60_000L

/**
 * Stores what Android reports and works out the state of each send from all that is stored. It has no way to hand
 * a message to Android. [lock] is the send lock, which comes before every other lock.
 */
@Suppress("LongParameterList", "TooManyFunctions") // Each is one thing from outside, or one act.
class ResultBook(
    databases: DatabaseAccess,
    private val store: SendStore,
    messages: MessageStore,
    private val bootCount: () -> Int,
    private val elapsedMs: () -> Long,
    private val wait: ResultWait,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher,
    private val lock: Mutex,
) : ResultRecorder {
    private val records = SendRecords(databases)
    private val rows = StoreRows(store, records, messages)

    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) {
        if (!address.isDelivery) take(address) { it.withSent(code, error) }
    }

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) {
        val result = deliveryOf(status)
        if (address.isDelivery && result != null) take(address) { it.withDelivery(result) }
    }

    override suspend fun handedOver(sendId: Long) {
        records.send(sendId)?.let { send -> records.change { follow(it, send.operationId) } }
        arrange()
    }

    override suspend fun bringUpToDate(sendId: Long) {
        records.change { settle(it, sendId) }?.let { writeBoxes(it) }
    }

    override suspend fun settle() =
        locked {
            records.read { it.unsettledResults() }?.forEach { bringUpToDate(it) }
            records.read { it.openSendOperations() }?.forEach { operation ->
                records.change { follow(it, operation) }
                if (records.read { it.operation(operation)?.errorCode } == BOX_PENDING) writeBoxes(operation)
            }
            arrange()
        }

    /*
     * Stored before the wait for the send lock, so that nothing that holds it can cost the report. One write that
     * failed is tried once more under the lock.
     */
    private suspend fun take(
        address: ResultAddress,
        change: (PartResult) -> PartResult,
    ) = onIo {
        val isStored = write(address, change)
        lock.withLock {
            if (!isStored) write(address, change)
            bringUpToDate(address.send)
            arrange()
        }
    }

    /** False when it could not be written; a part that is no longer there needs no writing. */
    private suspend fun write(
        address: ResultAddress,
        change: (PartResult) -> PartResult,
    ): Boolean =
        records.change { dao ->
            val row = dao.part(address.send, address.attempt, address.part)
            if (row != null) {
                val old = row.result()
                val new = change(old)
                if (new != old) dao.setPart(row.with(new))
            }
            true
        } == true

    /** The operation whose rows are to be moved, when the state of [sendId] changed. */
    private suspend fun settle(
        dao: SendDao,
        sendId: Long,
    ): Long? {
        val send = dao.send(sendId)
        if (send == null || !move(dao, send)) return null
        dao.setOperationError(send.operationId, BOX_PENDING)
        follow(dao, send.operationId)
        return send.operationId
    }

    /** To the state that all the stored parts give, where that change is allowed. */
    private suspend fun move(
        dao: SendDao,
        send: SendRow,
    ): Boolean {
        val parts = dao.parts(send.id)
        val attempts = parts.groupBy { it.attempt }.values.map { attempt -> attempt.map { it.result() } }
        val to = stateOf(attempts, isWaitOver = send.state != SendState.SENDING || leftToWait(send) == 0L)
        // A message is delivered only once it is sent.
        val isThroughSent = send.state == SendState.SENDING && to == SendState.DELIVERED
        if (isThroughSent) dao.move(send.id, SendState.SENDING, SendState.SENT)
        val from = if (isThroughSent) SendState.SENT else send.state
        return send.state.mayBecome(to) && dao.move(send.id, from, to) == 1
    }

    /** The state of an operation from those of its sends, one for each person. */
    private suspend fun follow(
        dao: SendDao,
        operationId: Long,
    ) {
        val states = dao.sendsOf(operationId).map { it.state }
        val state =
            when {
                states.isEmpty() -> null
                SendState.SENDING in states -> OperationState.RUNNING
                SendState.UNDO_WAIT in states -> OperationState.WAITING
                SendState.FAILED in states || SendState.UNKNOWN in states -> OperationState.FAILED
                else -> OperationState.DONE
            }
        if (state != null && dao.operation(operationId)?.state != state) {
            dao.setOperationState(operationId, state, clock())
        }
    }

    /** Puts each row in the box its state asks for, and forgets the pending mark once all are there. */
    private suspend fun writeBoxes(operationId: Long) {
        val sends = records.read { it.sendsOf(operationId) } ?: return
        val isDone = sends.map { isInItsBox(it) }.all { it }
        if (isDone) records.change { it.setOperationError(operationId, null) }
    }

    private suspend fun isInItsBox(send: SendRow): Boolean {
        val box =
            when (send.state) {
                SendState.SENT, SendState.DELIVERED -> MessageBox.SENT
                SendState.FAILED, SendState.UNKNOWN -> MessageBox.FAILED
                else -> null
            }
        val id = send.providerId
        // A row that no longer holds the message has no box to be in.
        return box == null || id == null || store.setBox(smsRef(id), send.sms(), box) || rows.holds(id, send) == false
    }

    /** The running time still to be waited for a result; 0 after another start of the phone. */
    private fun leftToWait(send: SendRow): Long {
        val since = send.handedElapsed
        val passed = if (since == null || send.bootCount != bootCount()) -1 else elapsedMs() - since
        return if (passed < 0) 0 else (RESULT_WAIT_MS - passed).coerceAtLeast(0)
    }

    /** The one job, for the send that has waited longest; none when nothing waits. */
    private suspend fun arrange() {
        val sending = records.read { it.sending() }
        when {
            sending == null -> wait.after(RESULT_WAIT_MS)
            sending.isEmpty() -> wait.none()
            else -> wait.after(sending.minOf { leftToWait(it) }.takeIf { it > 0 } ?: AGAIN_MS)
        }
    }

    private suspend fun onIo(work: suspend () -> Unit) =
        withContext(io) { Step.running(STEP) { withContext(NonCancellable) { work() } } }

    private suspend fun locked(work: suspend () -> Unit) = onIo { lock.withLock { work() } }

    private fun SendPartRow.result() = PartResult(sentResult, sentError, deliveryResult)

    private fun SendPartRow.with(result: PartResult) =
        SendPartRow(sendId, attempt, partIndex, result.sentResult, result.sentError, result.delivery)
}

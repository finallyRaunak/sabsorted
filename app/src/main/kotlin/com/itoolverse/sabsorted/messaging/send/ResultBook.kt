package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.user.DeliveryResult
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
import java.util.concurrent.ConcurrentLinkedQueue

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
    /** The time since the start of the phone without its sleep. */
    private val uptimeMs: () -> Long,
    private val wait: ResultWait,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher,
    private val lock: Mutex,
    private val pictures: PictureBoxes? = null,
    private val failures: SendWatch = SendWatch.None,
) : ResultRecorder {
    private val records = SendRecords(databases)
    private val rows = StoreRows(store, records, messages)

    /** One report of one part: ids and codes, nothing of the message. */
    private class Report(
        val address: ResultAddress,
        val isSuccess: Boolean,
        /** When an answer of the hand-over came, in time since boot; null for a delivery report. */
        val answeredAt: Long?,
        val change: (PartResult) -> PartResult,
    )

    /** The operation whose state moved, if one did. */
    private class Moved(
        val operationId: Long?,
    )

    /** Reports that could not be written, for the next chance. They are lost with the process. */
    private val unwritten = ConcurrentLinkedQueue<Report>()

    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) {
        if (address.isDelivery) return
        take(Report(address, code == RESULT_ACCEPTED, elapsedMs()) { it.withSent(code, error) })
    }

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) {
        val result = deliveryOf(status)
        if (!address.isDelivery || result == null) return
        val isSuccess = result == DeliveryResult.DELIVERED
        take(Report(address, isSuccess, answeredAt = null) { it.withDelivery(result) })
    }

    override fun handingOver() = wait.unlessThere(RESULT_WAIT_MS)

    override suspend fun notHandedOver() = arrange()

    override suspend fun handedOver(sendId: Long) {
        failures.watch(sendId)
        records.send(sendId)?.let { send -> records.change { it.follow(send.operationId, clock()) } }
        arrange()
    }

    override suspend fun bringUpToDate(sendId: Long): Boolean {
        failures.retrying(sendId)
        (writeUnwritten().toSet() - sendId).forEach { workOut(it) }
        val isUpToDate = workOut(sendId)
        return isUpToDate && !holdsSuccess(sendId)
    }

    override fun holdsSuccess(sendId: Long) = unwritten.any { it.isSuccess && it.address.send == sendId }

    override suspend fun settle() {
        locked {
            failures.watchSending()
            val written = writeUnwritten()
            (written + records.read { it.unsettledResults() }.orEmpty()).distinct().forEach { workOut(it) }
            records.read { it.openSendOperations() }?.forEach { operation ->
                records.change { it.follow(operation, clock()) }
                if (records.read { it.operation(operation)?.errorCode } == BOX_PENDING) writeBoxes(operation)
            }
            arrange()
        }
        failures.look()
    }

    // Stored before the wait for the send lock, so that nothing that holds it can cost the report.
    private suspend fun take(report: Report) =
        onIo {
            // Kept until it is seen to be written, so that another try under the lock cannot miss it.
            unwritten.add(report)
            if (write(report)) unwritten.remove(report)
            lock.withLock {
                failures.watchSending()
                // Also writes it, if it could not be written just now.
                bringUpToDate(report.address.send)
                arrange()
            }
            failures.look()
        }

    /** False when it could not be written; a part that is no longer there needs no writing. */
    private suspend fun write(report: Report): Boolean =
        records.change { dao ->
            val row = dao.part(report.address.send, report.address.attempt, report.address.part)
            if (row != null) {
                val old = row.result()
                val new = report.change(old)
                if (new != old) dao.setPart(row.with(new))
                // With the answer, so that a new process knows from when those behind are no longer held up.
                report.answeredAt?.let { dao.setAnswered(row.sendId, row.attempt, it, bootCount()) }
            }
            true
        } == true

    /** The sends of the reports that are written now. */
    private suspend fun writeUnwritten(): List<Long> {
        val written = unwritten.filter { write(it) }
        unwritten.removeAll(written.toSet())
        return written.map { it.address.send }
    }

    /** False when the stored results could not be read, or what follows from them not be written. */
    private suspend fun workOut(sendId: Long): Boolean {
        val moved = records.change { Moved(settle(it, sendId)) } ?: return false
        moved.operationId?.let { writeBoxes(it) }
        return true
    }

    /** The operation whose rows are to be moved, when the state of [sendId] changed. */
    private suspend fun settle(
        dao: SendDao,
        sendId: Long,
    ): Long? {
        val send = dao.send(sendId)
        if (send == null || !move(dao, send)) return null
        dao.setOperationError(send.operationId, BOX_PENDING)
        dao.follow(send.operationId, clock())
        return send.operationId
    }

    /** To the state that all the stored parts give, where that change is allowed. */
    private suspend fun move(
        dao: SendDao,
        send: SendRow,
    ): Boolean {
        val attempts = dao.parts(send.id).attempts()
        // With no part nothing was handed over: there is nothing to be in doubt about.
        if (attempts.isEmpty()) return false
        val to = stateOf(attempts, isWaitOver = send.state != SendState.SENDING || leftToWait(dao, send) == 0L)
        // A message is delivered only once it is sent.
        val isThroughSent = send.state == SendState.SENDING && to == SendState.DELIVERED
        if (isThroughSent) dao.move(send.id, SendState.SENDING, SendState.SENT)
        val from = if (isThroughSent) SendState.SENT else send.state
        return send.state.mayBecome(to) && dao.move(send.id, from, to) == 1
    }

    /** Puts each row in the box its state asks for, and forgets the pending mark once all are there. */
    private suspend fun writeBoxes(operationId: Long) {
        val sends = records.read { it.sendsOf(operationId) } ?: return
        val isDone = sends.map { isInItsBox(it) }.all { it }
        if (isDone) records.change { it.setOperationError(operationId, null) }
    }

    private suspend fun isInItsBox(send: SendRow): Boolean {
        if (send.kind == MessageKind.MMS) return pictures?.isInItsBox(send) == true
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

    /** The time still to be waited for a result; 0 after another start of the phone. */
    private suspend fun leftToWait(
        dao: SendDao,
        send: SendRow,
    ): Long = waitOf(dao, send).left

    private suspend fun waitOf(
        dao: SendDao,
        send: SendRow,
    ): PictureWait {
        val since = send.handedElapsed
        val passed = if (since == null || send.bootCount != bootCount()) -1 else elapsedMs() - since
        return when {
            passed < 0 -> PictureWait(0, 0)
            send.kind == MessageKind.MMS -> dao.pictureWait(send, passed, bootCount(), uptimeMs())
            else -> (RESULT_WAIT_MS - passed).coerceAtLeast(0).let { PictureWait(it, it) }
        }
    }

    /** The one job, for the send that is to be looked at first; none when nothing waits. */
    private suspend fun arrange() {
        val delays = records.read { dao -> dao.sending().map { waitOf(dao, it).delay } }
        when {
            delays == null -> wait.after(RESULT_WAIT_MS)
            delays.isEmpty() -> wait.none()
            else -> wait.after(delays.min().takeIf { it > 0 } ?: AGAIN_MS)
        }
    }

    private suspend fun onIo(work: suspend () -> Unit) =
        withContext(io) { Step.running(STEP) { withContext(NonCancellable) { work() } } }

    private suspend fun locked(work: suspend () -> Unit) = onIo { lock.withLock { work() } }

    private fun SendPartRow.with(result: PartResult) =
        SendPartRow(sendId, attempt, partIndex, result.sentResult, result.sentError, result.delivery)
}

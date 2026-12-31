package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState

/** Another try of one send, at the person's tap. Called under the send lock. */
internal class Retry(
    private val records: SendRecords,
    private val rows: StoreRows,
    private val handOver: HandOver,
    private val results: ResultRecorder,
) {
    /**
     * [seenAttempt] is the attempt the person saw when tapping. [waiting] are the operations whose undo time this
     * process is counting. True when Android was called.
     */
    suspend fun run(
        sendId: Long,
        subId: Int?,
        seenAttempt: Int,
        waiting: Set<Long>,
    ): Boolean {
        val isUpToDate = results.bringUpToDate(sendId)
        val send = triable(sendId, waiting)?.takeIf { isUpToDate && it.attempt == seenAttempt } ?: return false
        val sim = subId ?: send.simSubId
        val isReady = handOver.isAble(sim) && rows.ensure(send)
        return isReady && records.send(sendId)?.let { handOver.hand(it, sim) } == Handed.YES
    }

    private suspend fun triable(
        sendId: Long,
        waiting: Set<Long>,
    ): SendRow? {
        // A picture message is tried again by what sends it.
        val send = records.send(sendId)?.takeIf { it.kind == MessageKind.SMS } ?: return null
        // Left waiting by a commit that failed.
        if (send.state == SendState.UNDO_WAIT && send.operationId !in waiting) {
            records.move(sendId, SendState.UNDO_WAIT, SendState.FAILED)
        }
        return records.send(sendId)?.takeIf { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
    }
}

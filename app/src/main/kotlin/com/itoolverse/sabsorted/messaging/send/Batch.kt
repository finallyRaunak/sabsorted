package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState

/** The sends of one message together: their rows, then each one's hand-over. */
internal class Batch(
    private val records: SendRecords,
    private val rows: StoreRows,
    private val handOver: HandOver,
    private val undoing: Undo,
) {
    /** Every row is written before any send is handed over. */
    suspend fun addRows(sends: List<SendRow>) = sends.all { rows.add(it) }

    /** After a row was refused. */
    suspend fun giveBackOrFail(sends: List<SendRow>): SendStart {
        val operation = sends.first().operationId
        if (undoing.giveBack(operation)) return SendStart.GivenBack
        // The text stays in the chat, so each recipient needs a row, also those not tried yet.
        records.read { it.sendsOf(operation) }?.forEach { rows.ensure(it) }
        records.failWaiting(operation)
        return SendStart.NotSent(sends.map { it.id })
    }

    /** Hands over those of [sends] that still wait. */
    suspend fun handAll(sends: List<SendRow>): SendStart {
        val ids = sends.map { it.id }
        val handed = mutableListOf<Long>()
        val isSaved = ids.all { handOne(it, handed) }
        val operation = sends.first().operationId
        // With somebody handed over already, nothing is given back.
        val isBack = !isSaved && handed.isEmpty() && undoing.giveBack(operation)
        if (!isSaved && !isBack) records.failWaiting(operation)
        return when {
            isBack -> SendStart.GivenBack
            handed.isEmpty() -> SendStart.NotSent(ids)
            else -> SendStart.HandedOver(handed, isAllHandedOver = handed.size == ids.size)
        }
    }

    /** False when a commit failed, so that nothing more is to be handed over. */
    private suspend fun handOne(
        sendId: Long,
        handed: MutableList<Long>,
    ): Boolean {
        val send = records.send(sendId)
        if (send != null && send.state != SendState.UNDO_WAIT) return true
        val result = send?.let { handOver.hand(it, it.simSubId) } ?: Handed.NOT_SAVED
        if (result == Handed.YES) handed += sendId
        if (result == Handed.UNABLE) {
            val isSimGone = handOver.isSimGone(send?.simSubId)
            records.change { dao ->
                val isMoved = dao.move(sendId, SendState.UNDO_WAIT, SendState.FAILED) == 1
                // Kept as a part of its own, so that the reason can still be told.
                if (isMoved && isSimGone && send != null) {
                    dao.insertParts(listOf(SendPartRow(sendId, send.attempt, 0, RESULT_SIM_GONE)))
                }
                send?.let { dao.follow(it.operationId) }
            }
        }
        return result != Handed.NOT_SAVED
    }
}

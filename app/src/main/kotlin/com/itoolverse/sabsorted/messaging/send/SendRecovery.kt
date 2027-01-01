package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendState

private val OPEN = listOf(SendState.DRAFT, SendState.UNDO_WAIT)
private val NOT_GONE = listOf(SendState.FAILED, SendState.UNKNOWN)

/** Settles what an ended process left. Nothing here hands anything to Android. */
internal class SendRecovery(
    private val records: SendRecords,
    private val rows: StoreRows,
    private val store: SendStore,
    private val messages: MessageStore,
) {
    /** [waiting] are the operations whose undo time this process is counting. */
    suspend fun run(waiting: Set<Long>) {
        // Picture messages have other rows, and are settled by what sends them.
        val sends = records.read { it.unsettled(OPEN, NOT_GONE) }?.filter { it.kind == MessageKind.SMS } ?: return
        sends.forEach { send ->
            when (send.state) {
                SendState.DRAFT -> {
                    rows.drop(send)
                }

                SendState.UNDO_WAIT -> {
                    if (send.operationId !in waiting) {
                        rows.ensure(send)
                        records.move(send.id, SendState.UNDO_WAIT, SendState.FAILED)
                    }
                }

                // A row that could not be written before.
                else -> {
                    rows.ensure(send)
                }
            }
        }
        settleOutbox()
    }

    /** A row in the outbox looks as if it is being sent: only a send in SENDING may have one. */
    private suspend fun settleOutbox() {
        val outbox = (store.outboxRows() as? StoreAnswer.Rows)?.value.orEmpty()
        if (outbox.isEmpty()) return
        val read = messages.read(outbox.map { it.ref }) as? StoreAnswer.Rows
        read?.value?.filter { it.box == MessageBox.OUTBOX }?.forEach { settle(it) }
    }

    private suspend fun settle(message: StoredMessage) {
        val states = records.read { dao -> dao.sendsAt(message.ref.id, message.dateMs).map { it.state } }
        if (states == null || SendState.SENDING in states) return
        val isSent = SendState.SENT in states || SendState.DELIVERED in states
        val address =
            message.parties
                .firstOrNull()
                ?.address
                .orEmpty()
        val sms = OutgoingSms(address, message.body, message.dateMs, message.subId)
        store.setBox(message.ref, sms, if (isSent) MessageBox.SENT else MessageBox.FAILED)
    }
}

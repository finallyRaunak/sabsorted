package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendRow

/** The row each send has in Android's store. */
internal class StoreRows(
    private val store: SendStore,
    private val records: SendRecords,
) {
    /** With no database nothing is sent, and a failed row keeps the text in the chat. */
    fun keep(message: Outgoing): ReplyEnd {
        val isKept =
            message.recipients.all {
                store.insertFailed(OutgoingSms(it, message.body, message.dateMs, message.subId)) > 0
            }
        return if (isKept) ReplyEnd.KEPT else ReplyEnd.LOST
    }

    /** Writes the row of a send just saved and records its id. False when the store refused it. */
    suspend fun add(send: SendRow): Boolean {
        val id = store.insertFailed(send.sms()).takeIf { it > 0 } ?: unclaimed(send)?.firstOrNull()
        return id != null && record(send, id)
    }

    /** As [add] for a send that may have its row already: it is looked for first, and inserted only if absent. */
    suspend fun ensure(send: SendRow): Boolean {
        if (send.providerId != null) return true
        val found = unclaimed(send)
        return when {
            found == null -> false
            found.isEmpty() -> add(send)
            else -> record(send, found.first())
        }
    }

    /**
     * Deletes the row of a send whose text went back to the box, and then the send. Both are kept while the row
     * is not seen to be gone.
     */
    suspend fun drop(send: SendRow) {
        val ids = send.providerId?.let(::listOf) ?: unclaimed(send) ?: return
        val isGone = ids.all { (store.delete(smsRef(it), send.sms()) as? StoreAnswer.Rows)?.value == true }
        if (isGone) {
            records.change { dao ->
                dao.deleteAllParts(send.id)
                dao.deleteSend(send.id)
                dao.deleteOperationWithoutSends(send.operationId)
            }
        }
    }

    private suspend fun record(
        send: SendRow,
        id: Long,
    ) = records.change { it.setRow(send.id, id) } == 1

    /** The rows that hold this message and that no other send names. Null when that cannot be known. */
    private suspend fun unclaimed(send: SendRow): List<Long>? {
        val found = store.find(send.sms()) as? StoreAnswer.Rows ?: return null
        return records.read { dao ->
            found.value.filter { id -> dao.sendsAt(id, send.messageDateMs).all { it.id == send.id } }
        }
    }
}

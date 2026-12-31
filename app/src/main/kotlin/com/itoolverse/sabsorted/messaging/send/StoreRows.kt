package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendRow

/** The row each send has in Android's store. */
internal class StoreRows(
    private val store: SendStore,
    private val records: SendRecords,
    private val messages: MessageStore,
) {
    /** With no database nothing is sent, and a failed row keeps the text in the chat. */
    fun keep(message: Outgoing): ReplyEnd {
        // Every one is tried: a text kept for one person is better than for none.
        val isKept =
            message.recipients
                .map { store.insertFailed(OutgoingSms(it, message.body, message.dateMs, message.subId)) > 0 }
                .all { it }
        return if (isKept) ReplyEnd.KEPT else ReplyEnd.LOST
    }

    /** Writes the row of a send just saved and records its id. False when the store refused it. */
    suspend fun add(send: SendRow): Boolean {
        val id = store.insertFailed(send.sms()).takeIf { it > 0 } ?: unclaimed(send)?.firstOrNull()
        return id != null && record(send, id)
    }

    /**
     * As [add] for a send that may have its row already. The row it names must still hold its message; else it is
     * looked for, and inserted only if absent.
     */
    suspend fun ensure(send: SendRow): Boolean {
        val id = send.providerId
        return when (if (id == null) false else holds(id, send)) {
            true -> true
            false -> findOrAdd(send)
            null -> false
        }
    }

    /**
     * Whether the row [id] still holds the message of [send], or null when the store cannot be read. Not asked of
     * [SendStore.find], which goes by the SIM: a try that ended half way can leave the row on another.
     */
    suspend fun holds(
        id: Long,
        send: SendRow,
    ): Boolean? {
        val read = messages.read(listOf(smsRef(id))) as? StoreAnswer.Rows ?: return null
        return read.value.any { message ->
            !message.box.isIncoming &&
                message.dateMs == send.messageDateMs &&
                message.body == send.body.orEmpty() &&
                message.parties
                    .firstOrNull()
                    ?.address
                    .orEmpty() == send.recipient
        }
    }

    private suspend fun findOrAdd(send: SendRow): Boolean {
        // A row of this message is it, whatever SIM it was saved for.
        val found = unclaimed(send, store::findOnAnySim)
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
    private suspend fun unclaimed(
        send: SendRow,
        find: (OutgoingSms) -> StoreAnswer<List<Long>> = store::find,
    ): List<Long>? {
        val found = find(send.sms()) as? StoreAnswer.Rows ?: return null
        return records.read { dao ->
            found.value.filter { id -> dao.sendsAt(id, send.messageDateMs).all { it.id == send.id } }
        }
    }
}

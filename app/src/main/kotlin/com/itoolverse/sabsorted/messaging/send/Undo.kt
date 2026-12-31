package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState

/** Gives the text of a message back to the box, while nothing of it has been handed to Android. */
internal class Undo(
    private val records: SendRecords,
    private val rows: StoreRows,
    private val drafts: Drafts,
) {
    /**
     * Only when every send of [operationId] still waits, so that the text is given back once. False when it was
     * not: the sends are as they were.
     */
    suspend fun giveBack(operationId: Long): Boolean {
        val chat = records.read { it.sendsOf(operationId) }?.firstOrNull()?.chatKey
        // Where the notes of the draft cannot be settled, the text stays in the chat as "Not sent".
        val isSafe = chat != null && drafts.canPutBack(chat)
        val given =
            records.change { dao ->
                val sends = dao.sendsOf(operationId)
                if (!isSafe || sends.isEmpty() || sends.any { it.state != SendState.UNDO_WAIT }) return@change null
                sends.forEach { dao.move(it.id, SendState.UNDO_WAIT, SendState.DRAFT) }
                drafts.putBack(dao, sends)
                sends
            } ?: return false
        drafts.gaveBack(given.first().chatKey, given.first().body.orEmpty())
        given.forEach { send -> records.send(send.id)?.let { rows.drop(it) } }
        return true
    }
}

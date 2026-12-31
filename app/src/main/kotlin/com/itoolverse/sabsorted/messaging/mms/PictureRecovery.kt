// What a start does with picture messages that an ended process left. Nothing here hands anything to Android.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.PictureOutboxRow
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.SendRecords
import com.itoolverse.sabsorted.messaging.send.follow

private val SENT = listOf(SendState.SENT, SendState.DELIVERED)

internal class PictureRecovery(
    private val records: SendRecords,
    private val rows: PictureRows,
    private val store: PictureSendStore,
    private val files: SendFiles,
    /** Gives the message of a send in UNDO_WAIT back to the box. */
    private val giveBack: suspend (SendRow) -> Boolean,
) {
    /** Under the send lock. [waiting] are the sends whose undo time this process is counting. */
    suspend fun run(waiting: Set<Long>) {
        val sends = records.read { it.pictureSends() } ?: return
        sends.forEach { send ->
            when (send.state) {
                SendState.DRAFT -> rows.drop(send)
                SendState.UNDO_WAIT -> if (send.id !in waiting) notSent(send)
                SendState.FAILED, SendState.UNKNOWN -> settle(send)
                SendState.SENT, SendState.DELIVERED -> rows.deleteFiles(send)
                SendState.SENDING -> Unit
            }
        }
        settleOutbox()
        clearFiles()
    }

    private suspend fun notSent(send: SendRow) {
        // With no row and nothing to write one from, the draft is where the message can still be seen.
        val isLost = !rows.ensure(send) && send.providerId == null && rows.message(send) == null
        if (isLost && giveBack(send)) return
        records.change { dao ->
            dao.move(send.id, SendState.UNDO_WAIT, SendState.FAILED)
            dao.follow(send.operationId)
        }
    }

    private suspend fun settle(send: SendRow) {
        when {
            // A row that could not be written before.
            send.providerId == null -> {
                rows.ensure(send)
            }

            rows.isGone(send) -> {
                rows.forget(send)
            }
        }
    }

    /** A row in the outbox looks as if it is being sent: only a send in SENDING may have one. */
    private suspend fun settleOutbox() {
        val outbox = (store.outboxRows() as? StoreAnswer.Rows)?.value.orEmpty()
        outbox.forEach { settle(it) }
    }

    private suspend fun settle(row: PictureOutboxRow) {
        val states =
            records.read { dao ->
                dao.pictureSends().filter { it.transactionId == row.transactionId }.map { it.state }
            }
        if (states == null || SendState.SENDING in states) return
        val box = if (states.any { it in SENT }) MessageBox.SENT else MessageBox.FAILED
        store.setBox(row.id, row.transactionId, box)
    }

    /** Removes the files that no draft and no send needs; none when that cannot be told. */
    private suspend fun clearFiles() {
        // In this order: a file is in the making, or named in user.db, from before it is there.
        val names = files.names()
        val making = files.inMaking()
        val needed =
            records.change { dao ->
                val drafts = dao.draftFiles().flatMap(::attachmentsOf).map { it.file }
                val sends = dao.pictureSends().filterNot { it.state in SENT }.flatMap(::filesOf)
                (drafts + sends).toSet()
            } ?: return
        names.filterNot { it in needed || it in making }.forEach { files.delete(it) }
    }
}

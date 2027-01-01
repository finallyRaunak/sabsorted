// The row and the files each picture message being sent has.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.OutgoingPicture
import com.itoolverse.sabsorted.data.store.PictureRow
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.mms.pdu.readSendRequest
import com.itoolverse.sabsorted.messaging.send.PictureBoxes
import com.itoolverse.sabsorted.messaging.send.SendRecords

private const val MILLIS_IN_SECOND = 1_000L

/** Every file [send] names. */
internal fun filesOf(send: SendRow) = listOfNotNull(send.pduFile) + attachmentsOf(send.attachmentFiles).map { it.file }

/** A row is written from the encoded message, so that it says what was or will be sent and nothing else. */
@Suppress("TooManyFunctions") // Each is one act on the row or the files of a send, or one step of one.
class PictureRows(
    private val store: PictureSendStore,
    databases: DatabaseAccess,
    private val files: SendFiles,
) : PictureBoxes {
    private val records = SendRecords(databases)

    /** Null when the encoded message is gone or cannot be read. */
    internal fun message(send: SendRow): OutgoingPicture? {
        val bytes = send.pduFile?.let(files::read)
        val read = bytes?.let(::readSendRequest)
        val transactionId = send.transactionId
        if (read == null || transactionId == null) return null
        val seconds = send.messageDateMs / MILLIS_IN_SECOND
        return OutgoingPicture(transactionId, read.to, fetchedParts(read.parts), seconds, send.simSubId)
    }

    /**
     * Sees that [send] has one row with all of the message, and records its id. A row that was left half written
     * is found by the transaction id and written again. False when that could not be done.
     *
     * A damaged row of a sent message goes only after the new one is whole, shown and recorded: it is what the
     * chat shows until then. That of another goes first, so that nothing that failed shows twice.
     */
    @Suppress("ReturnCount") // It stops where the store gives no answer or refuses.
    internal suspend fun ensure(send: SendRow): Boolean {
        val message = message(send) ?: return false
        val found = (store.rows(message.transactionId) as? StoreAnswer.Rows)?.value ?: return false
        val whole = found.firstOrNull { isKept(it, message) }
        val damaged = found.filter { it != whole }
        val isSent = send.state == SendState.SENT || send.state == SendState.DELIVERED
        if (!isSent && !removeFirst(send, damaged, message.transactionId)) return false
        val id = whole?.id ?: write(message) ?: return false
        val box = if (isSent) MessageBox.SENT else MessageBox.FAILED
        val isShown =
            (whole != null && whole.box != MessageBox.DRAFT) || store.setBox(id, message.transactionId, box)
        val isRecorded = isShown && records.change { it.setRow(send.id, id) } == 1
        return isRecorded && (!isSent || remove(damaged, message.transactionId))
    }

    private suspend fun removeFirst(
        send: SendRow,
        damaged: List<PictureRow>,
        transactionId: String,
    ): Boolean {
        // Forgotten before it goes: a row that is named and not there is taken as deleted by the person.
        if (damaged.any { it.id == send.providerId } && records.change { it.clearRow(send.id) } != 1) return false
        // One that cannot be removed is not joined by another.
        return remove(damaged, transactionId)
    }

    private fun remove(
        rows: List<PictureRow>,
        transactionId: String,
    ) = rows.map { store.delete(it.id, transactionId) }.all { it }

    // A row that was shown once was whole then, and one that cannot be read just now is left as it is.
    private fun isKept(
        row: PictureRow,
        message: OutgoingPicture,
    ) = store.isWhole(row.id, message) ?: (row.box != MessageBox.DRAFT)

    private fun write(message: OutgoingPicture): Long? {
        val id = store.insertDraft(message)
        return id.takeIf { it > 0 && store.fill(it, message) && store.isWhole(it, message) == true }
    }

    /**
     * Deletes the row of a send whose message went back to the box, then the send and its encoded message. All
     * are kept while the row is not seen to be gone. The attached files are the draft's again.
     */
    internal suspend fun drop(send: SendRow) {
        val transactionId = send.transactionId.orEmpty()
        val found = (store.rows(transactionId) as? StoreAnswer.Rows)?.value ?: return
        if (!found.map { store.delete(it.id, transactionId) }.all { it }) return
        if (remove(send)) send.pduFile?.let(files::delete)
    }

    /** For a message that was deleted: nothing of the send is kept. */
    internal suspend fun forget(send: SendRow) {
        if (remove(send)) deleteFiles(send)
    }

    /** True when it is seen that no row of [send] is in the store. */
    internal fun isGone(send: SendRow): Boolean {
        val found = store.rows(send.transactionId.orEmpty()) as? StoreAnswer.Rows
        return found?.value?.isEmpty() == true
    }

    internal fun deleteFiles(send: SendRow) = filesOf(send).forEach { files.delete(it) }

    private suspend fun remove(send: SendRow) =
        records.change { dao ->
            dao.deleteAllParts(send.id)
            dao.deleteSend(send.id)
            dao.deleteOperationWithoutSends(send.operationId)
        } != null

    override suspend fun isInItsBox(send: SendRow): Boolean =
        when (send.state) {
            SendState.SENT, SendState.DELIVERED -> finishSent(send)
            SendState.FAILED, SendState.UNKNOWN -> moveRow(send, MessageBox.FAILED)
            else -> true
        }

    private fun moveRow(
        send: SendRow,
        box: MessageBox,
    ): Boolean {
        val id = send.providerId
        val transactionId = send.transactionId
        if (id == null || transactionId == null || store.setBox(id, transactionId, box)) return true
        // A row that no longer holds the message has no box to be in.
        val found = store.rows(transactionId) as? StoreAnswer.Rows
        return found?.value?.none { it.id == id } == true
    }

    /**
     * A sent message is never tried again, so its files can go: but only once a whole row in the sent box is
     * recorded, which is looked for, or written, first. False while that could not be done.
     */
    private suspend fun finishSent(send: SendRow): Boolean {
        // The encoded message goes first of the files: without it they have been let go before.
        val isReleased = send.pduFile?.let(files::has) != true
        // A recorded row that is not there was deleted by the person: one that we remove is forgotten first.
        val isDeleted = send.providerId != null && isGone(send)
        val isDone = isDeleted || if (isReleased) moveRow(send, MessageBox.SENT) else ensure(send) && isShownSent(send)
        if (isDone || isReleased) {
            deleteFiles(send)
        } else {
            // The row there is says where the message is, even if it cannot be made whole now.
            moveRow(send, MessageBox.SENT)
        }
        return isDone
    }

    private suspend fun isShownSent(before: SendRow): Boolean {
        val send = records.send(before.id)
        val message = send?.let(::message)
        val id = send?.providerId
        if (message == null || id == null) return false
        return store.setBox(id, message.transactionId, MessageBox.SENT) && store.isWhole(id, message) == true
    }
}

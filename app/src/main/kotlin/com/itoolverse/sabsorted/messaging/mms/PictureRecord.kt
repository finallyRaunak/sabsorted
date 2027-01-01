// The records a picture message is saved as, before anything of it is in the store.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.OutgoingPicture
import com.itoolverse.sabsorted.data.store.PartRow
import com.itoolverse.sabsorted.data.store.storedParts
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendRow
import kotlin.random.Random

internal fun newId() = Random.nextLong(1, Long.MAX_VALUE)

/** The operation of [send] and the send itself. Call inside one transaction. */
internal suspend fun SendDao.create(
    send: SendRow,
    owner: String,
) {
    insertOperation(
        OperationRow(
            id = send.operationId,
            type = OperationType.SEND,
            state = OperationState.WAITING,
            owner = owner,
            createdAt = send.messageDateMs,
            updatedAt = send.messageDateMs,
        ),
    )
    insertSend(send)
}

// The message as the store will give it back.
internal fun asStored(
    message: OutgoingPicture,
    dateMs: Long,
): StoredMessage {
    val rows = message.parts.mapIndexed { index, part -> PartRow(index.toLong(), null, part.contentType, part.text) }
    val stored = storedParts(rows) { message.parts[it.toInt()].data.inputStream() }
    return StoredMessage(
        ref = MessageRef(MessageKind.MMS, 0),
        box = MessageBox.FAILED,
        parties = message.recipients.map { Party(PartyRole.TO, it) },
        body = message.parts.filter { it.contentType == "text/plain" }.joinToString("") { it.text.orEmpty() },
        dateMs = dateMs,
        dateSentMs = null,
        isRead = true,
        subId = message.subId,
        threadId = null,
        parts = stored,
    )
}

internal fun SendRow.printed(message: StoredMessage): SendRow {
    val prints = printsOf(message, OwnNumbers())
    return SendRow(
        id,
        operationId,
        chatKey,
        recipient,
        kind,
        providerId,
        prints.fingerprint,
        prints.exact,
        body,
        attachmentFiles,
        transactionId,
        messageDateMs,
        simSlot,
        simSubId,
        state,
        attempt,
        partCount,
        undoUntil,
        handedAt,
        handedElapsed,
        bootCount,
        pduFile,
    )
}

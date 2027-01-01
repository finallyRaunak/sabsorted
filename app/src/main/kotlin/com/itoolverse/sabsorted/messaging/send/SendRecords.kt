package com.itoolverse.sabsorted.messaging.send

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import kotlin.random.Random

/**
 * user.db as sending uses it. Both functions answer null when it cannot be opened, read or written, and then
 * nothing of [change] is kept.
 */
internal class SendRecords(
    private val databases: DatabaseAccess,
) {
    suspend fun <T : Any> read(work: suspend (SendDao) -> T?): T? = orNull { databases.user { work(it.sends()) } }

    /** One transaction. */
    suspend fun <T : Any> change(work: suspend (SendDao) -> T?): T? =
        orNull { databases.user { db -> db.withWriteTransaction { work(db.sends()) } } }

    suspend fun send(id: Long): SendRow? = read { it.send(id) }

    suspend fun move(
        id: Long,
        from: SendState,
        to: SendState,
    ): Boolean = change { it.move(id, from, to) } == 1

    /** Every send of [operationId] that still waits becomes "Not sent". False when that was not written. */
    suspend fun failWaiting(operationId: Long): Boolean =
        change { dao ->
            dao.sendsOf(operationId).forEach { dao.move(it.id, SendState.UNDO_WAIT, SendState.FAILED) }
            dao.follow(operationId)
        } != null
}

/** The state of an operation from those of its sends, one for each person. [at] null keeps its last change. */
internal suspend fun SendDao.follow(
    operationId: Long,
    at: Long? = null,
) {
    val states = sendsOf(operationId).map { it.state }
    val operation = operation(operationId)
    if (operation == null || states.isEmpty()) return
    val state =
        when {
            SendState.SENDING in states -> OperationState.RUNNING
            SendState.UNDO_WAIT in states -> OperationState.WAITING
            SendState.FAILED in states || SendState.UNKNOWN in states -> OperationState.FAILED
            else -> OperationState.DONE
        }
    if (operation.state != state) setOperationState(operationId, state, at ?: operation.updatedAt)
}

/** The parts of one send, attempt by attempt, oldest first. [this] is in that order. */
internal fun List<SendPartRow>.attempts(): List<List<PartResult>> =
    groupBy { it.attempt }.values.map { attempt -> attempt.map { it.result() } }

internal fun SendPartRow.result() = PartResult(sentResult, sentError, deliveryResult)

/** A message about to be saved: one SMS to each of [recipients]. */
internal class Outgoing(
    val chatKey: String,
    val recipients: List<String>,
    val body: String,
    val subId: Int?,
    val simSlot: Int?,
    val dateMs: Long,
) {
    override fun toString() = "Outgoing(content hidden)"
}

/** Ids are random, so that a rebuilt user.db never gives one that an old result request still names. */
private fun newId() = Random.nextLong(1, Long.MAX_VALUE)

/** The operation of [outgoing] and its sends, all waiting. Call inside one transaction. */
internal suspend fun SendDao.create(
    outgoing: Outgoing,
    owner: String,
    operationId: Long = newId(),
): List<SendRow> {
    insertOperation(
        OperationRow(
            id = operationId,
            type = OperationType.SEND,
            state = OperationState.WAITING,
            owner = owner,
            createdAt = outgoing.dateMs,
            updatedAt = outgoing.dateMs,
        ),
    )
    return outgoing.recipients.map { recipient ->
        val prints = printsOf(asStored(recipient, outgoing), OwnNumbers())
        SendRow(
            id = newId(),
            operationId = operationId,
            chatKey = outgoing.chatKey,
            recipient = recipient,
            kind = MessageKind.SMS,
            fingerprint = prints.fingerprint,
            exactPrint = prints.exact,
            body = outgoing.body,
            messageDateMs = outgoing.dateMs,
            simSlot = outgoing.simSlot,
            simSubId = outgoing.subId,
            state = SendState.UNDO_WAIT,
        ).also { insertSend(it) }
    }
}

/** The exact print of this message to [recipient], as its send holds it. It holds no SIM. */
internal fun Outgoing.exactPrintFor(recipient: String) = printsOf(asStored(recipient, this), OwnNumbers()).exact

// The row as the store will give it back; an SMS print holds no id and no box.
private fun asStored(
    recipient: String,
    outgoing: Outgoing,
) = StoredMessage(
    ref = MessageRef(MessageKind.SMS, 0),
    box = MessageBox.FAILED,
    parties = listOf(Party(PartyRole.TO, recipient)),
    body = outgoing.body,
    dateMs = outgoing.dateMs,
    dateSentMs = null,
    isRead = true,
    subId = outgoing.subId,
    threadId = null,
)

internal fun SendRow.sms() = OutgoingSms(recipient, body.orEmpty(), messageDateMs, simSubId)

internal fun smsRef(id: Long) = MessageRef(MessageKind.SMS, id)

// A message the file says was not sent gets the record that says so, as one of this phone's own would have
// (DATA-31). Nothing is sent: a record in these states waits for the person.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import kotlin.random.Random

/** Doing it twice adds nothing. */
internal suspend fun markUnsent(
    pairing: Pairing,
    phone: RestorePhone,
    data: RestoreData,
) {
    var after = 0
    while (true) {
        val marked = pairing.unsentAfter(after) ?: return
        after = marked.n
        val message =
            phone.store
                .read(listOf(marked.ref))
                .orSilent()
                .singleOrNull()
                ?.takeIf { it.box == MessageBox.FAILED }
                ?: continue
        record(message, marked.state, phone, data)
    }
}

private suspend fun record(
    message: StoredMessage,
    state: FileSendState,
    phone: RestorePhone,
    data: RestoreData,
) {
    val ref = message.ref
    // The record of a picture message is dropped at a start unless it names the row's own transaction.
    val trId = if (ref.kind == MessageKind.MMS) phone.adding.trIdOf(ref.id) ?: return else null
    val row = data.databases.requireDerived { it.dao().rowsAt(ref.kind, listOf(ref.id)) }.singleOrNull() ?: return
    val prints = printsOf(message, phone.ownNumbers())
    val now = phone.clock.nowMs()
    data.databases.requireUser { user ->
        user.withWriteTransaction {
            if (user.sends().sendsNaming(ref.kind, ref.id, prints.exact).isNotEmpty()) return@withWriteTransaction
            val operation = Random.nextLong(1, Long.MAX_VALUE)
            user.sends().insertOperation(
                OperationRow(operation, OperationType.SEND, OperationState.FAILED, null, message.dateMs, now),
            )
            user.sends().insertSend(
                SendRow(
                    id = Random.nextLong(1, Long.MAX_VALUE),
                    operationId = operation,
                    chatKey = row.chatKey,
                    recipient =
                        message.parties
                            .firstOrNull()
                            ?.address
                            .orEmpty(),
                    kind = ref.kind,
                    providerId = ref.id,
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    body = message.body.takeIf { ref.kind == MessageKind.SMS },
                    transactionId = trId,
                    messageDateMs = message.dateMs,
                    simSlot = null,
                    simSubId = null,
                    state = if (state == FileSendState.FAILED) SendState.FAILED else SendState.UNKNOWN,
                ),
            )
        }
    }
}

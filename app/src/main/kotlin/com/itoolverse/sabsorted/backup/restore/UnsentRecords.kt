// A message the file says was not sent gets the record that says so, as one of this phone's own would have
// (DATA-31). Only one this restore added, and in the hold that adds it. Nothing is sent: such a record waits
// for the person.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

/** One that was just added. [transactionId] is the row's own, of a picture message. */
internal class Added(
    val message: StoredMessage,
    val sendState: FileSendState?,
    val transactionId: String? = null,
)

internal class UnsentRecords(
    private val databases: DatabaseAccess,
    private val formatter: NumberFormatter,
    private val clock: PhoneClock,
    private val own: OwnNumbers,
) {
    private fun isUnsent(added: Added) = added.sendState != null && added.message.box == MessageBox.FAILED

    /**
     * For the hold that adds them, which must not throw once a message is in: its messages would go without their
     * rows. One without a record shows as "Not sure if sent".
     */
    suspend fun write(added: List<Added>) {
        val unsent = added.filter(::isUnsent)
        if (unsent.isEmpty()) return
        try {
            databases.user { user -> user.withWriteTransaction { unsent.forEach { insert(user, it) } } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught", "SwallowedException") unwritten: Exception,
        ) {
            // Nothing to keep of it: its message may name content.
        }
    }

    private suspend fun insert(
        user: com.itoolverse.sabsorted.data.user.UserDatabase,
        added: Added,
    ) {
        val message = added.message
        val prints = printsOf(message, own)
        val named = user.sends().sendsNaming(message.ref.kind, message.ref.id, prints.exact)
        if (named.any { it.exactPrint == prints.exact }) return
        val operation = Random.nextLong(1, Long.MAX_VALUE)
        user.sends().insertOperation(
            OperationRow(operation, OperationType.SEND, OperationState.FAILED, null, message.dateMs, clock.nowMs()),
        )
        user.sends().insertSend(
            SendRow(
                id = Random.nextLong(1, Long.MAX_VALUE),
                operationId = operation,
                chatKey = KeyMaker(formatter, own).chatKey(message, null),
                recipient =
                    message.parties
                        .firstOrNull()
                        ?.address
                        .orEmpty(),
                kind = message.ref.kind,
                providerId = message.ref.id,
                fingerprint = prints.fingerprint,
                exactPrint = prints.exact,
                body = message.body.takeIf { message.ref.kind == MessageKind.SMS },
                transactionId = added.transactionId,
                messageDateMs = message.dateMs,
                simSlot = null,
                simSubId = null,
                state = if (added.sendState == FileSendState.FAILED) SendState.FAILED else SendState.UNKNOWN,
            ),
        )
    }

    /** After the hold: the chat is the one the message's row has. */
    suspend fun followRows(added: List<Added>) {
        added.filter(::isUnsent).forEach { one ->
            val ref = one.message.ref
            val row =
                databases.requireDerived { it.dao().rowsAt(ref.kind, listOf(ref.id)) }.singleOrNull() ?: return@forEach
            val exact = printsOf(one.message, own).exact
            databases.requireUser { it.restores().setSendChat(ref.kind, ref.id, exact, row.chatKey) }
        }
    }
}

// Ends the sends of a message that is to be removed for good, so that nothing writes it again or offers another
// try.

package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState

/** What became of the sends of a message. */
enum class Forgotten {
    /** It had none. */
    NONE,

    /** They are gone, with their parts, operation and files. */
    FORGOTTEN,

    /** One is with Android now, and nothing was changed. Ask again once it has its result. */
    SENDING,

    /** What is stored could not be read or written, and nothing was changed. */
    FAILED,
}

/** Used under the send lock. */
internal class Forgetting(
    private val records: SendRecords,
    private val messages: MessageStore,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val deleteFiles: (SendRow) -> Unit,
) {
    @Suppress("ReturnCount") // Each early answer changes nothing.
    suspend fun run(
        ref: MessageRef,
        exactPrint: String,
    ): Forgotten {
        val named = records.read { it.sendsNaming(ref.kind, ref.id, exactPrint) } ?: return Forgotten.FAILED
        val mine = ofMessage(named, ref, exactPrint) ?: return Forgotten.FAILED
        return when {
            mine.isEmpty() -> Forgotten.NONE
            mine.any { it.state == SendState.SENDING } -> Forgotten.SENDING
            else -> end(mine)
        }
    }

    // Those of [named] that are this message's. A picture message's send can hold another print than its row, as
    // when this phone is among the recipients: then the row is read, and it counts by date, with no row recorded
    // also by its people and words. Null when the row has to be read and cannot be.
    @Suppress("ReturnCount") // One for each way of not having to read the row.
    private suspend fun ofMessage(
        named: List<SendRow>,
        ref: MessageRef,
        exactPrint: String,
    ): List<SendRow>? {
        val (same, other) = named.partition { it.exactPrint == exactPrint }
        if (other.isEmpty()) return same
        val read = messages.read(listOf(ref)) as? StoreAnswer.Rows ?: return null
        val own = ownNumbers()
        val there = read.value.firstOrNull { isSent(it) && isExactPrintOf(exactPrint, it, own) }
        return same +
            other.filter {
                it.messageDateMs == there?.dateMs && (it.providerId != null || isSame(it, there, own))
            }
    }

    // Two picture messages can share a second, so a send that names no row, and is then the only copy of its
    // message, has to be to the same people with the same words.
    private fun isSame(
        send: SendRow,
        message: StoredMessage,
        own: OwnNumbers,
    ): Boolean {
        val to = message.parties.filter { it.role != PartyRole.FROM }.map { it.address }
        val words = message.parts.filter { it.contentType == "text/plain" }.joinToString("") { it.text.orEmpty() }
        return others(send.recipient.split('\n'), own) == others(to, own) && send.body.orEmpty() == words
    }

    private fun others(
        addresses: List<String>,
        own: OwnNumbers,
    ) = addresses.filterNot(own::isOwn).toSet()

    private fun isSent(message: StoredMessage) = !message.box.isIncoming

    private suspend fun end(sends: List<SendRow>): Forgotten {
        records.change { dao ->
            sends.forEach { send ->
                dao.deleteAllParts(send.id)
                dao.deleteSend(send.id)
                dao.deleteOperationWithoutSends(send.operationId)
                dao.follow(send.operationId)
            }
        } ?: return Forgotten.FAILED
        // The files of one that is back in the draft are the draft's.
        sends.filter { it.state != SendState.DRAFT }.forEach(deleteFiles)
        return Forgotten.FORGOTTEN
    }
}

// Which rows of the store are the SMS that were just inserted. A store may give an id to another message, say
// nothing of an insert it did, or keep a message in another form than it was given. Taking a row for ours that is
// not loses a message, so it takes two of sender, time and text, and such a row gets nothing that hides it.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.MOST_ADDED

private const val SECOND = 1_000L
private const val AGREEING = 2

/** A text without what stores are known to change: line ends, and white space at its two ends. */
private fun even(text: String) = text.replace("\r\n", "\n").replace('\r', '\n').trim()

private fun StoredMessage.with(
    parties: List<Party>,
    body: String,
) = StoredMessage(ref, box, parties, body, dateMs, dateSentMs, isRead, subId, threadId, subject, parts, notice)

/** An SMS with its text evened, so that two forms of it can be compared. A picture message as it is. */
internal fun StoredMessage.evened(): StoredMessage =
    if (ref.kind == MessageKind.SMS) with(parties, even(body)) else this

private class RowMatch(
    private val own: OwnNumbers,
    formatter: NumberFormatter,
) {
    private val keys = KeyMaker(formatter, own)

    // Sender, direction, date and text, by the exact print. An empty address is as good as none.
    fun isSame(
        found: StoredMessage,
        meant: StoredMessage,
    ) = found.box == meant.box && printsOf(found.bare(), own).exact == printsOf(meant.bare(), own).exact

    private fun StoredMessage.bare() = with(parties.filter { it.address.isNotEmpty() }, body)

    /** Ours as a store may have changed it: going the same way, and two of sender, time and text agree. */
    fun isChanged(
        found: StoredMessage,
        meant: StoredMessage,
    ): Boolean {
        if (found.box != meant.box) return false
        val agreeing =
            listOf(
                senderOf(found) == senderOf(meant),
                Math.floorDiv(found.dateMs, SECOND) == Math.floorDiv(meant.dateMs, SECOND),
                even(found.body) == even(meant.body),
            )
        return agreeing.count { it } >= AGREEING
    }

    private fun senderOf(message: StoredMessage) = keys.senderKey(message.parties.firstOrNull()?.address, null)?.value
}

/** What one hold's inserts left in the store. */
internal class WrittenRows(
    private val store: MessageStore,
    own: OwnNumbers,
    formatter: NumberFormatter,
) {
    private val match = RowMatch(own, formatter)

    /** By the id of the row that holds each. */
    val ids = LinkedHashMap<Long, FileMessage>()
    val rows = HashMap<Long, StoredMessage>()

    /** Those with no row that is theirs. */
    val notTaken = mutableListOf<FileMessage>()

    /** The records whose row holds them in another form than meant. */
    val changed = HashSet<Int>()

    // Said to be written, and not under the id that was said.
    private val displaced = HashSet<Int>()

    fun inserted(
        id: Long,
        message: FileMessage,
    ) {
        // An id said twice is the later one's; the earlier one is looked for.
        if (id > 0) ids.put(id, message)?.let(::displace) else notTaken += message
    }

    private fun displace(message: FileMessage) {
        displaced += message.n
        notTaken += message
    }

    /** Looks at the row under each returned id. False where the store does not say. */
    suspend fun readReturned(): Boolean {
        val refs = ids.keys.map { MessageRef(MessageKind.SMS, it) }
        val answer = if (refs.isEmpty()) StoreAnswer.Rows(emptyList()) else store.read(refs)
        if (answer !is StoreAnswer.Rows) return false
        answer.value.forEach { rows[it.ref.id] = it }
        val each = ids.entries.iterator()
        while (each.hasNext()) {
            val (id, message) = each.next()
            val row = rows[id]
            when {
                row != null && match.isSame(row, message.message) -> {
                    Unit
                }

                row != null && match.isChanged(row, message.message) -> {
                    changed += message.n
                }

                else -> {
                    each.remove()
                    displace(message)
                }
            }
        }
        return true
    }

    /**
     * Looks for those left among all rows above [mark], a page at a time, as others may have come in between. An
     * equal row comes first. A changed one is taken only for a message the store said it wrote: one it refused
     * has no row, and a look-alike is another message. False where the store does not say.
     */
    @Suppress("ReturnCount") // No answer at either question.
    suspend fun findAbove(mark: Long): Boolean {
        // Fixed here, so that messages which go on arriving do not keep the look going.
        val top = (store.highestIds() as? StoreAnswer.Rows)?.value?.sms ?: return false
        var after = mark
        val alike = mutableListOf<StoredMessage>()
        while (notTaken.isNotEmpty() && after < top) {
            val stubs = store.stubs(MessageKind.SMS, after, MOST_ADDED * 2) as? StoreAnswer.Rows ?: return false
            // An empty page is the end of the table.
            after = stubs.value
                .lastOrNull()
                ?.ref
                ?.id ?: top
            val refs = stubs.value.map { it.ref }.filter { it.id <= top && it.id !in ids }
            val page = if (refs.isEmpty()) StoreAnswer.Rows(emptyList()) else store.read(refs)
            if (page !is StoreAnswer.Rows) return false
            page.value.sortedBy { it.ref.id }.forEach { row ->
                val message = notTaken.firstOrNull { match.isSame(row, it.message) }
                if (message != null) {
                    take(row, message)
                } else if (changedFor(row) != null) {
                    alike += row
                }
            }
        }
        alike.forEach { row ->
            changedFor(row)?.let {
                take(row, it)
                changed += it.n
            }
        }
        return true
    }

    private fun changedFor(row: StoredMessage) =
        notTaken.firstOrNull { it.n in displaced && match.isChanged(row, it.message) }

    private fun take(
        row: StoredMessage,
        message: FileMessage,
    ) {
        ids[row.ref.id] = message
        rows[row.ref.id] = row
        notTaken.remove(message)
    }
}

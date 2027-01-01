// Messages that a restore or an import put into Android's store by [MessageWriter.addLocked]: old ones, which
// are to ring for nothing and to take no chat out of the archive, and their rows while they are not sorted.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.contentPrintsOf
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.search.searchText
import com.itoolverse.sabsorted.parser.Category

/** Many times what one hold adds, which is all that a run of sync beside it can have read. */
private const val MOST_REMEMBERED = 2_000

/**
 * Those added by this process, by id and exact print. Lost with it: a sync that then finds one without its row
 * takes it for an arrival.
 */
internal class AddedMessages {
    private val prints =
        object : LinkedHashMap<MessageRef, String>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MessageRef, String>?) =
                size > MOST_REMEMBERED
        }

    /**
     * Set around a hold that adds: while it is, a message just read from the store may be one that is not noted
     * yet. Cleared only after [note], so that such a reader sees one of the two.
     */
    @Volatile
    var isBeingAdded = false

    @Synchronized
    fun note(
        messages: List<StoredMessage>,
        own: OwnNumbers,
    ) = messages.forEach { prints[it.ref] = printsOf(it, own).exact }

    /** Whether [message] is one of them, and not another at the same id. */
    @Synchronized
    fun has(
        message: StoredMessage,
        own: OwnNumbers,
    ): Boolean = prints[message.ref]?.let { isPrintOf(it, message, own) } == true
}

/**
 * A row's content for a message that nothing has sorted: no category, marked for sorting, but found by a search
 * for its words.
 */
internal fun unsorted(
    message: StoredMessage,
    own: OwnNumbers,
): SortedMessage {
    val prints = printsOf(message, own)
    val facts =
        SortedFacts(
            fingerprint = prints.fingerprint,
            exactPrint = prints.exact,
            senderKind = null,
            messageType = null,
            senderCheck = null,
            brandId = null,
            ruleCategory = null,
            ruleReason = null,
            ruleWarnings = "",
            scamFinding = null,
            codeProtected = false,
            wordRuleIds = "",
            rulesSeq = 0,
            ruleVersion = 0,
            sortedAt = null,
            tags = "",
            contentPrints = contentPrintsOf(message, own),
        )
    val from = message.parties.joinToString(" ") { it.address }
    val search = SearchRow(0, searchText(textOf(message)), searchText(from), "")
    return SortedMessage(facts, emptyList(), search)
}

// The page was read before the lock was taken. Where a row or a note says that an id may hold another
// message by now, or the message another state, the store is asked: nothing stale is written over newer, or
// takes a note away. It is asked without the lock, so that nobody waits for a slow store there.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

/** Turns at the store for one write. A page that is still doubted after them is left for another time. */
private const val MOST_READS = 5

/** What one hold of the lock came to: a result, the messages to sort again, or those to read first. */
internal class Attempt(
    val result: WriteResult? = null,
    val again: List<StoredMessage> = emptyList(),
    val doubts: Map<MessageRef, Evidence> = emptyMap(),
)

/** What made a message doubted: its row and its note as they were then, null where there was none. */
internal data class Evidence(
    val rowPrint: String?,
    val box: MessageBox?,
    val isRead: Boolean?,
    val threadId: Long?,
    val notePrint: String?,
    /** There was a row when the page was sorted, and there is none now. */
    val isRowGone: Boolean,
) {
    override fun toString() = "Evidence(content hidden)"
}

/**
 * The doubted messages of one write that were read again. Such a reading is newer than the evidence it was
 * made for, so the same evidence does not doubt that message once more.
 */
internal class Rereads {
    private val settled = mutableMapOf<MessageRef, Evidence>()
    private var reads = 0

    // A row that went is never settled: the message is to be sorted again, with its words and values.
    fun isSettled(
        ref: MessageRef,
        evidence: Evidence,
    ) = !evidence.isRowGone && settled[ref] == evidence

    /**
     * Without the lock: asks the store about the doubted messages. Null when it still holds each as it was
     * sorted, and what was sorted goes to the lock again.
     */
    suspend fun read(
        store: MessageStore,
        own: OwnNumbers,
        told: List<Told>,
        doubts: Map<MessageRef, Evidence>,
    ): Attempt? {
        if (reads++ == MOST_READS) return Attempt(WriteResult.FAILED)
        return when (val answer = store.read(doubts.keys)) {
            StoreAnswer.NoAccess -> {
                Attempt(WriteResult.NO_ACCESS)
            }

            StoreAnswer.Failed -> {
                Attempt(WriteResult.FAILED)
            }

            is StoreAnswer.Rows -> {
                settled += doubts
                val stored = answer.value.associateBy { it.ref }
                val stale =
                    told
                        .filter { one ->
                            val doubt = doubts[one.message.ref]
                            doubt != null && isStale(one, stored[one.message.ref], doubt, own)
                        }.mapTo(mutableSetOf()) { it.message.ref }
                val again = told.mapNotNull { if (it.message.ref in stale) stored[it.message.ref] else it.message }
                Attempt(again = again).takeIf { stale.isNotEmpty() }
            }
        }
    }

    // Gone or another message now, or read, moved or given another thread since; also one whose row went.
    private fun isStale(
        one: Told,
        fresh: StoredMessage?,
        doubt: Evidence,
        own: OwnNumbers,
    ): Boolean =
        fresh == null ||
            !isExactPrintOf(one.exactPrint, fresh, own) ||
            fresh.box != one.message.box ||
            fresh.isRead != one.message.isRead ||
            fresh.threadId != one.message.threadId ||
            doubt.isRowGone
}

internal class PageCheck(
    /** The rows when the page was sorted, and now. */
    private val before: Map<MessageRef, MessageRow>,
    private val now: Map<MessageRef, MessageRow>,
) {
    /** The doubted messages that are to be read before anything is written. */
    fun doubts(
        told: List<Told>,
        notes: Map<MessageRef, MessageDecisionRow>,
        rereads: Rereads,
    ): Map<MessageRef, Evidence> =
        told
            .filter { isDoubted(it, notes[it.message.ref]) }
            .associate { it.message.ref to evidenceOf(it.message.ref, notes[it.message.ref]) }
            .filterNot { (ref, evidence) -> rereads.isSettled(ref, evidence) }

    private fun evidenceOf(
        ref: MessageRef,
        note: MessageDecisionRow?,
    ): Evidence {
        val row = now[ref]
        val isRowGone = before[ref] != null && row == null
        return Evidence(row?.exactPrint, row?.box, row?.isRead, row?.threadId, note?.exactPrint, isRowGone)
    }

    private fun isDoubted(
        one: Told,
        note: MessageDecisionRow?,
    ): Boolean {
        val ref = one.message.ref
        val row = now[ref]
        return before[ref]?.exactPrint != row?.exactPrint ||
            (row != null && (row.exactPrint != one.exactPrint || differs(row, one.message))) ||
            (note != null && note.exactPrint != one.exactPrint)
    }

    private fun differs(
        row: MessageRow,
        message: StoredMessage,
    ) = row.box != message.box ||
        row.isRead != message.isRead ||
        (message.threadId != null && row.threadId != message.threadId)
}

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a light pass finds in one window of ids. Reads only, outside the lock.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.hasUnreadPart
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.identity.isPartUnread
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

/** Ids only. */
internal class Findings(
    /** Seem gone, of another date or in another state: the store is asked again under the lock. */
    val doubted: List<MessageRef> = emptyList(),
    /** Are new: without a row that no import will give them, or other messages than their rows say. */
    val arrived: List<MessageRef> = emptyList(),
    /** Are to be written again: not sorted, or with a row or note of another print. */
    val again: List<MessageRef> = emptyList(),
    /** Of rows with another thread: what the store gave for the message, read whole and found to be theirs. */
    val threads: Map<MessageRef, Long> = emptyMap(),
)

internal class Looked(
    /** Not [PassEnd.CLEAN] when the window could not be read, and then there are no findings. */
    val end: PassEnd,
    /** The next window starts after this id. Null when the store did not say how far this one goes. */
    val upTo: Long?,
    val findings: Findings = Findings(),
)

private fun isOfOthers(
    row: MessageRow,
    partyMark: Long?,
) = partyMark != null && row.partyMark != null && row.partyMark != partyMark

// A note that does not agree with its row. One of another recipe cannot be compared (DATA-9).
private fun isStray(
    note: MessageDecisionRow?,
    print: String,
) = note != null && note.recipe == PRINT_RECIPE && note.exactPrint != print

// A thread the store does not tell leaves the one the row has.
private fun isThreadBehind(
    row: MessageRow,
    threadId: Long?,
) = threadId != null && row.threadId != threadId

private fun isHiddenOrNoted(
    row: MessageRow,
    note: MessageDecisionRow?,
) = row.placement != MessagePlace.INBOX || note?.holdsDecision == true

// Hidden rows and rows with a decision; another thread may be another message under the id and date; and a row
// made while a part was unread is to be written again once more of it can be read.
private fun isComparedWhole(
    row: MessageRow,
    stub: MessageStub,
    note: MessageDecisionRow?,
) = isThreadBehind(row, stub.threadId) || isHiddenOrNoted(row, note) || hasUnreadPart(row.contentPrints)

// A row that is to be written again, though it is of the message.
private fun isBehind(
    row: MessageRow,
    note: MessageDecisionRow?,
    message: StoredMessage,
    own: OwnNumbers,
) = !isExactPrintOf(row.exactPrint, message, own) || row.ruleCategory == null || isStray(note, row.exactPrint)

// Behind what can be read now. Of a message with an unread part only a row made while a part was unread is.
private fun isDue(
    row: MessageRow,
    note: MessageDecisionRow?,
    message: StoredMessage,
    own: OwnNumbers,
) = if (message.isPartUnread()) hasMore(row, message, own) else isBehind(row, note, message, own)

// More of it can be read than the row was made of, or it was never sorted.
private fun hasMore(
    row: MessageRow,
    message: StoredMessage,
    own: OwnNumbers,
) = hasUnreadPart(row.contentPrints) &&
    isPrintOf(row.exactPrint, message, own) &&
    (!isExactPrintOf(row.exactPrint, message, own) || row.ruleCategory == null)

/** Walks the store, the rows and the notes of one kind side by side, by id. */
internal class PassWindows(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val ownNumbers: suspend () -> OwnNumbers,
    /** Whether a picture message with this row is to be asked for its parties now. */
    private val isAsked: (MessageStub, MessageRow) -> Boolean,
) {
    /**
     * The picture messages of one page of rows after [after] that are from or to others than their rows say.
     * The rows are walked and not the store, so that an index not yet filled asks nothing. Messages that have
     * gone, and those without a row, are left to the pass.
     */
    suspend fun ofOthers(after: Long): Looked {
        val rows = databases.requireDerived { it.dao().rowsAfterId(MessageKind.MMS, after, PAGE) }
        val upTo = if (rows.size < PAGE) Long.MAX_VALUE else rows.last().providerId
        val byId = rows.associateBy { it.providerId }
        val answer = store.readParties(rows.map { MessageRef(MessageKind.MMS, it.providerId) })
        val moved =
            (answer as? StoreAnswer.Rows)
                ?.value
                .orEmpty()
                .filter { isOfOthers(checkNotNull(byId[it.ref.id]), partyMarkOf(it.parties)) }
                .map { it.ref }
        val whole = if (moved.isEmpty()) StoreAnswer.Rows(emptyList()) else store.read(moved)
        val failed = listOf(answer, whole).firstOrNull { it !is StoreAnswer.Rows }
        return if (failed != null || whole !is StoreAnswer.Rows) {
            Looked(endOf(failed ?: whole), upTo)
        } else {
            Looked(PassEnd.CLEAN, upTo, compared(whole.value, byId))
        }
    }

    private suspend fun compared(
        messages: List<StoredMessage>,
        rows: Map<Long, MessageRow>,
    ): Findings {
        if (messages.isEmpty()) return Findings()
        val ids = messages.map { it.ref.id }
        val notes = databases.requireUser { it.dao().notesAt(MessageKind.MMS, ids) }
        val window = Three(emptyMap(), rows, notes.associateBy { checkNotNull(it.providerId) })
        val doubted = mutableListOf<MessageRef>()
        val arrived = mutableListOf<MessageRef>()
        val again = mutableListOf<MessageRef>()
        val threads = compare(messages, window, doubted, arrived, again)
        return Findings(doubted, arrived, again, threads)
    }

    suspend fun next(
        kind: MessageKind,
        after: Long,
        reach: ImportReach,
    ): Looked {
        val answer = store.stubs(kind, after, PAGE)
        if (answer !is StoreAnswer.Rows) return Looked(endOf(answer), upTo = null)
        val rows = databases.requireDerived { it.dao().rowsAfterId(kind, after, PAGE) }
        val notes = databases.requireUser { it.dao().linkedNotes(kind, after, PAGE) }
        // As far as all three were read in full. Notes and rows that go on past a short answer are next.
        val lastStub =
            answer.value
                .lastOrNull()
                ?.ref
                ?.id
        val upTo =
            listOfNotNull(
                lastStub,
                rows.takeIf { it.size == PAGE }?.last()?.providerId,
                notes.takeIf { it.size == PAGE }?.last()?.providerId,
            ).minOrNull() ?: Long.MAX_VALUE
        val window =
            Three(
                answer.value.filter { it.ref.id <= upTo }.associateBy { it.ref.id },
                rows.filter { it.providerId <= upTo }.associateBy { it.providerId },
                notes.filter { checkNotNull(it.providerId) <= upTo }.associateBy { checkNotNull(it.providerId) },
            )
        val others = otherParties(window)
        return if (others is StoreAnswer.Rows) {
            look(kind, window, others.value, reach, upTo)
        } else {
            Looked(endOf(others), upTo)
        }
    }

    private class Three(
        val stubs: Map<Long, MessageStub>,
        val rows: Map<Long, MessageRow>,
        val notes: Map<Long, MessageDecisionRow>,
    )

    private suspend fun look(
        kind: MessageKind,
        window: Three,
        moved: Set<MessageRef>,
        reach: ImportReach,
        upTo: Long,
    ): Looked {
        val without = window.rows.keys + window.notes.keys - window.stubs.keys
        val doubted = without.mapTo(mutableListOf()) { MessageRef(kind, it) }
        val arrived = mutableListOf<MessageRef>()
        val again = mutableListOf<MessageRef>()
        val whole = mutableListOf<MessageRef>()
        window.stubs.forEach { (id, stub) ->
            val row = window.rows[id]
            when {
                row == null -> {
                    if (reach.leftBehind(stub)) arrived += stub.ref
                }

                isAnother(row, stub) -> {
                    doubted += stub.ref
                }

                stub.ref in moved || isComparedWhole(row, stub, window.notes[id]) -> {
                    whole += stub.ref
                }

                else -> {
                    if (row.box != stub.box || row.isRead != stub.isRead) doubted += stub.ref
                    if (row.ruleCategory == null) again += stub.ref
                }
            }
        }
        val threads = mutableMapOf<MessageRef, Long>()
        if (whole.isNotEmpty()) {
            val answer = store.read(whole)
            if (answer !is StoreAnswer.Rows) return Looked(endOf(answer), upTo)
            threads += compare(answer.value, window, doubted, arrived, again)
            val answered = answer.value.mapTo(mutableSetOf()) { it.ref }
            doubted += whole.filterNot { it in answered }
        }
        return Looked(PassEnd.CLEAN, upTo, Findings(doubted, arrived, again, threads))
    }

    // The messages from or to others than their rows say. Of a picture message that takes a query each, so only
    // those that [isAsked] names; one whose addresses cannot be read is left as it is.
    private suspend fun otherParties(window: Three): StoreAnswer<Set<MessageRef>> {
        val pictures = mutableListOf<MessageRef>()
        val moved = mutableSetOf<MessageRef>()
        window.stubs.forEach { (id, stub) ->
            val row = window.rows[id] ?: return@forEach
            if (stub.ref.kind == MessageKind.MMS) {
                if (isAsked(stub, row)) pictures += stub.ref
            } else if (isOfOthers(row, stub.partyMark)) {
                moved += stub.ref
            }
        }
        if (pictures.isEmpty()) return StoreAnswer.Rows(moved)
        return when (val answer = store.readParties(pictures)) {
            StoreAnswer.NoAccess -> {
                StoreAnswer.NoAccess
            }

            StoreAnswer.Failed -> {
                StoreAnswer.Failed
            }

            is StoreAnswer.Rows -> {
                answer.value.forEach {
                    if (isOfOthers(checkNotNull(window.rows[it.ref.id]), partyMarkOf(it.parties))) moved += it.ref
                }
                StoreAnswer.Rows(moved)
            }
        }
    }

    // Hidden rows, rows with a note and rows of another thread or other parties, by their whole content: another
    // app can change it and leave the date. Gives the threads to take over.
    private suspend fun compare(
        messages: List<StoredMessage>,
        window: Three,
        doubted: MutableList<MessageRef>,
        arrived: MutableList<MessageRef>,
        again: MutableList<MessageRef>,
    ): Map<MessageRef, Long> {
        val own = ownNumbers()
        val threads = mutableMapOf<MessageRef, Long>()
        messages.forEach { message ->
            val row = checkNotNull(window.rows[message.ref.id])
            val note = window.notes[message.ref.id]
            val isStateOld = row.box != message.box || row.isRead != message.isRead
            val isSame = isPrintOf(row.exactPrint, message, own)
            val isUnread = message.isPartUnread()
            val isOther = !isSame && !isUnread
            // Who it is from or to is read also when a part is not, and its keys follow.
            val isMoved = isOfOthers(row, partyMarkOf(message.parties))
            val thread = message.threadId?.takeIf { isSame && isThreadBehind(row, it) }
            if (thread != null) threads[message.ref] = thread
            if (isStateOld || thread != null) doubted += message.ref
            if (isOther) {
                arrived += message.ref
            } else if (isMoved || isDue(row, note, message, own)) {
                again += message.ref
            }
        }
        return threads
    }
}

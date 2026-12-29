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

/** Walks the store, the rows and the notes of one kind side by side, by id. */
internal class PassWindows(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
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
        return look(kind, window, reach, upTo)
    }

    private class Three(
        val stubs: Map<Long, MessageStub>,
        val rows: Map<Long, MessageRow>,
        val notes: Map<Long, MessageDecisionRow>,
    )

    private suspend fun look(
        kind: MessageKind,
        window: Three,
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

                // Another thread may be another message under the id and date, so it too is compared whole.
                isThreadBehind(row, stub.threadId) ||
                    row.placement != MessagePlace.INBOX ||
                    window.notes[id]?.holdsDecision == true -> {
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

    // Hidden rows, rows with a note and rows of another thread, by their whole content: another app can change
    // it and leave the date. Gives the threads to take over.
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
            val isOther = !isSame && !message.isPartUnread()
            val thread = message.threadId?.takeIf { isSame && isThreadBehind(row, it) }
            if (thread != null) threads[message.ref] = thread
            if (isStateOld || thread != null) doubted += message.ref
            if (isOther) {
                arrived += message.ref
            } else if (!message.isPartUnread()) {
                val isBehind = !isExactPrintOf(row.exactPrint, message, own) || row.ruleCategory == null
                if (isBehind || isStray(note, row.exactPrint)) again += message.ref
            }
        }
        return threads
    }
}

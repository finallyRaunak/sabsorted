// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a light pass finds in one window of ids. Reads only, outside the lock.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.printsOf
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
import com.itoolverse.sabsorted.data.user.UserDatabase

/** Ids only. */
internal class Findings(
    /** Seem gone, changed or in another state: the store is asked again under the lock. */
    val doubted: List<MessageRef>,
    /** Have no row, and no import will give them one. */
    val arrived: List<MessageRef>,
    /** Are to be written again: not sorted, or with a note of another message. */
    val again: List<MessageRef>,
)

internal sealed interface Looked {
    class Window(
        val findings: Findings,
        /** The next window starts after this id. */
        val upTo: Long,
    ) : Looked

    class Ended(
        val end: PassEnd,
    ) : Looked
}

/** A part whose bytes were not read. It says nothing about which message this is. */
internal fun StoredMessage.isPartUnread(): Boolean = parts.any { it.text == null && it.sha256 == null }

/** Walks the store, the rows and the notes of one kind side by side, by id. */
internal class PassWindows(
    private val store: MessageStore,
    private val user: UserDatabase,
    private val derived: DerivedDatabase,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    suspend fun next(
        kind: MessageKind,
        after: Long,
        reach: ImportReach,
    ): Looked {
        val answer = store.stubs(kind, after, PAGE)
        if (answer !is StoreAnswer.Rows) return Looked.Ended(endOf(answer))
        val rows = derived.dao().rowsAfterId(kind, after, PAGE)
        val notes = user.dao().linkedNotes(kind, after, PAGE)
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

                row.placement != MessagePlace.INBOX || id in window.notes -> {
                    whole += stub.ref
                }

                else -> {
                    if (row.box != stub.box || row.isRead != stub.isRead) doubted += stub.ref
                    if (row.ruleCategory == null) again += stub.ref
                }
            }
        }
        if (whole.isNotEmpty()) {
            val answer = store.read(whole)
            if (answer !is StoreAnswer.Rows) return Looked.Ended(endOf(answer))
            compare(answer.value, window, doubted, again)
            val answered = answer.value.mapTo(mutableSetOf()) { it.ref }
            doubted += whole.filterNot { it in answered }
        }
        return Looked.Window(Findings(doubted, arrived, again), upTo)
    }

    // A message of another date is another one. So is one that was sent and is received, and a draft that is
    // one no longer counts as newly written.
    private fun isAnother(
        row: MessageRow,
        stub: MessageStub,
    ) = row.dateMs != stub.dateMs ||
        row.box.isIncoming != stub.box.isIncoming ||
        (row.box == MessageBox.DRAFT && stub.box != MessageBox.DRAFT)

    // A note of another recipe cannot be compared (DATA-9).
    private fun isStray(
        note: MessageDecisionRow?,
        print: String,
    ) = note != null && note.recipe == PRINT_RECIPE && note.exactPrint != print

    // Hidden rows and rows with a note, by their whole content: another app can change it and leave the date.
    private suspend fun compare(
        messages: List<StoredMessage>,
        window: Three,
        doubted: MutableList<MessageRef>,
        again: MutableList<MessageRef>,
    ) {
        val own = ownNumbers()
        messages.forEach { message ->
            val row = checkNotNull(window.rows[message.ref.id])
            val note = window.notes[message.ref.id]
            val print = printsOf(message, own).exact
            val isStateOld = row.box != message.box || row.isRead != message.isRead
            val isOther = print != row.exactPrint && !message.isPartUnread()
            if (isStateOld || isOther) doubted += message.ref
            // Of a message that was read in full, and is the one its row is of.
            val isSure = !isOther && !message.isPartUnread()
            if (isSure && (isStray(note, print) || row.ruleCategory == null)) again += message.ref
        }
    }
}

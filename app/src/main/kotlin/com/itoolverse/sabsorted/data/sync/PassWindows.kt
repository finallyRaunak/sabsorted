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
import com.itoolverse.sabsorted.data.identity.isPrintOf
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
    /** Seem gone, of another date or in another state: the store is asked again under the lock. */
    val doubted: List<MessageRef> = emptyList(),
    /** Are new: without a row that no import will give them, or other messages than their rows say. */
    val arrived: List<MessageRef> = emptyList(),
    /** Are to be written again: not sorted, or with a row or note of another print. */
    val again: List<MessageRef> = emptyList(),
)

internal class Looked(
    /** Not [PassEnd.CLEAN] when the window could not be read, and then there are no findings. */
    val end: PassEnd,
    /** The next window starts after this id. Null when the store did not say how far this one goes. */
    val upTo: Long?,
    val findings: Findings = Findings(),
)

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
        if (answer !is StoreAnswer.Rows) return Looked(endOf(answer), upTo = null)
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

                row.placement != MessagePlace.INBOX || window.notes[id]?.holdsDecision == true -> {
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
            if (answer !is StoreAnswer.Rows) return Looked(endOf(answer), upTo)
            compare(answer.value, window, doubted, arrived, again)
            val answered = answer.value.mapTo(mutableSetOf()) { it.ref }
            doubted += whole.filterNot { it in answered }
        }
        return Looked(PassEnd.CLEAN, upTo, Findings(doubted, arrived, again))
    }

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
        arrived: MutableList<MessageRef>,
        again: MutableList<MessageRef>,
    ) {
        val own = ownNumbers()
        messages.forEach { message ->
            val row = checkNotNull(window.rows[message.ref.id])
            val note = window.notes[message.ref.id]
            val print = printsOf(message, own).exact
            val isStateOld = row.box != message.box || row.isRead != message.isRead
            val isOther = !isPrintOf(row.exactPrint, message, own) && !message.isPartUnread()
            if (isStateOld) doubted += message.ref
            if (isOther) {
                arrived += message.ref
            } else if (!message.isPartUnread()) {
                val isBehind = print != row.exactPrint || row.ruleCategory == null
                if (isBehind || isStray(note, print)) again += message.ref
            }
        }
    }
}

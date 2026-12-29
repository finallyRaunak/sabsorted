// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer

private const val PRINTS_AT_ONCE = 100

/**
 * The notes whose message was not found, tried again against the messages that have rows (DATA-10). Only
 * messages that would take a note are written.
 */
@Suppress("LongParameterList") // What it reads, writes and asks.
internal class UnmatchedNotes(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val writer: MessageWriter,
    formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    private val matcher = NoteMatcher(store, ownNumbers, formatter)

    suspend fun tryAgain(): PassEnd {
        var after = 0L
        var end = PassEnd.CLEAN
        do {
            val notes = databases.requireUser { it.dao().unmatchedNotes(after, PAGE) }
            for ((kind, ofKind) in notes.filter { it.recipe == PRINT_RECIPE }.groupBy { it.kind }) {
                if (end != PassEnd.NO_ACCESS) end = end and tryOn(kind, ofKind.map { it.fingerprint }.distinct())
            }
            after = notes.lastOrNull()?.id ?: after
        } while (notes.size == PAGE && end != PassEnd.NO_ACCESS)
        return end
    }

    private suspend fun tryOn(
        kind: MessageKind,
        prints: List<String>,
    ): PassEnd {
        val refs =
            prints
                .chunked(PRINTS_AT_ONCE)
                .flatMap { some ->
                    val rows = databases.requireDerived { it.dao().rowsWithFingerprint(kind, some) }
                    rows.map { MessageRef(kind, it.providerId) }
                }
        var end = PassEnd.CLEAN
        for (page in refs.chunked(PAGE)) {
            if (end != PassEnd.NO_ACCESS) end = end and tryPage(page)
        }
        return end
    }

    private suspend fun tryPage(refs: List<MessageRef>): PassEnd {
        val answer = store.read(refs)
        return if (answer is StoreAnswer.Rows) giveTo(answer.value) else endOf(answer)
    }

    private suspend fun giveTo(messages: List<StoredMessage>): PassEnd {
        val takers = takersOf(messages) ?: return PassEnd.FAILED
        val page = messages.filter { it.ref in takers }
        return if (page.isEmpty()) PassEnd.CLEAN else endOf(writer.write(page, Origin.REBUILD))
    }

    // Null when the store did not say what the notes ask about.
    private suspend fun takersOf(messages: List<StoredMessage>): Set<MessageRef>? {
        val own = ownNumbers()
        val told =
            messages.map { message ->
                val prints = printsOf(message, own)
                Told(message, prints.exact, prints.fingerprint)
            }
        val planned = matcher.plan(databases, told, StoreMemory(), mayAsk = true) as? Planned.Ready
        // Nothing is written here: only what a write would do is told.
        return planned?.let { ready -> databases.requireUser { NoteWrites(it.dao(), 0, 0).takers(ready.plan).toSet() } }
    }
}

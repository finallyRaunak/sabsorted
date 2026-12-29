// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.lastTen
import com.itoolverse.sabsorted.data.store.ContactBook
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * What is known about senders: contacts, and whom the person has written to (DATA-41, RULE-40).
 *
 * The written-to numbers are read once and kept; whom the person writes to later is added. An import also
 * keeps the contacts, so that one lookup serves all its pages. Both are read again after rows were marked
 * stale, after [forget], and in a new process. What could not be read is not kept, and stays unknown.
 */
class SenderFactsReader(
    private val contacts: ContactBook,
    private val store: MessageStore,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    private val turn = Mutex()
    private var written: MutableSet<String>? = null
    private var ofImport: SenderLookup? = null
    private var marks = 0L

    /** [staleMarks]: how often rows were marked stale. Without [isImport] the contacts are as they are now. */
    suspend fun read(
        staleMarks: Long,
        isImport: Boolean,
    ): SenderLookup =
        turn.withLock {
            if (staleMarks != marks) {
                drop()
                marks = staleMarks
            }
            ofImport?.takeIf { isImport } ?: build(isImport)
        }

    /** The person has written to these. */
    suspend fun wrote(addresses: List<String>) {
        turn.withLock { written?.addAll(addresses.mapNotNull(::lastTen)) }
    }

    suspend fun forget() = turn.withLock { drop() }

    private fun drop() {
        written = null
        ofImport = null
    }

    private suspend fun build(isImport: Boolean): SenderLookup {
        val saved = contacts.all()
        val kept = written != null
        val to = written ?: readWritten()?.also { written = it }
        val lookup =
            SenderLookup(
                KeyMaker(formatter, ownNumbers()),
                saved,
                saved?.mapNotNullTo(mutableSetOf()) { lastTen(it.number) },
                to,
                writtenKept = kept,
            )
        if (isImport && saved != null && to != null) ofImport = lookup
        return lookup
    }

    private suspend fun readWritten(): MutableSet<String>? {
        val answer = store.writtenTo() as? StoreAnswer.Rows ?: return null
        return answer.value.mapNotNullTo(ConcurrentHashMap.newKeySet(), ::lastTen)
    }
}

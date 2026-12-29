// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What seemed gone or changed, asked again under the lock: only what the store says now is acted on.

package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.UserDatabase

/** Messages looked at in one hold of the lock, so that a new message never waits long. */
internal const val SETTLED_AT_ONCE = 50

internal class Settled(
    val end: PassEnd,
    /** Are other messages than their rows say, to be written anew. */
    val changed: List<StoredMessage> = emptyList(),
)

@Suppress("LongParameterList") // What it reads, writes and asks.
internal class Settling(
    private val store: MessageStore,
    private val user: UserDatabase,
    private val derived: DerivedDatabase,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
) {
    /** [refs]: of one kind, at most [SETTLED_AT_ONCE]. */
    suspend fun settle(refs: List<MessageRef>): Settled =
        lock.withLock {
            val answer = store.read(refs)
            if (answer !is StoreAnswer.Rows) return@withLock Settled(endOf(answer))
            val stored = answer.value.associateBy { it.ref }
            val gone = refs.filterNot { it in stored }
            val unlinked = unlink(gone)
            val changed = writeRows(refs, stored)
            if (unlinked) catchUp.runLocked()
            Settled(PassEnd.CLEAN, changed)
        }

    // T1 on user.db. True when a note was written.
    private suspend fun unlink(gone: List<MessageRef>): Boolean {
        if (gone.isEmpty()) return false
        return user.withWriteTransaction {
            val notes = user.dao().notesAt(gone.first().kind, gone.map { it.id })
            if (notes.isNotEmpty()) {
                val info = checkNotNull(user.dao().info()) { "user.db has no information row" }
                val seq = info.lastChange + 1
                val now = clock.nowMs()
                notes.forEach { note ->
                    user.dao().updateNote(note.copy(providerId = null, unmatchedSince = now, changeSeq = seq))
                }
                user.dao().putInfo(info.copy(lastChange = seq))
            }
            notes.isNotEmpty()
        }
    }

    // T2 on derived.db: removals with their values and words, and the state of what is the same message.
    private suspend fun writeRows(
        refs: List<MessageRef>,
        stored: Map<MessageRef, StoredMessage>,
    ): List<StoredMessage> {
        val rows = derived.dao().rowsAt(refs.first().kind, refs.map { it.id })
        if (rows.isEmpty()) return emptyList()
        val own = ownNumbers()
        val changed = mutableListOf<StoredMessage>()
        val removed = mutableListOf<Long>()
        val states = mutableListOf<Pair<MessageRow, StoredMessage>>()
        rows.forEach { row ->
            val message = stored[MessageRef(row.kind, row.providerId)]
            if (message == null) {
                removed += row.rowId
            } else if (isAnother(row, message, own)) {
                changed += message
            } else if (row.box != message.box || row.isRead != message.isRead) {
                states += row to message
            }
        }
        if (removed.isNotEmpty() || states.isNotEmpty()) {
            derived.withWriteTransaction {
                if (removed.isNotEmpty()) {
                    derived.dao().deleteRows(removed)
                    derived.dao().putState(SyncKey.INDEX_CLEANUP_DUE, true.toString())
                }
                states.forEach { (row, message) -> derived.dao().updateState(row.rowId, message.box, message.isRead) }
            }
        }
        return changed
    }

    private fun isAnother(
        row: MessageRow,
        message: StoredMessage,
        own: OwnNumbers,
    ): Boolean {
        val isDraftNoLonger = row.box == MessageBox.DRAFT && message.box != MessageBox.DRAFT
        if (row.dateMs != message.dateMs || row.box.isIncoming != message.box.isIncoming) return true
        // At the same date, a part that was not read proves nothing, and the row and its note stay.
        return !message.isPartUnread() && (isDraftNoLonger || row.exactPrint != printsOf(message, own).exact)
    }
}

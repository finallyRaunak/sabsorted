// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What seemed gone or changed, asked again under the lock: only what the store says now is acted on.

package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.db.requireUserThere
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer

/** Messages looked at in one hold of the lock, so that a new message never waits long. */
internal const val SETTLED_AT_ONCE = 100

internal class Settled(
    val end: PassEnd,
    /** Are other messages than their rows say, to be read and written anew. */
    val changed: List<MessageRef> = emptyList(),
)

/** Asks for the light columns only: nothing is read whole under the lock. */
internal class Settling(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
    private val clock: PhoneClock,
) {
    /**
     * [refs]: of one kind, at most [SETTLED_AT_ONCE]. A row takes another thread only when the store still
     * gives the one in [threads], which was read with the whole message.
     */
    suspend fun settle(
        refs: List<MessageRef>,
        threads: Map<MessageRef, Long>,
    ): Settled =
        lock.withLock {
            val answer = store.stubsAt(refs)
            if (answer !is StoreAnswer.Rows) return@withLock Settled(endOf(answer))
            val stored = answer.value.associateBy { it.ref }
            val gone = refs.filterNot { it in stored }
            val unlinked = unlink(gone)
            val changed = writeRows(refs, stored, threads)
            val isPlaced = !unlinked || catchUp.runLocked()
            Settled(if (isPlaced) PassEnd.CLEAN else PassEnd.FAILED, changed)
        }

    // T1 on user.db. True when a note was written.
    private suspend fun unlink(gone: List<MessageRef>): Boolean {
        if (gone.isEmpty()) return false
        return databases.requireUser { user ->
            user.withWriteTransaction {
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
    }

    // T2 on derived.db: removals with their values and words, and the state of what is the same message.
    private suspend fun writeRows(
        refs: List<MessageRef>,
        stored: Map<MessageRef, MessageStub>,
        threads: Map<MessageRef, Long>,
    ): List<MessageRef> = databases.requireDerived { write(it, refs, stored, threads) }

    private suspend fun write(
        derived: DerivedDatabase,
        refs: List<MessageRef>,
        stored: Map<MessageRef, MessageStub>,
        threads: Map<MessageRef, Long>,
    ): List<MessageRef> {
        val rows = derived.dao().rowsAt(refs.first().kind, refs.map { it.id })
        val changed = mutableListOf<MessageRef>()
        val removed = mutableListOf<Long>()
        val states = mutableListOf<Pair<Long, MessageStub>>()
        val moved = mutableListOf<Pair<Long, Long>>()
        rows.forEach { row ->
            val stub = stored[MessageRef(row.kind, row.providerId)]
            if (stub == null) {
                removed += row.rowId
            } else if (isAnother(row, stub)) {
                changed += stub.ref
            } else {
                if (row.box != stub.box || row.isRead != stub.isRead) states += row.rowId to stub
                newThread(row, stub, threads)?.let { moved += row.rowId to it }
            }
        }
        // No row goes while the note that waits for its message cannot be written.
        if (removed.isNotEmpty()) databases.requireUserThere()
        if (removed.isNotEmpty() || states.isNotEmpty() || moved.isNotEmpty()) {
            derived.withWriteTransaction {
                if (removed.isNotEmpty()) {
                    derived.dao().deleteRows(removed)
                    derived.dao().putState(SyncKey.INDEX_CLEANUP_DUE, true.toString())
                }
                states.forEach { (rowId, stub) -> derived.dao().updateState(rowId, stub.box, stub.isRead) }
                moved.forEach { (rowId, thread) -> derived.dao().updateThread(rowId, thread) }
            }
        }
        return changed
    }
}

// Only the thread that was read with the whole message, and only while the store still gives it.
private fun newThread(
    row: MessageRow,
    stub: MessageStub,
    threads: Map<MessageRef, Long>,
) = threads[stub.ref]?.takeIf { it == stub.threadId && it != row.threadId }

// A message of another date is another one. So is one that was sent and is received, and a draft that is one
// no longer counts as newly written.
internal fun isAnother(
    row: MessageRow,
    stub: MessageStub,
) = row.dateMs != stub.dateMs ||
    row.box.isIncoming != stub.box.isIncoming ||
    (row.box == MessageBox.DRAFT && stub.box != MessageBox.DRAFT)

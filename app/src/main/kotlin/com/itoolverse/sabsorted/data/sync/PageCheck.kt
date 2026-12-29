// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The page was read before the lock was taken. Where a row or a note says that an id may hold another
// message by now, or the message another state, the store is asked: nothing stale is written over newer, or
// takes a note away.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

/** What one hold of the lock came to: a result, or the messages to sort again. */
internal class Attempt(
    val result: WriteResult? = null,
    val again: List<StoredMessage> = emptyList(),
)

internal class PageCheck(
    private val store: MessageStore,
    private val own: OwnNumbers,
    /** The rows when the page was sorted, and now. */
    private val before: Map<MessageRef, MessageRow>,
    private val now: Map<MessageRef, MessageRow>,
) {
    /** Null when the store still holds every doubted message as it was read. */
    suspend fun changed(
        told: List<Told>,
        notes: Map<MessageRef, MessageDecisionRow>,
    ): Attempt? {
        val doubted = told.filter { isDoubted(it, notes[it.message.ref]) }
        if (doubted.isEmpty()) return null
        return when (val answer = store.read(doubted.map { it.message.ref })) {
            StoreAnswer.NoAccess -> {
                Attempt(WriteResult.NO_ACCESS)
            }

            StoreAnswer.Failed -> {
                Attempt(WriteResult.FAILED)
            }

            is StoreAnswer.Rows -> {
                val stored = answer.value.associateBy { it.ref }
                val stale =
                    doubted
                        .filter { isStale(it, stored[it.message.ref]) }
                        .mapTo(mutableSetOf()) { it.message.ref }
                val again = told.mapNotNull { if (it.message.ref in stale) stored[it.message.ref] else it.message }
                Attempt(again = again).takeIf { stale.isNotEmpty() }
            }
        }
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

    // Gone or another message now, or read, moved or given another thread since; also one whose row went.
    private fun isStale(
        one: Told,
        fresh: StoredMessage?,
    ): Boolean {
        val ref = one.message.ref
        return fresh == null ||
            !isExactPrintOf(one.exactPrint, fresh, own) ||
            fresh.box != one.message.box ||
            fresh.isRead != one.message.isRead ||
            fresh.threadId != one.message.threadId ||
            (before[ref] != null && now[ref] == null)
    }
}

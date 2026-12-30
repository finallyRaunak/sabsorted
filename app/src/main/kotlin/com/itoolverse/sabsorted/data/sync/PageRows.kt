// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The rows of a page in derived.db, read and written.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.DerivedDao
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.ExtractedValueRow
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage

/** The rows at the ids of [page], whatever message each was written for. */
internal suspend fun DerivedDatabase.rowsOf(page: List<StoredMessage>): Map<MessageRef, MessageRow> =
    page
        .groupBy { it.ref.kind }
        .flatMap { (kind, ofKind) -> dao().rowsAt(kind, ofKind.map { it.ref.id }) }
        .associateBy { MessageRef(it.kind, it.providerId) }

/** Writes [row] over [old], with the values and words of [sorted] when the message was sorted. */
internal suspend fun DerivedDao.save(
    row: MessageRow,
    old: MessageRow?,
    sorted: SortedMessage,
) {
    val rowId =
        if (old == null) {
            insertRow(row)
        } else {
            updateRow(row)
            old.rowId
        }
    // With the row, so that a death between leaves neither.
    if (sorted.namesMissed) countContactsMissed()
    val values = sorted.values
    val search = sorted.search
    if (values == null || search == null) return
    if (old != null) {
        deleteValues(listOf(rowId))
        // Words of another message leave the index file only when it is cleaned (DATA-25).
        if (old.exactPrint != row.exactPrint) putState(SyncKey.INDEX_CLEANUP_DUE, true.toString())
    }
    putValues(values.map { it.at(rowId) })
    // A name read before access was withdrawn is not written after it was forgotten.
    val name = search.name.takeIf { it.isEmpty() || state(SyncKey.NAMES_FORGOTTEN) == null }.orEmpty()
    // Asked before the words are replaced: a name that goes is still in the index file until it is cleaned.
    if (old != null) cleanupDueIfNameGoes(rowId, name)
    putSearch(listOf(SearchRow(rowId, search.body, search.sender, search.extra, name)))
}

private fun ExtractedValueRow.at(rowId: Long) =
    ExtractedValueRow(rowId, name, position, textValue, numberValue, timeMs, expiresAt)

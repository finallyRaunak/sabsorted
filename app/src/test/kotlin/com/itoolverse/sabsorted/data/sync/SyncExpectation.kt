// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What must hold after a clean pass, worked out from the made-up store alone.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import org.junit.Assert.assertEquals

internal suspend fun SyncWorld.everyMessage(): List<StoredMessage> =
    (store.newestFirst(StorePosition(), Int.MAX_VALUE) as StoreAnswer.Rows).value.messages

/**
 * The rows equal the store one to one, every note is on its own message or waiting, and no note waits while a
 * message exactly its own is free. [stars] are the marks of every note made, none of which may be lost.
 */
internal suspend fun SyncWorld.assertInStep(
    case: String,
    stars: Set<Long>,
) {
    val messages = everyMessage().associateBy { it.ref }
    val rows = rows()
    assertEquals(
        "$case: rows",
        messages.values.map { listOf(it.ref, it.dateMs, it.box, it.isRead) }.toSet(),
        rows.map { listOf(MessageRef(it.kind, it.providerId), it.dateMs, it.box, it.isRead) }.toSet(),
    )
    assertEquals("$case: one row each", messages.size, rows.size)
    val notes = allNotes()
    assertEquals("$case: notes kept", stars, notes.mapNotNull { it.starredAt }.toSet())
    val named = notes.filter { it.providerId != null }
    named.forEach { note ->
        val message = messages[MessageRef(note.kind, checkNotNull(note.providerId))]
        assertEquals("$case: note ${note.id} on its own message", note.exactPrint, message?.let(::exactOf))
    }
    notes.filter { it.providerId == null }.forEach { note ->
        val free =
            messages.values.filter { message ->
                exactOf(message) == note.exactPrint &&
                    named.none { it.kind == message.ref.kind && it.providerId == message.ref.id }
            }
        // A bin entry waits while fewer equal messages are there than it counted.
        val enough = messages.values.count { exactOf(it) == note.exactPrint } >= (note.identicalCount ?: 1)
        assertEquals("$case: note ${note.id} waits", emptyList<MessageRef>(), free.map { it.ref }.filter { enough })
    }
    rows.forEach { row ->
        val ref = MessageRef(row.kind, row.providerId)
        val isNoted = named.any { it.kind == row.kind && it.providerId == row.providerId }
        if (isNoted || row.placement != MessagePlace.INBOX) {
            assertEquals("$case: content of $ref", exactOf(messages.getValue(ref)), row.exactPrint)
        }
    }
}

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What must hold after a clean pass, worked out from the made-up store alone.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import org.junit.Assert.assertEquals

private val WRITING = listOf("INSERT", "UPDATE", "DELETE", "REPLACE")

internal suspend fun SyncWorld.everyMessage(): List<StoredMessage> =
    (store.newestFirst(StorePosition(), Int.MAX_VALUE) as StoreAnswer.Rows).value.messages

/**
 * The rows equal the store one to one, every note is on its own message or waiting, and no note waits while a
 * message exactly its own is free. [stars] are the marks of every note made, none of which may be lost.
 */
internal suspend fun SyncWorld.assertInStep(
    case: String,
    stars: Set<Long>,
    passed: ImportPassed? = null,
) {
    val messages = everyMessage().associateBy { it.ref }
    val rows = rows()
    val withRow = rows.mapTo(mutableSetOf()) { MessageRef(it.kind, it.providerId) }
    assertEquals("$case: one row each", withRow.size, rows.size)
    // With the import unfinished, a message it has not come to may still be without a row.
    val owed = messages.values.filter { passed == null || passed.owes(it) || it.ref in withRow }
    assertEquals(
        "$case: rows",
        owed.map { listOf(it.ref, it.dateMs, it.box, it.isRead) }.toSet(),
        rows.map { listOf(MessageRef(it.kind, it.providerId), it.dateMs, it.box, it.isRead) }.toSet(),
    )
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

/** A pass straight after a clean one finds nothing, and so writes and sorts nothing. */
internal suspend fun SyncWorld.assertNothingLeft(case: String) {
    val sorts = sorted
    val writes = mutableListOf<String>()
    driver.onStep = { _, sql ->
        if (WRITING.any { sql.trimStart().startsWith(it, ignoreCase = true) }) writes += sql
    }
    val end = pass.run()
    driver.onStep = { _, _ -> }
    assertEquals("$case: second pass", PassEnd.CLEAN, end)
    assertEquals("$case: written again", emptyList<String>(), writes)
    assertEquals("$case: sorted again", sorts, sorted)
}

/** Worked out from the store and the rows as the import left them when it stopped. */
internal class ImportPassed(
    atStart: List<StoredMessage>,
    written: List<MessageRow>,
) {
    private val highest = atStart.groupBy { it.ref.kind }.mapValues { (_, all) -> all.maxOf { it.ref.id } }
    private val cameDownTo = written.groupBy { it.kind }.mapValues { (_, all) -> all.minOf { it.dateMs } }

    fun owes(message: StoredMessage): Boolean {
        val downTo = cameDownTo[message.ref.kind]
        return message.ref.id > (highest[message.ref.kind] ?: 0) || (downTo != null && message.dateMs > downTo)
    }
}

/**
 * Whatever [work], a pass that may fail or die, comes to: no message that is there and unchanged loses its
 * row, or a note on it its link.
 */
internal suspend fun SyncWorld.keepsWhatItHas(
    case: String,
    work: suspend () -> Unit,
) {
    val before = linkedToPresent()
    work()
    assertEquals("$case: lost during a pass", emptySet<Any>(), before - linkedToPresent())
}

private suspend fun SyncWorld.linkedToPresent(): Set<Any> {
    val messages = everyMessage().associateBy { it.ref }

    fun exactAt(ref: MessageRef) = messages[ref]?.let(::exactOf)
    val rows =
        rows()
            .map { MessageRef(it.kind, it.providerId) to it.exactPrint }
            .filter { (ref, print) -> exactAt(ref) == print }
            .map { it.first }
    val notes =
        allNotes().mapNotNull { note ->
            val id = note.providerId ?: return@mapNotNull null
            (note.id to id).takeIf { exactAt(MessageRef(note.kind, id)) == note.exactPrint }
        }
    return (rows + notes).toSet()
}

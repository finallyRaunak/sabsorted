// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

private const val DAY_MS = 24 * 60 * 60 * 1_000L

/** Writes messages that are new or became others, with what their arrival means for other rows. */
@Suppress("LongParameterList") // What it reads and writes.
class Arrivals(
    private val store: MessageStore,
    private val writer: MessageWriter,
    private val databases: DatabaseAccess,
    private val lock: WriterLock,
    private val contacts: ContactChanges,
    private val clock: PhoneClock,
) {
    // Messages whose chat may still be archived. Lost with the process, and then only the mark stays.
    private val pending = ConcurrentHashMap.newKeySet<MessageRef>()

    /** [messages]: at most 500, as just read from the store. */
    suspend fun write(messages: List<StoredMessage>): WriteResult {
        if (messages.isEmpty()) return WriteResult.WRITTEN
        contacts.wroteTo(messages)
        val result = writer.write(messages, Origin.NEW)
        if (result == WriteResult.UNARCHIVE_PENDING) pending.addAll(messages.map { it.ref })
        if (result != WriteResult.NO_ACCESS && result != WriteResult.FAILED) heal(messages)
        return result
    }

    /** Writes again what could not bring its chat back from the archive. */
    suspend fun retryPending(): PassEnd {
        var end = PassEnd.CLEAN
        for (page in pending.toList().chunked(PAGE)) {
            if (end == PassEnd.CLEAN) end = writeAgain(page)
        }
        return end
    }

    private suspend fun writeAgain(refs: List<MessageRef>): PassEnd {
        val answer = store.read(refs)
        if (answer !is StoreAnswer.Rows) return endOf(answer)
        // Put back by the write, when the chat is still not out of the archive.
        pending.removeAll(refs.toSet())
        val end = endOf(write(answer.value))
        if (end != PassEnd.CLEAN) pending.addAll(refs)
        return end
    }

    // A message that was sent and arrived within a day of each other, just now, shows that the clock is right.
    // Rows listed by a sending date that is still to come were dated while it was not.
    private suspend fun heal(messages: List<StoredMessage>) {
        val now = clock.nowMs()
        val isRight =
            messages.any { message ->
                val sent = message.dateSentMs
                message.box.isIncoming &&
                    sent != null &&
                    abs(message.dateMs - sent) <= DAY_MS &&
                    abs(now - message.dateMs) <= DAY_MS
            }
        if (isRight) lock.withLock { databases.requireDerived { it.dao().healListDates(now + DAY_MS) } }
    }
}

internal fun endOf(result: WriteResult) =
    when (result) {
        WriteResult.WRITTEN, WriteResult.UNARCHIVE_PENDING -> PassEnd.CLEAN
        WriteResult.NO_ACCESS -> PassEnd.NO_ACCESS
        WriteResult.FAILED -> PassEnd.FAILED
    }

/** How two steps of a pass ended together. */
internal infix fun PassEnd.and(other: PassEnd) =
    when {
        this == PassEnd.NO_ACCESS || other == PassEnd.NO_ACCESS -> PassEnd.NO_ACCESS
        this == PassEnd.FAILED || other == PassEnd.FAILED -> PassEnd.FAILED
        else -> PassEnd.CLEAN
    }

/** For an answer that gave no rows. */
internal fun endOf(answer: StoreAnswer<*>) = if (answer == StoreAnswer.NoAccess) PassEnd.NO_ACCESS else PassEnd.FAILED

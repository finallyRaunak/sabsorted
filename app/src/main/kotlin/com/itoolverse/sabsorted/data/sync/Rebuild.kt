// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.parser.RULE_VERSION
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/** Stale rows of a rebuild read and written at a time. */
internal const val REBUILD_BATCH = 200

/** Passes over the stale rows in one run, while rows keep being marked stale meanwhile. */
internal const val REBUILD_PASSES = 3

/** Pages that fail one after the other before a pass gives up: then it is not the page that is at fault. */
private const val FAILURES_IN_A_ROW = 3

/**
 * Sorts stale rows again, newest first (DATA-24): those sorted by older rules, those of a changed contact, and
 * those a new word rule has not been tried on. The rows are written by [writer], which keeps what RULE-51 asks.
 *
 * Nothing is saved about how far a run came: a later one goes on with the rows that are stale then. A row whose
 * message is gone, or is another one by now, is passed over and left to the light pass.
 */
class Rebuild(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val writer: MessageWriter,
) {
    private val turn = Mutex()

    /** One run at a time. Stops between two pages when cancelled, and throws nothing else. */
    suspend fun run(): PassEnd =
        turn.withLock {
            guarded {
                var passes = 0
                var end: PassEnd
                var isMarkedSince: Boolean
                do {
                    val marks = staleMarks()
                    end = pass()
                    isMarkedSince = end == PassEnd.CLEAN && staleMarks() != marks
                } while (isMarkedSince && ++passes < REBUILD_PASSES)
                if (isMarkedSince) PassEnd.FAILED else end
            }
        }

    private suspend fun staleMarks() = databases.requireDerived { it.dao().staleMarks() }

    // Each row is met once: the next page starts after the last one, sorted or not.
    private suspend fun pass(): PassEnd {
        var end = PassEnd.CLEAN
        var failures = 0
        var last: MessageRow? = null
        do {
            // A new message gets the lock between two pages.
            yield()
            coroutineContext.ensureActive()
            val rows = staleAfter(last)
            if (rows.isNotEmpty()) {
                val written = guarded { write(rows) }
                failures = if (written == PassEnd.FAILED) failures + 1 else 0
                end = end and written
                last = rows.last()
            }
        } while (rows.size == REBUILD_BATCH && end != PassEnd.NO_ACCESS && failures < FAILURES_IN_A_ROW)
        return end
    }

    private suspend fun staleAfter(last: MessageRow?): List<MessageRow> {
        // Asked for the word rules alone, which do not hang on a SIM.
        val rulesSeq = databases.requireUser { it.snapshot(anyAbroad = false).wordRulesSeq }
        return databases.requireDerived {
            it.dao().staleRows(
                RULE_VERSION,
                rulesSeq,
                REBUILD_BATCH,
                last?.listDateMs ?: Long.MAX_VALUE,
                last?.rowId ?: Long.MAX_VALUE,
            )
        }
    }

    private suspend fun write(rows: List<MessageRow>): PassEnd {
        val byRef = rows.associateBy { MessageRef(it.kind, it.providerId) }
        val answer = store.read(byRef.keys)
        if (answer !is StoreAnswer.Rows) return endOf(answer)
        val same = answer.value.filterNot { isAnother(checkNotNull(byRef[it.ref]), stubOf(it)) }
        return if (same.isEmpty()) PassEnd.CLEAN else endOf(writer.write(same, Origin.REBUILD))
    }

    private fun stubOf(message: StoredMessage) =
        MessageStub(message.ref, message.dateMs, message.box, message.isRead, message.threadId)

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private suspend fun guarded(work: suspend () -> PassEnd): PassEnd =
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            PassEnd.FAILED
        }
}

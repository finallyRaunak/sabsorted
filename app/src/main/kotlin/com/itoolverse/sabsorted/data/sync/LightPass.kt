// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.SameDatabases
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.db.requireUserThere
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.isAskedAfresh
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/** Why a pass ended. Only [CLEAN] means that all was looked at. */
enum class PassEnd { CLEAN, NO_ACCESS, FAILED }

/**
 * Brings derived.db in step with Android's store, which other apps and Android change too. It walks both by
 * id, a page at a time. A row is removed only when the store has said, when asked for that very id, that the
 * message is not there; its note is unlinked and waits. A pass that finds nothing writes nothing.
 */
@Suppress("LongParameterList") // What it reads, writes and asks.
class LightPass(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val writer: MessageWriter,
    private val arrivals: Arrivals,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
) {
    /** Throws only when cancelled. */
    suspend fun run(): PassEnd = guarded { pass(SameDatabases(databases)) }

    /**
     * Asks every picture message of one window after [after] for its parties, which [run] does only of those
     * that may have changed, and writes again those that are from or to others. Gives how it ended and where
     * the next window starts: Long.MAX_VALUE after the last, null when the store did not say. Throws only when
     * cancelled.
     */
    suspend fun checkPictures(after: Long): Pair<PassEnd, Long?> {
        var upTo: Long? = null
        val end =
            guarded {
                val files = SameDatabases(databases)
                if (files.requireUser { it.dao().info() } == null) return@guarded PassEnd.FAILED
                val looked = PassWindows(store, files, ownNumbers) { _, _ -> true }.ofOthers(after)
                upTo = looked.upTo
                val settling = Settling(store, files, lock, catchUp, clock)
                looked.end and guarded { bringInStep(looked.findings, settling) }
            }
        return end to upTo
    }

    // A part that fails is left for the next pass, and the rest is gone through. Only lost access stops all.
    private suspend fun pass(files: DatabaseAccess): PassEnd {
        // Without its information row user.db cannot be written, and then no message row is.
        if (files.requireUser { it.dao().info() } == null) return PassEnd.FAILED
        val now = clock.nowMs()
        val looking =
            PassWindows(store, files, ownNumbers) { stub, row ->
                row.box != stub.box || isAskedAfresh(stub.dateMs, stub.isRead, row.isRead, now)
            }
        val settling = Settling(store, files, lock, catchUp, clock)
        val waiting = UnmatchedNotes(store, files, writer, formatter, ownNumbers)
        var end = guarded { arrivals.retryPending() }
        val reach = files.requireDerived { ImportReach.read(it) }
        for (kind in MessageKind.entries) {
            var after: Long? = Long.MIN_VALUE
            while (end != PassEnd.NO_ACCESS && after != null && after < Long.MAX_VALUE) {
                coroutineContext.ensureActive()
                val looked = looking.next(kind, after, reach)
                end = end and looked.end and guarded { bringInStep(looked.findings, settling) }
                after = looked.upTo
            }
        }
        if (end != PassEnd.NO_ACCESS) end = end and waiting.tryAgain()
        // Lost or replaced while the pass ran, also where no step had to look: not all was looked at.
        files.requireUserThere()
        files.requireDerived { }
        return end
    }

    // What is gone or changed first, so that a note that moved is free before its new place is written.
    private suspend fun bringInStep(
        found: Findings,
        settling: Settling,
    ): PassEnd {
        val changed = mutableListOf<MessageRef>()
        var end = PassEnd.CLEAN
        for (page in found.doubted.chunked(SETTLED_AT_ONCE)) {
            if (end != PassEnd.NO_ACCESS) {
                val settled = settling.settle(page, found.threads)
                changed += settled.changed
                end = end and settled.end
            }
        }
        end = end and read(changed + found.arrived) { arrivals.write(it) }
        return end and read(found.again) { writer.write(it, Origin.REBUILD) }
    }

    private suspend fun read(
        refs: List<MessageRef>,
        write: suspend (List<StoredMessage>) -> WriteResult,
    ): PassEnd {
        var end = PassEnd.CLEAN
        for (page in refs.chunked(PAGE)) {
            if (end != PassEnd.NO_ACCESS) end = end and readPage(page, write)
        }
        return end
    }

    private suspend fun readPage(
        refs: List<MessageRef>,
        write: suspend (List<StoredMessage>) -> WriteResult,
    ): PassEnd {
        val answer = store.read(refs)
        if (answer !is StoreAnswer.Rows) return endOf(answer)
        return if (answer.value.isEmpty()) PassEnd.CLEAN else endOf(write(answer.value))
    }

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

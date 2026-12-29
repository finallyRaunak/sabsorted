// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.UserDatabase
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
    private val user: UserDatabase,
    private val derived: DerivedDatabase,
    private val writer: MessageWriter,
    private val arrivals: Arrivals,
    lock: WriterLock,
    catchUp: CatchUp,
    formatter: NumberFormatter,
    ownNumbers: suspend () -> OwnNumbers,
    clock: PhoneClock,
) {
    private val looking = PassWindows(store, user, derived, ownNumbers)
    private val settling = Settling(store, user, derived, lock, catchUp, ownNumbers, clock)
    private val waiting = UnmatchedNotes(store, user, derived, writer, formatter, ownNumbers)

    /** Throws only when cancelled. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    suspend fun run(): PassEnd =
        try {
            pass()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            PassEnd.FAILED
        }

    private suspend fun pass(): PassEnd {
        // Without its information row user.db cannot be written, and then no message row is.
        if (user.dao().info() == null) return PassEnd.FAILED
        var end = arrivals.retryPending()
        val reach = ImportReach.read(derived)
        for (kind in MessageKind.entries) {
            var after = Long.MIN_VALUE
            while (end == PassEnd.CLEAN && after < Long.MAX_VALUE) {
                coroutineContext.ensureActive()
                when (val window = looking.next(kind, after, reach)) {
                    is Looked.Ended -> {
                        end = window.end
                    }

                    is Looked.Window -> {
                        end = bringInStep(window.findings)
                        after = window.upTo
                    }
                }
            }
        }
        return if (end == PassEnd.CLEAN) waiting.tryAgain() else end
    }

    // What is gone or changed first, so that a note that moved is free before its new place is written.
    private suspend fun bringInStep(found: Findings): PassEnd {
        val changed = mutableListOf<StoredMessage>()
        var end = PassEnd.CLEAN
        for (page in found.doubted.chunked(SETTLED_AT_ONCE)) {
            val settled = settling.settle(page)
            changed += settled.changed
            end = settled.end
            if (end != PassEnd.CLEAN) return end
        }
        for (page in changed.chunked(PAGE)) {
            if (end == PassEnd.CLEAN) end = endOf(arrivals.write(page))
        }
        if (end == PassEnd.CLEAN) end = read(found.arrived) { arrivals.write(it) }
        if (end == PassEnd.CLEAN) end = read(found.again) { writer.write(it, Origin.REBUILD) }
        return end
    }

    private suspend fun read(
        refs: List<MessageRef>,
        write: suspend (List<StoredMessage>) -> WriteResult,
    ): PassEnd {
        var end = PassEnd.CLEAN
        for (page in refs.chunked(PAGE)) {
            if (end != PassEnd.CLEAN) break
            end =
                when (val answer = store.read(page)) {
                    is StoreAnswer.Rows -> if (answer.value.isEmpty()) end else endOf(write(answer.value))
                    else -> endOf(answer)
                }
        }
        return end
    }
}

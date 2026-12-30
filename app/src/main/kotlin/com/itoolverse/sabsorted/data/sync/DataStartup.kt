// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.repository.ImportController
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.store.SmsAccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException

enum class StartStep { OPEN, OWN_NUMBERS, CATCH_UP, IMPORT, LIGHT_PASS, CONTACTS, REBUILD, INDEX_CLEAN, PICTURE_CHECK }

/** How a start went. A step in [failed] was not done, or not to the end. */
class StartResult(
    val failed: Set<StartStep>,
    /** Without access only the decisions are brought up. */
    val hadAccess: Boolean,
    /** The first import was asked for, and runs on its own: until it ends derived.db is not complete. */
    val isImportDue: Boolean,
) {
    val isComplete: Boolean get() = hadAccess && failed.isEmpty() && !isImportDue
}

/**
 * Brings all data up to date. The one function that starting code calls: at every start of the app, and again
 * when the SMS role or a permission came back. Nothing on the way of a received message waits for it.
 *
 * Each step can fail alone.
 *
 * A damaged or lost derived.db is new and empty here. It is imported again, not sorted again.
 */
@Suppress("LongParameterList") // One for each step.
class DataStartup(
    private val databases: DatabaseAccess,
    private val access: SmsAccess,
    private val lock: WriterLock,
    private val ownNumbers: OwnNumberChange,
    private val catchUp: CatchUp,
    private val sync: MessageSync,
    private val contacts: ContactChanges,
    private val imports: ImportController,
    private val rebuild: Rebuild,
    private val cleaner: IndexCleaner,
) {
    private val turn = Mutex()
    private val ended = AtomicLong()

    // Under [turn].
    private var last: StartResult? = null

    /**
     * One run at a time. A call made while a run goes on takes its result, unless a step of that run failed or
     * it had no access, which may have come back meanwhile: then it runs again. Throws only when cancelled.
     */
    suspend fun run(): StartResult {
        val before = ended.get()
        return turn.withLock {
            last?.takeIf { ended.get() != before && it.hadAccess && it.failed.isEmpty() }
                ?: Start().all().also {
                    last = it
                    ended.incrementAndGet()
                }
        }
    }

    private inner class Start {
        private val failed = mutableSetOf<StartStep>()
        private val hadAccess = access.isReady()
        private var isImportDue = false

        suspend fun all(): StartResult {
            // Opening user.db also checks it, once in a process.
            step(StartStep.OPEN) {
                val user = databases.user { it.dao().info() }
                user != null && databases.derived { it.dao().count() } != null
            }
            if (hadAccess) step(StartStep.OWN_NUMBERS) { ownNumbers.run() == PassEnd.CLEAN }
            step(StartStep.CATCH_UP) { catchUp.run() }
            if (hadAccess) {
                takeIn()
                step(StartStep.REBUILD) { rebuild.run() == PassEnd.CLEAN }
                step(StartStep.INDEX_CLEAN) { lock.withLock { cleaner.run() } }
                importIfReplaced()
                // Last, as it can take long and nothing waits for what it finds.
                step(StartStep.PICTURE_CHECK) { sync.checkPictures() == PassEnd.CLEAN }
            } else {
                forgetWithdrawn()
            }
            return StartResult(failed, hadAccess, isImportDue)
        }

        // Names go with the access to them, also while nothing can be read from the store.
        private suspend fun forgetWithdrawn() {
            step(StartStep.CONTACTS) {
                contacts.forgetIfWithdrawn()
                true
            }
        }

        // What is new in the store and in the contacts.
        private suspend fun takeIn() {
            var isImported = false
            var isBegun = false
            val isKnown =
                step(StartStep.IMPORT) {
                    databases.requireDerived {
                        isImported = it.dao().state(SyncKey.IMPORT_FINISHED) != null
                        isBegun = isImported || it.dao().state(SyncKey.IMPORT_TOTAL) != null
                    }
                    true
                }
            // Also beside an unfinished import: the pass takes only what that will not come to.
            if (isBegun) step(StartStep.LIGHT_PASS) { sync.passAlone() == PassEnd.CLEAN }
            step(StartStep.CONTACTS) {
                contacts.run()
                true
            }
            // After the contacts: they are saved while there is no row to mark for them.
            if (isKnown && !isImported) askForImport()
        }

        // derived.db may have been found damaged and replaced after it was asked about.
        private suspend fun importIfReplaced() {
            if (isImportDue) return
            var isEmpty = false
            step(StartStep.IMPORT) {
                isEmpty = databases.requireDerived { it.dao().state(SyncKey.IMPORT_FINISHED) == null }
                true
            }
            if (isEmpty) askForImport()
        }

        private suspend fun askForImport() {
            isImportDue =
                step(StartStep.IMPORT) {
                    imports.start()
                    true
                }
        }

        @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
        private suspend fun step(
            step: StartStep,
            work: suspend () -> Boolean,
        ): Boolean {
            val isDone =
                try {
                    work()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (ignored: Exception) {
                    false
                }
            if (!isDone) failed += step
            return isDone
        }
    }
}

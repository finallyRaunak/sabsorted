// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUserThere
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDatabase

/** Rows or notes read and written at a time. */
internal const val PAGE = 500

/** Before the stored answer for a foreign SIM while the rows are being placed by it. */
private const val PASS_PENDING = "pending:"

/**
 * Brings the placement columns of derived.db up to the person's decisions in user.db (DATA-11). Doing a
 * change twice is harmless, so a death at any point only means it is done again.
 */
class CatchUp(
    private val databases: DatabaseAccess,
    private val lock: WriterLock,
    private val sims: SimCards,
    private val clock: PhoneClock,
) {
    /** False when a database was not to be had: the next catch-up does what is left. */
    suspend fun run(): Boolean = lock.withLock { runLocked() }

    /** For a caller that holds the lock. */
    suspend fun runLocked(): Boolean = whileThere { user -> bringUp(user) }

    /** Catches up first, so that no change is pending and the numbers of derived.db are of this user.db. */
    suspend fun recomputeAll(): Boolean =
        lock.withLock {
            whileThere { user ->
                bringUp(user)
                databases.requireDerived { derived ->
                    with(Pass(user, derived)) { placeAllAgain(user.snapshot(anyAbroad())) }
                }
            }
        }

    private suspend fun whileThere(work: suspend (UserDatabase) -> Unit): Boolean =
        databases.user { user ->
            try {
                work(user)
                true
            } catch (ignored: DatabaseUnavailable) {
                false
            }
        } == true

    // The word of a new generation is written into user.db between two turns at derived.db, never within one.
    private suspend fun bringUp(user: UserDatabase) {
        val info = user.dao().info() ?: return
        val start = databases.requireDerived { Pass(user, it).startGeneration(info.generationId) }
        if (start != null) {
            val generationId = recordImport(user, start.imported) ?: return
            databases.requireDerived { Pass(user, it).endGeneration(start, generationId) }
        }
        databases.requireDerived { Pass(user, it).catchUp() }
    }

    // A derived.db that holds a finished import says so to the new user.db, so that its loss is noticed.
    private suspend fun recordImport(
        user: UserDatabase,
        imported: Boolean,
    ): String? =
        user.withWriteTransaction {
            val info = user.dao().info() ?: return@withWriteTransaction null
            if (imported && info.importedAt == null) user.dao().putInfo(info.copy(importedAt = clock.nowMs()))
            info.generationId
        }

    /** What a new generation was placed by. */
    private class Start(
        val lastChange: Long,
        val anyAbroad: Boolean,
        val imported: Boolean,
    )

    // One turn at derived.db, inside the turn at user.db that [user] was handed to.
    @Suppress("TooManyFunctions") // One for each step of one job.
    private inner class Pass(
        private val user: UserDatabase,
        private val derived: DerivedDatabase,
    ) {
        suspend fun catchUp() {
            val anyAbroad = anyAbroad()
            val decisions = user.snapshot(anyAbroad)
            if (derived.dao().state(SyncKey.ANY_ABROAD) != anyAbroad.toString()) placeAllAgain(decisions)
            applyChanges(decisions)
        }

        // Not known leaves the last known answer in force, also one a pass was placing with; with none, false.
        suspend fun anyAbroad(): Boolean =
            sims.anyAbroad()
                ?: (derived.dao().state(SyncKey.ANY_ABROAD)?.removePrefix(PASS_PENDING) == true.toString())

        // Every row, with no act of the person behind it: nothing that is showing moves to Spam (RULE-51). The
        // answer is stored as pending first, so that after a death inside every row is placed again.
        suspend fun placeAllAgain(decisions: DecisionSnapshot) {
            derived.dao().putState(SyncKey.ANY_ABROAD, PASS_PENDING + decisions.anyAbroad)
            val applied = appliedChange()
            placePages(decisions, holdAt = applied) { derived.dao().allRows(it, PAGE) }
            derived.dao().putState(SyncKey.ANY_ABROAD, decisions.anyAbroad.toString())
        }

        private suspend fun appliedChange(): Long = derived.dao().state(SyncKey.APPLIED_CHANGE)?.toLongOrNull() ?: 0

        // Null when derived.db is of this user.db already. Else user.db is new or was replaced: the numbers and
        // rule ids that derived.db holds are of another file, and every row is placed.
        suspend fun startGeneration(generationId: String): Start? {
            if (derived.dao().state(SyncKey.GENERATION_ID) == generationId) return null
            val anyAbroad = anyAbroad()
            derived.dao().resetGeneration()
            val start = user.snapshot(anyAbroad)
            placeEvery(start)
            return Start(start.lastChange, anyAbroad, derived.dao().state(SyncKey.IMPORT_FINISHED) != null)
        }

        suspend fun endGeneration(
            start: Start,
            generationId: String,
        ) = derived.withWriteTransaction {
            derived.dao().putState(SyncKey.APPLIED_CHANGE, start.lastChange.toString())
            derived.dao().putState(SyncKey.ANY_ABROAD, start.anyAbroad.toString())
            derived.dao().putState(SyncKey.GENERATION_ID, generationId)
        }

        private suspend fun applyChanges(decisions: DecisionSnapshot) {
            var applied = appliedChange()
            while (applied < decisions.lastChange) {
                // A number whose rows were all changed again since has nothing left to do.
                val next =
                    user
                        .dao()
                        .nextChangeAfter(applied)
                        ?.takeIf { it <= decisions.lastChange }
                if (next != null) apply(next, decisions)
                applied = next ?: decisions.lastChange
                derived.dao().putState(SyncKey.APPLIED_CHANGE, applied.toString())
            }
        }

        // Chat decisions place nothing: a list reads them beside the rows.
        private suspend fun apply(
            change: Long,
            decisions: DecisionSnapshot,
        ) {
            applyNotes(change, decisions)
            val spamRules = user.dao().spamRulesChangedAt(change)
            val senders =
                user.dao().sendersChangedAt(change).map { it.senderKey } +
                    user.dao().correctionsChangedAt(change).map { it.senderKey } +
                    spamRules.filter { it.ruleType == SpamRuleType.SENDER }.map { it.value }
            senders.distinct().forEach { key ->
                placePages(decisions) { derived.dao().rowsWithSender(key, it, PAGE) }
            }
            if (spamRules.any { it.ruleType == SpamRuleType.WORDS }) {
                placePages(decisions) { derived.dao().rowsWithWordRules(it, PAGE) }
            }
        }

        private suspend fun applyNotes(
            change: Long,
            decisions: DecisionSnapshot,
        ) {
            var after = 0L
            do {
                val notes = user.dao().notesChangedAt(change, after, PAGE)
                notes.groupBy { it.kind }.forEach { (kind, ofKind) ->
                    val ids = ofKind.mapNotNull { it.providerId }
                    if (ids.isNotEmpty()) placeRows(derived.dao().rowsAt(kind, ids), decisions)
                }
                after = notes.lastOrNull()?.id ?: after
            } while (notes.size == PAGE)
        }

        private suspend fun placeEvery(decisions: DecisionSnapshot) =
            placePages(decisions) { derived.dao().allRows(it, PAGE) }

        private suspend fun placePages(
            decisions: DecisionSnapshot,
            holdAt: Long? = null,
            page: suspend (afterRow: Long) -> List<MessageRow>,
        ) {
            var after = 0L
            do {
                val rows = page(after)
                placeRows(rows, decisions, holdAt)
                after = rows.lastOrNull()?.rowId ?: after
            } while (rows.size == PAGE)
        }

        // At most one page, in one transaction. [holdAt] is set in a pass that no act asked for.
        private suspend fun placeRows(
            rows: List<MessageRow>,
            decisions: DecisionSnapshot,
            holdAt: Long? = null,
        ) {
            if (rows.isEmpty()) return
            val notes =
                rows.groupBy { it.kind }.flatMap { (kind, ofKind) ->
                    user.dao().notesAt(kind, ofKind.map { it.providerId })
                }
            val byMessage = notes.associateBy { it.kind to it.providerId }
            databases.requireUserThere()
            derived.withWriteTransaction {
                rows.forEach { row ->
                    val note = byMessage[row.kind to row.providerId]
                    if (holdAt != null && row.ruleCategory != null && row.placement.isShowing) {
                        keepShowing(row, maxOf(row.heldSeq, holdAt), note, decisions)
                    } else {
                        write(row, place(row, note, decisions))
                    }
                }
            }
        }

        // One that would still go to Spam, by a change that is not applied yet, is left to that change.
        private suspend fun keepShowing(
            row: MessageRow,
            heldSeq: Long,
            note: MessageDecisionRow?,
            decisions: DecisionSnapshot,
        ) {
            val effect = placeHeld(row, heldSeq, note, decisions)
            if (effect.placement == MessagePlace.SPAM) return
            write(row, effect)
            if (effect.placement.isShowing) derived.dao().updateHeld(row.rowId, heldSeq)
        }

        private suspend fun write(
            row: MessageRow,
            effect: Effect,
        ) {
            derived.dao().updatePlacement(
                row.rowId,
                effect.category,
                effect.reason,
                effect.placement,
                warningsText(effect.warnings),
            )
        }
    }
}

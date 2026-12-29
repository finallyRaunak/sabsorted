// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDatabase

/** Rows or notes read and written at a time. */
internal const val PAGE = 500

/**
 * Brings the placement columns of derived.db up to the person's decisions in user.db (DATA-11). Doing a
 * change twice is harmless, so a death at any point only means it is done again.
 */
@Suppress("TooManyFunctions") // One for each step of one job.
class CatchUp(
    private val user: UserDatabase,
    private val derived: DerivedDatabase,
    private val lock: WriterLock,
    private val sims: SimCards,
    private val clock: PhoneClock,
) {
    suspend fun run() = lock.withLock { runLocked() }

    /** For a caller that holds the lock. */
    suspend fun runLocked() {
        val info = user.dao().info() ?: return
        val anyAbroad = sims.anyAbroad()
        if (derived.dao().state(SyncKey.GENERATION_ID) != info.generationId) startGeneration(anyAbroad)
        val decisions = user.snapshot(anyAbroad)
        if (derived.dao().state(SyncKey.ANY_ABROAD) != anyAbroad.toString()) {
            placeEvery(decisions)
            derived.dao().putState(SyncKey.ANY_ABROAD, anyAbroad.toString())
        }
        applyChanges(decisions)
    }

    suspend fun recomputeAll() = lock.withLock { placeEvery(user.snapshot(sims.anyAbroad())) }

    // user.db is new or was replaced: the numbers and rule ids that derived.db holds are of another file.
    private suspend fun startGeneration(anyAbroad: Boolean) {
        derived.dao().resetGeneration()
        val start = user.snapshot(anyAbroad)
        placeEvery(start)
        val generationId = recordImport() ?: return
        derived.withWriteTransaction {
            derived.dao().putState(SyncKey.APPLIED_CHANGE, start.lastChange.toString())
            derived.dao().putState(SyncKey.ANY_ABROAD, anyAbroad.toString())
            derived.dao().putState(SyncKey.GENERATION_ID, generationId)
        }
    }

    // A derived.db that holds a finished import says so to the new user.db, so that its loss is noticed.
    private suspend fun recordImport(): String? {
        val imported = derived.dao().state(SyncKey.IMPORT_FINISHED) != null
        return user.withWriteTransaction {
            val info = user.dao().info() ?: return@withWriteTransaction null
            if (imported && info.importedAt == null) user.dao().putInfo(info.copy(importedAt = clock.nowMs()))
            info.generationId
        }
    }

    private suspend fun applyChanges(decisions: DecisionSnapshot) {
        var applied = derived.dao().state(SyncKey.APPLIED_CHANGE)?.toLongOrNull() ?: 0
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
        page: suspend (afterRow: Long) -> List<MessageRow>,
    ) {
        var after = 0L
        do {
            val rows = page(after)
            placeRows(rows, decisions)
            after = rows.lastOrNull()?.rowId ?: after
        } while (rows.size == PAGE)
    }

    // At most one page, in one transaction.
    private suspend fun placeRows(
        rows: List<MessageRow>,
        decisions: DecisionSnapshot,
    ) {
        if (rows.isEmpty()) return
        val notes =
            rows.groupBy { it.kind }.flatMap { (kind, ofKind) ->
                user.dao().notesAt(kind, ofKind.map { it.providerId })
            }
        val byMessage = notes.associateBy { it.kind to it.providerId }
        derived.withWriteTransaction {
            rows.forEach { row ->
                val effect = place(row, byMessage[row.kind to row.providerId], decisions)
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
}

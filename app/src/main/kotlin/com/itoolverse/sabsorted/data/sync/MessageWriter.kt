// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isLocalNumber
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.mayBeUnread
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import java.util.concurrent.atomic.AtomicBoolean

enum class Origin { IMPORT, NEW, REBUILD }

enum class WriteResult {
    WRITTEN,

    /**
     * Written, but the archive marks of a chat could not all be cleared, as the store did not answer. Write the
     * same messages again at the next run.
     */
    UNARCHIVE_PENDING,

    /** Nothing was written. */
    NO_ACCESS,

    /** Nothing was written to derived.db: the store or user.db did not answer. */
    FAILED,
}

/**
 * Writes pages of messages to derived.db. Sorting happens outside [lock]; inside it the page is checked
 * against the store, notes are matched to it, and the rows are written with the person's decisions applied.
 */
@Suppress("LongParameterList") // What it reads, writes and asks.
class MessageWriter(
    private val user: UserDatabase,
    private val derived: DerivedDatabase,
    private val store: MessageStore,
    private val access: SmsAccess,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
    private val decisionWriter: DecisionWriter,
    private val sorting: MessageSorting,
    private val countries: Countries,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
) {
    private val matcher = NoteMatcher(store, ownNumbers, formatter)

    /**
     * [messages]: at most 500, as just read from the store. [state] is saved with their rows, in one
     * transaction. A failure of either database is thrown.
     */
    suspend fun write(
        messages: List<StoredMessage>,
        origin: Origin,
        state: Map<SyncKey, String> = emptyMap(),
    ): WriteResult {
        require(messages.size <= PAGE) { "A page is at most $PAGE messages" }
        var page = messages.distinctBy { it.ref }
        val readAgain = AtomicBoolean(true)
        var attempt: Attempt
        do {
            attempt = attempt(page, origin, state, readAgain)
            page = attempt.again
        } while (attempt.result == null)
        return checkNotNull(attempt.result)
    }

    // Sorts the page without the lock, then writes it under it.
    private suspend fun attempt(
        page: List<StoredMessage>,
        origin: Origin,
        state: Map<SyncKey, String>,
        readAgain: AtomicBoolean,
    ): Attempt {
        if (!access.isReady()) return Attempt(WriteResult.NO_ACCESS)
        val marks = derived.dao().staleMarks()
        val before = derived.rowsOf(page)
        // Sorting asks only for the word rules, so whether a SIM is abroad is left open here.
        val seen = user.snapshot(anyAbroad = false)
        val sims = countries.remembering()
        val run = SortRun(marks, origin == Origin.IMPORT, sims, readAgain)
        val sorted = sorting.sort(page, seen, before, run)
        val taken = Taken(page, sorted, before, marks, seen.wordRulesSeq, sims)
        // The store is asked for the notes here, so that nobody waits for that at the lock.
        return if (matcher.plan(user.dao(), taken.told, taken.memory, mayAsk = true) == Planned.Silent) {
            Attempt(if (access.isReady()) WriteResult.FAILED else WriteResult.NO_ACCESS)
        } else {
            written(taken, origin, state)
        }
    }

    // Archive marks go before any row of an arrival is written: after a death in between, the message still
    // has no row and is written again, or the chat is already whole. Outside the lock, as the store is asked
    // about every marked message; the catch-up under the lock places what was cleared.
    private suspend fun written(
        taken: Taken,
        origin: Origin,
        state: Map<SyncKey, String>,
    ): Attempt {
        val cleared = origin != Origin.NEW || unarchived(taken)
        val attempt = lock.withLock { locked(taken, state) }
        val pending = !cleared && attempt.result == WriteResult.WRITTEN
        return if (pending) Attempt(WriteResult.UNARCHIVE_PENDING) else attempt
    }

    private suspend fun unarchived(taken: Taken): Boolean {
        var complete = true
        arrivedIn(taken, ownNumbers()).forEach { (chatKey, newestMs) ->
            if (!decisionWriter.unarchive(chatKey, newestMs)) complete = false
        }
        return complete
    }

    /** The next import reads contacts and written-to numbers anew. */
    suspend fun importEnded() = sorting.forgetSenders()

    @Suppress("ReturnCount") // Each early answer leaves the page unwritten.
    private suspend fun locked(
        taken: Taken,
        state: Map<SyncKey, String>,
    ): Attempt {
        if (!access.isReady()) return Attempt(WriteResult.NO_ACCESS)
        catchUp.runLocked()
        if (user.dao().info() == null) return Attempt(WriteResult.FAILED)
        val own = ownNumbers()
        val told = taken.told
        val check = PageCheck(store, own, taken.before, derived.rowsOf(taken.page))
        check.changed(told, notesAt(taken.page.map { it.ref }))?.let { return it }
        val plan =
            when (val planned = matcher.plan(user.dao(), told, taken.memory, mayAsk = false)) {
                is Planned.Ready -> planned.plan

                // A note was written since: read what it asks for, without the lock.
                Planned.Unread -> return Attempt(again = taken.page)

                Planned.Silent -> return Attempt(WriteResult.FAILED)
            }
        val changed = writeNotes(plan, taken, state)
        if (changed) catchUp.runLocked()
        // The answer the rows around this page were placed by. Anything else means a pass is not finished.
        val anyAbroad =
            derived.dao().state(SyncKey.ANY_ABROAD)?.toBooleanStrictOrNull() ?: return Attempt(WriteResult.FAILED)
        val decisions = user.snapshot(anyAbroad)
        if (decisions.wordRulesSeq > taken.wordRulesSeq) return Attempt(again = taken.page)
        writeRows(taken, decisions, state)
        return Attempt(WriteResult.WRITTEN)
    }

    // T1 on user.db: the notes of the page, their countries, and when the import that ends here was.
    private suspend fun writeNotes(
        plan: NotePlan,
        taken: Taken,
        state: Map<SyncKey, String>,
    ): Boolean {
        val told = taken.told
        val countryOfSim = simCountries(taken)
        val own = ownNumbers()
        return user.withWriteTransaction {
            val info = checkNotNull(user.dao().info()) { "user.db has no information row" }
            val writes = NoteWrites(user.dao(), info.lastChange + 1, clock.nowMs())
            writes.apply(plan)
            val notes = notesAt(told.map { it.message.ref })
            told.forEach { one ->
                val note = writes.reprint(one, notes[one.message.ref], own)
                val country = countryOfSim[one.message.ref] ?: return@forEach
                writes.recordCountry(one, note, country)
            }
            val imported = SyncKey.IMPORT_FINISHED in state && info.importedAt == null
            if (writes.wrote || imported) {
                user.dao().putInfo(
                    info.copy(
                        lastChange = if (writes.wrote) info.lastChange + 1 else info.lastChange,
                        importedAt = if (imported) clock.nowMs() else info.importedAt,
                    ),
                )
            }
            writes.wrote
        }
    }

    // The chats in which these arrived, with the date of the newest. A message the person archived since it
    // arrived brings nothing back, so that writing it once more does not undo that.
    private suspend fun arrivedIn(
        taken: Taken,
        own: OwnNumbers,
    ): Map<String, Long> {
        if (user.dao().archivedNotes(0, 1).isEmpty()) return emptyMap()
        val notes = notesAt(taken.page.map { it.ref })
        val keys = KeyMaker(formatter, own)

        fun noteOf(one: Told) = notes[one.message.ref]?.takeIf { isPrintOf(it.exactPrint, one.message, own) }
        val newest = mutableMapOf<String, Long>()
        taken.told
            .filter { it.message.box != MessageBox.DRAFT && noteOf(it)?.archivedAt == null }
            .forEach { one ->
                val country = noteOf(one)?.country ?: taken.sims.ofSim(one.message.subId)
                newest.merge(keys.chatKey(one.message, country), one.message.dateMs, ::maxOf)
            }
        return newest
    }

    // T2 on derived.db.
    private suspend fun writeRows(
        taken: Taken,
        decisions: DecisionSnapshot,
        state: Map<SyncKey, String>,
    ) {
        val page = taken.page
        val notes = notesAt(page.map { it.ref })
        val ofSim = page.map { it.subId }.distinct().associateWith { taken.sims.ofSim(it) }
        val own = ownNumbers()
        val keys = KeyMaker(formatter, own)
        derived.withWriteTransaction {
            val old = derived.rowsOf(page)
            val markedStale = derived.dao().staleMarks() != taken.staleMarks
            page.zip(taken.sorted).forEach { (message, one) ->
                val ref = message.ref
                val facts = one.factsOver(taken.before[ref], old[ref])
                // Only the note of exactly this message.
                val note = notes[ref]?.takeIf { it.exactPrint == facts.exactPrint }
                val country = note?.country ?: ofSim[message.subId]
                val isOfOld =
                    old[ref]?.let { isPrintOf(it.exactPrint, message, own) || message.mayBeUnread(it.dateMs) } == true
                val source = RowSource(facts, old[ref], markedStale, note, country, isOfOld)
                derived.dao().save(rowFor(message, source, keys, decisions), old[ref], one)
            }
            state.forEach { (key, value) -> derived.dao().putState(key, value) }
        }
    }

    private suspend fun notesAt(refs: List<MessageRef>): Map<MessageRef, MessageDecisionRow> =
        refs
            .groupBy { it.kind }
            .flatMap { (kind, ofKind) -> user.dao().notesAt(kind, ofKind.map { it.id }) }
            .associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }
}

// For messages with a number written without a country code: the SIM's country, where it can be known.
private suspend fun simCountries(taken: Taken): Map<MessageRef, String> =
    taken.page
        .filter { message -> message.parties.any { isLocalNumber(it.address) } }
        .mapNotNull { message -> taken.sims.ofSim(message.subId)?.let { message.ref to it } }
        .toMap()

/** A page as it was taken up, before the lock. */
private class Taken(
    val page: List<StoredMessage>,
    val sorted: List<SortedMessage>,
    val before: Map<MessageRef, MessageRow>,
    val staleMarks: Long,
    val wordRulesSeq: Long,
    val sims: CountryOfSim,
) {
    val told = page.zip(sorted) { message, one -> Told(message, one.facts.exactPrint, one.facts.fingerprint) }
    val memory = StoreMemory()
}

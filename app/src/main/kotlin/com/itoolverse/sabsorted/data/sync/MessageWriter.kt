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
import com.itoolverse.sabsorted.data.derived.ExtractedValueRow
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isLocalNumber
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase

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

/** What one hold of the lock came to: a result, or the messages to sort again. */
private class Attempt(
    val result: WriteResult? = null,
    val again: List<StoredMessage> = emptyList(),
)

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
        while (true) {
            if (!access.isReady()) return WriteResult.NO_ACCESS
            val before = rowsOf(page)
            val lastKnown = derived.dao().state(SyncKey.ANY_ABROAD)?.endsWith(true.toString()) == true
            val seen = user.snapshot(lastKnown)
            val sorted = sorting.sort(page, seen, before)
            val attempt = lock.withLock { locked(page, sorted, before, seen.wordRulesSeq, origin, state) }
            attempt.result?.let { return it }
            page = attempt.again
        }
    }

    @Suppress("LongParameterList", "ReturnCount") // Each early answer leaves the page unwritten.
    private suspend fun locked(
        page: List<StoredMessage>,
        sorted: List<SortedMessage>,
        before: Map<MessageRef, MessageRow>,
        wordRulesSeq: Long,
        origin: Origin,
        state: Map<SyncKey, String>,
    ): Attempt {
        if (!access.isReady()) return Attempt(WriteResult.NO_ACCESS)
        catchUp.runLocked()
        if (user.dao().info() == null) return Attempt(WriteResult.FAILED)
        val own = ownNumbers()
        val told = page.zip(sorted) { message, one -> Told(message, one.facts.exactPrint, one.facts.fingerprint) }
        changedSince(told, before, own)?.let { return it }
        val plan = matcher.plan(user.dao(), told) ?: return Attempt(WriteResult.FAILED)
        var changed = writeNotes(plan, told, state)
        var pending = false
        if (origin == Origin.NEW) {
            for (chatKey in arrivedIn(told, own)) {
                changed = true
                if (!decisionWriter.unarchive(chatKey)) pending = true
            }
        }
        if (changed) catchUp.runLocked()
        // The answer the rows around this page were placed by. Anything else means a pass is not finished.
        val anyAbroad =
            derived.dao().state(SyncKey.ANY_ABROAD)?.toBooleanStrictOrNull() ?: return Attempt(WriteResult.FAILED)
        val decisions = user.snapshot(anyAbroad)
        if (decisions.wordRulesSeq > wordRulesSeq) return Attempt(again = page)
        writeRows(page, sorted, before, decisions, state)
        return Attempt(if (pending) WriteResult.UNARCHIVE_PENDING else WriteResult.WRITTEN)
    }

    // The page was read before the lock was taken. Where a row or a note says that an id may hold another
    // message by now, the store is asked, so that nothing stale is written or takes a note away.
    private suspend fun changedSince(
        told: List<Told>,
        before: Map<MessageRef, MessageRow>,
        own: OwnNumbers,
    ): Attempt? {
        val now = rowsOf(told.map { it.message })
        val notes = notesAt(told.map { it.message.ref })
        val doubted =
            told.filter { one ->
                val ref = one.message.ref
                val note = notes[ref]
                val row = now[ref]
                before[ref]?.exactPrint != row?.exactPrint ||
                    (row != null && row.exactPrint != one.exactPrint) ||
                    (note != null && note.exactPrint != one.exactPrint)
            }
        if (doubted.isEmpty()) return null
        val answer = store.read(doubted.map { it.message.ref })
        if (answer !is StoreAnswer.Rows) {
            val result = if (answer is StoreAnswer.NoAccess) WriteResult.NO_ACCESS else WriteResult.FAILED
            return Attempt(result)
        }
        val stored = answer.value.associateBy { it.ref }
        // Gone or another message now; also one whose row went, which has to be sorted anew.
        val stale =
            doubted
                .filter { one ->
                    val ref = one.message.ref
                    val fresh = stored[ref]
                    fresh == null ||
                        printsOf(fresh, own).exact != one.exactPrint ||
                        (before[ref] != null && now[ref] == null)
                }.mapTo(mutableSetOf()) { it.message.ref }
        if (stale.isEmpty()) return null
        return Attempt(again = told.mapNotNull { if (it.message.ref in stale) stored[it.message.ref] else it.message })
    }

    // T1 on user.db: the notes of the page, their countries, and when the import that ends here was.
    private suspend fun writeNotes(
        plan: NotePlan,
        told: List<Told>,
        state: Map<SyncKey, String>,
    ): Boolean {
        val countryOfSim = simCountries(told)
        return user.withWriteTransaction {
            val info = checkNotNull(user.dao().info()) { "user.db has no information row" }
            val writes = NoteWrites(user.dao(), info.lastChange + 1, clock.nowMs())
            writes.apply(plan)
            val notes = notesAt(told.map { it.message.ref })
            told.forEach { one ->
                val country = countryOfSim[one.message.ref] ?: return@forEach
                writes.recordCountry(one, notes[one.message.ref], country)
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

    // For messages with a number written without a country code: the SIM's country, where it can be known.
    private suspend fun simCountries(told: List<Told>): Map<MessageRef, String> {
        val bySim = mutableMapOf<Int?, String?>()
        return told
            .filter { one -> one.message.parties.any { isLocalNumber(it.address) } }
            .mapNotNull { one ->
                val simId = one.message.subId
                bySim.getOrPut(simId) { countries.ofSim(simId) }?.let { one.message.ref to it }
            }.toMap()
    }

    // The chats in which these arrived. A message the person archived since it arrived brings nothing back,
    // so that writing it once more does not undo that.
    private suspend fun arrivedIn(
        told: List<Told>,
        own: OwnNumbers,
    ): List<String> {
        if (user.dao().archivedNotes(0, 1).isEmpty()) return emptyList()
        val notes = notesAt(told.map { it.message.ref })
        val keys = KeyMaker(formatter, own)

        fun noteOf(one: Told) = notes[one.message.ref]?.takeIf { it.exactPrint == one.exactPrint }
        return told
            .filter { it.message.box != MessageBox.DRAFT && noteOf(it)?.archivedAt == null }
            .map { one ->
                val country = noteOf(one)?.country ?: countries.ofSim(one.message.subId)
                keys.chatKey(one.message, country)
            }.distinct()
    }

    // T2 on derived.db. The old rows are read inside it, so that a row marked stale until now stays stale.
    @Suppress("LongParameterList") // All that a page is written from.
    private suspend fun writeRows(
        page: List<StoredMessage>,
        sorted: List<SortedMessage>,
        before: Map<MessageRef, MessageRow>,
        decisions: DecisionSnapshot,
        state: Map<SyncKey, String>,
    ) {
        val notes = notesAt(page.map { it.ref })
        val ofSim = page.map { it.subId }.distinct().associateWith { countries.ofSim(it) }
        val keys = KeyMaker(formatter, ownNumbers())
        derived.withWriteTransaction {
            val old = rowsOf(page)
            page.zip(sorted).forEach { (message, one) ->
                val ref = message.ref
                val was = before[ref]
                // Only the note of exactly this message.
                val note = notes[ref]?.takeIf { it.exactPrint == one.facts.exactPrint }
                val source =
                    RowSource(
                        facts = one.facts,
                        old = old[ref],
                        markedStale = was != null && (old[ref]?.ruleVersion ?: 0) < was.ruleVersion,
                        note = note,
                        country = note?.country ?: ofSim[message.subId],
                    )
                save(rowFor(message, source, keys, decisions), old[ref], one)
            }
            state.forEach { (key, value) -> derived.dao().putState(key, value) }
        }
    }

    private suspend fun save(
        row: MessageRow,
        old: MessageRow?,
        sorted: SortedMessage,
    ) {
        val dao = derived.dao()
        val rowId =
            if (old == null) {
                dao.insertRow(row)
            } else {
                dao.updateRow(row)
                old.rowId
            }
        val values = sorted.values
        val search = sorted.search
        if (values == null || search == null) return
        if (old != null) {
            dao.deleteValues(listOf(rowId))
            // Words of another message leave the index file only when it is cleaned (DATA-25).
            if (old.exactPrint != row.exactPrint) dao.putState(SyncKey.INDEX_CLEANUP_DUE, true.toString())
        }
        dao.putValues(values.map { it.at(rowId) })
        dao.putSearch(listOf(SearchRow(rowId, search.body, search.sender, search.extra)))
    }

    private fun ExtractedValueRow.at(rowId: Long) =
        ExtractedValueRow(rowId, name, position, textValue, numberValue, timeMs, expiresAt)

    private suspend fun rowsOf(page: List<StoredMessage>): Map<MessageRef, MessageRow> =
        page
            .groupBy { it.ref.kind }
            .flatMap { (kind, ofKind) -> derived.dao().rowsAt(kind, ofKind.map { it.ref.id }) }
            .associateBy { MessageRef(it.kind, it.providerId) }

    private suspend fun notesAt(refs: List<MessageRef>): Map<MessageRef, MessageDecisionRow> =
        refs
            .groupBy { it.kind }
            .flatMap { (kind, ofKind) -> user.dao().notesAt(kind, ofKind.map { it.id }) }
            .associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }
}

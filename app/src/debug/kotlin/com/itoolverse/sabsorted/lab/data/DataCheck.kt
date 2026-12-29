// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Whether derived.db and the lists fit Android's store and user.db. It writes nothing and holds the text of
// at most one page. What it cannot read is counted, never taken as fitting.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

private const val PAGE = 500
private const val FEW_WITHOUT_ROW = 50

/** Every count that must be 0 for all to fit. */
internal val FAULTS =
    listOf(
        "unread",
        "listUnread",
        "messagesWithoutRow",
        "rowsWithoutMessage",
        "rowsDoubled",
        "dateDiffers",
        "boxDiffers",
        "readDiffers",
        "threadDiffers",
        "printDiffers",
        "oldVersion",
        "placeDiffers",
        "shownValuesDiffer",
        "decisionsNotApplied",
        "notesNotOfTheirRow",
        "changesNotApplied",
        "generationDiffers",
        "importUnfinished",
        "messagesInNoList",
        "messagesInTwoLists",
        "listedWithoutMessage",
        "listPlaceDiffers",
        "chatsInTwoLists",
    )

internal class CheckResult(
    val numbers: Map<String, Long>,
    /** Where the lists show each message and with what, as [shownLine] writes it, sorted. Ids and states only. */
    val listed: List<String>,
) {
    val faults: Long get() = FAULTS.sumOf { numbers[it] ?: 0 }
    val fits: Boolean get() = faults == 0L
}

internal fun MessageRef.short() = kind.name.first().lowercase() + id

@Suppress("LongParameterList") // What it compares.
internal class DataCheck(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    private val raw: RawStore,
    private val lists: ListReader,
    private val sims: SimCards,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val ruleVersion: Int,
) {
    private val numbers = LinkedHashMap<String, Long>()

    private fun add(
        name: String,
        count: Int = 1,
    ) {
        numbers[name] = (numbers[name] ?: 0) + count
    }

    suspend fun run(): CheckResult {
        numbers.clear()
        FAULTS.forEach { numbers[it] = 0 }
        val messages = raw.messages()
        if (messages == null) add("unread")
        val info = databases.user { it.dao().info() }
        val decisions = if (info == null) null else readDecisions()
        if (decisions == null) add("unread")
        var listed = emptyList<String>()
        val held = HeldBy.of(databases) ?: HeldBy(emptySet()).also { add("unread") }
        if (messages != null) {
            numbers["messagesInStore"] = messages.size.toLong()
            numbers["drafts"] = messages.count { it.box == MessageBox.DRAFT }.toLong()
            val count = (store.count() as? StoreAnswer.Rows)?.value
            if (count == null) add("unread")
            numbers["storeCountOfTheApp"] = count?.toLong() ?: -1
            val places = decisions?.let { compareRows(messages, it, held) }.orEmpty()
            walkRows(messages.mapTo(HashSet()) { it.ref })
            listed = compareLists(messages, places)
        }
        if (info != null) checkState(info)
        DecisionsCheck(databases, numbers).run()
        return CheckResult(numbers, listed)
    }

    private suspend fun readDecisions(): DecisionSnapshot? {
        val lastAbroad = databases.derived { it.dao().state(SyncKey.ANY_ABROAD) }
        val anyAbroad = sims.anyAbroad() ?: (lastAbroad == true.toString())
        return databases.user { it.snapshot(anyAbroad) }
    }

    // Returns where each message with a row belongs by user.db.
    private suspend fun compareRows(
        messages: List<RawMessage>,
        decisions: DecisionSnapshot,
        held: HeldBy,
    ): Map<MessageRef, Expected> {
        val places = HashMap<MessageRef, Expected>()
        val compare = RowCompare(decisions, ownNumbers(), ruleVersion, numbers)
        messages.chunked(PAGE).forEach { comparePage(it, compare, held, places) }
        return places
    }

    private suspend fun comparePage(
        page: List<RawMessage>,
        compare: RowCompare,
        held: HeldBy,
        places: MutableMap<MessageRef, Expected>,
    ) {
        val refs = page.map { it.ref }
        val byKind = refs.groupBy({ it.kind }, { it.id })
        val rows = databases.derived { derived -> byKind.flatMap { (kind, ids) -> derived.dao().rowsAt(kind, ids) } }
        val notes = databases.user { user -> byKind.flatMap { (kind, ids) -> user.dao().notesAt(kind, ids) } }
        val answer = (store.read(refs) as? StoreAnswer.Rows)?.value
        if (rows == null || notes == null || answer == null) {
            add("unread", page.size)
            return
        }
        val rowAt = rows.associateBy { MessageRef(it.kind, it.providerId) }
        val noteAt = notes.associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }
        val read = answer.associateBy { it.ref }
        page.forEach { one ->
            val row = rowAt[one.ref]
            if (row == null) {
                add("messagesWithoutRow")
            } else {
                val message = read[one.ref]
                if (message == null) add("unread")
                val note = noteAt[one.ref]
                val place = compare.compare(one, message, row, note)
                places[one.ref] = Expected(place, held.shown(row, ownNote(row, note)))
            }
        }
    }

    private suspend fun walkRows(inStore: Set<MessageRef>) {
        val seen = HashSet<MessageRef>()
        var after = 0L
        var total = 0
        do {
            val rows: List<MessageRow>? = databases.derived { it.dao().allRows(after, PAGE) }
            if (rows == null) {
                add("unread")
                return
            }
            rows.forEach {
                val ref = MessageRef(it.kind, it.providerId)
                if (!seen.add(ref)) add("rowsDoubled")
                if (ref !in inStore) add("rowsWithoutMessage")
            }
            total += rows.size
            after = rows.lastOrNull()?.rowId ?: after
        } while (rows.size == PAGE)
        numbers["rows"] = total.toLong()
    }

    private suspend fun compareLists(
        messages: List<RawMessage>,
        places: Map<MessageRef, Expected>,
    ): List<String> {
        // A chat's screen reads every message without a row, once for each chat.
        val read = lists.read(everyChat = numbers.getValue("messagesWithoutRow") <= FEW_WITHOUT_ROW)
        add("listUnread", read.failed)
        add("chatsInTwoLists", read.chatsInTwoLists)
        val found = HashMap<MessageRef, MutableList<MessagePlace>>()
        read.places.forEach { (place, refs) -> refs.forEach { found.getOrPut(it) { mutableListOf() } += place } }
        // A draft is in no list.
        val expected = messages.filter { it.box != MessageBox.DRAFT }.mapTo(HashSet()) { it.ref }
        add("messagesInNoList", expected.count { it !in found })
        add("messagesInTwoLists", found.count { it.value.size > 1 })
        add("listedWithoutMessage", found.keys.count { it !in expected })
        add("listPlaceDiffers", found.count { (ref, at) -> places[ref]?.let { it.place !in at } == true })
        MessagePlace.entries.forEach {
            numbers["in" + it.name] =
                read.places[it]
                    .orEmpty()
                    .size
                    .toLong()
        }
        return found
            .flatMap { (ref, at) ->
                // A list says of its own what it shows as not yet sorted, whatever the row holds.
                val shown = places[ref]?.shown?.let { if (ref in read.unsorted) it.withoutCategory() else it }
                at.map { shownLine(it, ref, shown) }
            }.sorted()
    }

    private suspend fun checkState(info: DbInfoRow) {
        val state =
            databases.derived {
                listOf(
                    SyncKey.APPLIED_CHANGE,
                    SyncKey.GENERATION_ID,
                    SyncKey.IMPORT_FINISHED,
                    SyncKey.INDEX_CLEANUP_DUE,
                ).map { key -> it.dao().state(key) }
            }
        if (state == null) {
            add("unread")
            return
        }
        val applied = state[0]?.toLongOrNull() ?: 0
        val (generation, finished, cleanupDue) = state.drop(1)
        add("changesNotApplied", (info.lastChange - applied).toInt().coerceAtLeast(0))
        add("generationDiffers", if (generation == info.generationId) 0 else 1)
        add("importUnfinished", if (finished == null) 1 else 0)
        numbers["flagDerivedLost"] = if (info.derivedLostAt == null) 0 else 1
        numbers["flagIndexCleanupDue"] = if (cleanupDue == null) 0 else 1
    }
}

/** The note that is of exactly this row, if any. */
internal fun ownNote(
    row: MessageRow,
    note: MessageDecisionRow?,
) = note?.takeIf { it.exactPrint == row.exactPrint }

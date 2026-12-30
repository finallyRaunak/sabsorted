// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.Effect
import com.itoolverse.sabsorted.data.decisions.place
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.decisions.warningsFrom
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.textOf
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Tag
import kotlin.coroutines.cancellation.CancellationException

private const val PENDING_PASS = "pending:"

/** A message of a list. [message] is null for one that only settles the side of its chat. */
internal class ListEntry(
    val ref: MessageRef,
    val listDateMs: Long,
    val chatKey: String,
    val place: MessagePlace,
    val message: ShownMessage?,
)

private fun ShownMessage.asEntry() = ListEntry(handle.ref, listDateMs, chatKey, place, this)

/** What the lists read and ask. */
@Suppress("LongParameterList") // One for each thing of the outside.
internal class ListSources(
    val databases: DatabaseAccess,
    val store: MessageStore,
    val heads: StoreHeads,
    val sims: SimCards,
    val formatter: NumberFormatter,
    val countries: Countries,
    val ownNumbers: suspend () -> OwnNumbers,
    val nowMs: () -> Long,
)

/** What the index says of itself. */
private class IndexState(
    val generationId: String?,
    val anyAbroad: String?,
    val isComplete: Boolean,
)

/** The person's rules as they were when a page was asked for. */
private class Rules(
    /** Null when user.db cannot be read: then the rows say where their messages are. */
    val decisions: DecisionSnapshot?,
)

internal fun MessageRow.countsFor(
    dateMs: Long,
    box: MessageBox,
    threadId: Long?,
    partyMark: Long?,
) = isOfSame(dateMs, box, threadId, partyMark, this.dateMs, this.box, this.threadId, this.partyMark)

private fun MessageRow.countsFor(message: StoredMessage) =
    countsFor(message.dateMs, message.box, message.threadId, partyMarkOf(message.parties))

/** What the two databases say about some messages. Each part is empty when its database cannot be read. */
private class Known(
    val rows: Map<MessageRef, MessageRow>,
    val notes: Map<MessageRef, MessageDecisionRow>,
    val rules: Rules,
) {
    /** The note of exactly the message that [row] is of. */
    fun noteOf(row: MessageRow): MessageDecisionRow? {
        val note = notes[MessageRef(row.kind, row.providerId)]
        return note?.takeIf { it.exactPrint == row.exactPrint }
    }

    fun effect(
        row: MessageRow,
        note: MessageDecisionRow? = noteOf(row),
    ): Effect =
        rules.decisions?.let { place(row, note, it) }
            ?: Effect(row.category, row.reason, row.placement, warningsFrom(row.warnings))
}

/**
 * Lays what the databases hold over the messages of the store, for one pager. Text comes from the store alone.
 * A row counts for the message of its kind, id, date, box, thread, parties and exact print; any other message is shown
 * as not sorted, with the notes of exactly that message. Where a message is listed is worked out from the
 * decisions of now. The rules are read once for each page asked for, the notes with each batch of messages.
 */
internal class StoreOverlay(
    private val sources: ListSources,
    private val spec: ListSpec,
    /** Whether a message of this chat, listed then, can change nothing in the list any more. */
    private val isSettled: (chatKey: String, listDateMs: Long) -> Boolean = { _, _ -> false },
) {
    private val unrowed = Unrowed(sources, spec, isSettled)
    private var rules = Rules(null)
    private var userAnswered = false

    // Without an archived message every chat is in the inbox, wherever a message that is hidden now may turn up.
    private var mayBeArchived = true

    /** Whether nothing but the rows can say what the person hid. */
    val isBlind get() = rules.decisions == null

    /** To be called for each page asked for. Throws when this list cannot be worked out now. */
    suspend fun begin() {
        val state =
            readable {
                sources.databases.derived {
                    IndexState(
                        it.dao().state(SyncKey.GENERATION_ID),
                        it.dao().state(SyncKey.ANY_ABROAD),
                        it.dao().state(SyncKey.IMPORT_FINISHED) != null,
                    )
                }
            }
        // Without the index no message is sorted, and an empty tab would say that there is none.
        if (state == null && spec.category != null) throw ListUnavailable()
        // A key made with a country assumed is not acted on before the rows were placed for the SIMs of now.
        val placedFor = state?.anyAbroad.orEmpty()
        val anyAbroad =
            sources.sims.anyAbroad() == true ||
                placedFor == true.toString() ||
                placedFor.startsWith(PENDING_PASS)
        val decisions =
            readable { sources.databases.user { user -> user.snapshot(anyAbroad) { it == state?.generationId } } }
        // Without them the rows alone say what is hidden, and only of the messages that have one.
        val isShort = spec.isHiddenPlace && state?.isComplete != true
        val isNeeded = userAnswered || spec.starred || isShort
        if (decisions == null && isNeeded) throw ListUnavailable()
        userAnswered = userAnswered || decisions != null
        mayBeArchived =
            readable { sources.databases.user { it.dao().latestArchiveChange() != null } } != false
        rules = Rules(decisions)
    }

    /** What these messages of the store are to the list, in no set order. */
    suspend fun entries(all: List<MessageStub>): List<ListEntry> {
        // A draft is in no list, so it says nothing about its chat either.
        val stubs = all.filter { it.box != MessageBox.DRAFT }
        if (stubs.isEmpty()) return emptyList()
        val known = known(stubs.map { it.ref })
        val sides = mutableListOf<ListEntry>()
        val wanted = mutableListOf<MessageRef>()
        val bare = mutableListOf<MessageStub>()
        // These are told by their notes, whatever their parties.
        val isByNote = spec.starred || (spec.isBin && known.rules.decisions != null)
        val rows =
            stubs.associate { stub ->
                stub.ref to
                    known.rows[stub.ref]?.takeIf {
                        it.countsFor(stub.dateMs, stub.box, stub.threadId, stub.partyMark)
                    }
            }
        val moved = if (isByNote) emptySet() else otherParties(stubs, rows, known)
        stubs.forEach { stub ->
            val row = rows[stub.ref]?.takeUnless { stub.ref in moved }
            val effect = row?.let(known::effect)
            when (needOf(stub, row, effect, known)) {
                Need.READ -> {
                    if (row == null && !isByNote) bare += stub else wanted += stub.ref
                }

                Need.SIDE -> {
                    val counted = checkNotNull(row)
                    sides +=
                        ListEntry(stub.ref, counted.listDateMs, counted.chatKey, checkNotNull(effect).placement, null)
                }

                Need.SKIP -> {
                    Unit
                }
            }
        }
        return sides + read(wanted, bare, known)
    }

    // A row would leave these picture messages out, or settle their chat, by parties that the light columns
    // cannot check. Those that may have changed and are from or to others now are taken as without a row. A
    // message that is read whole anyway is checked there.
    private suspend fun otherParties(
        stubs: List<MessageStub>,
        rows: Map<MessageRef, MessageRow?>,
        known: Known,
    ): Set<MessageRef> {
        val now = sources.nowMs()
        val asked =
            stubs.mapNotNull { stub ->
                val row = rows[stub.ref]?.takeIf { it.kind == MessageKind.MMS && it.partyMark != null }
                row
                    ?.takeIf { mayBeOfOthers(stub, it, now) }
                    ?.takeIf { needOf(stub, it, known.effect(it), known) != Need.READ }
                    ?.let { stub.ref to it }
            }
        if (asked.isEmpty()) return emptySet()
        val marks = sources.heads.partyMarks()
        val untold = asked.map { it.first }.filterNot(marks::containsKey)
        if (untold.isNotEmpty()) {
            val answer = sources.store.readParties(untold) as? StoreAnswer.Rows
            answer?.value?.forEach { marks[it.ref] = partyMarkOf(it.parties) }
        }
        val moved = asked.filter { (ref, row) -> marks[ref] != row.partyMark }.map { it.first }
        sources.heads.moved += moved.filter(marks::containsKey)
        return moved.toSet()
    }

    private fun mayBeOfOthers(
        stub: MessageStub,
        row: MessageRow,
        now: Long,
    ) = stub.ref in sources.heads.moved || isAskedAfresh(stub.dateMs, stub.isRead, row.isRead, now)

    private fun needOf(
        stub: MessageStub,
        row: MessageRow?,
        effect: Effect?,
        known: Known,
    ): Need {
        val note = known.notes[stub.ref]
        if (!spec.isBin || known.rules.decisions == null) {
            return spec.needs(stub, row, effect, note) { mayBeArchived && !isSettled(it.chatKey, it.listDateMs) }
        }
        return if (note?.binAt != null) Need.READ else Need.SKIP
    }

    // [bare] have no row: a light read tells which of them are of the list.
    private suspend fun read(
        wanted: List<MessageRef>,
        bare: List<MessageStub>,
        known: Known,
    ): List<ListEntry> {
        val triage = unrowed.triage(bare, known.notes, known.rules.decisions)
        val first = whole(wanted + triage.first, known)
        val found = first.mapTo(HashSet()) { it.ref to it.chatKey }
        val older = triage.behind.filterNot { it.newest to it.chatKey in found }.flatMap { it.older }
        return triage.sides + first + whole(older, known)
    }

    private suspend fun whole(
        refs: List<MessageRef>,
        known: Known,
    ): List<ListEntry> {
        if (refs.isEmpty()) return emptyList()
        val answer = sources.store.read(refs)
        if (answer !is StoreAnswer.Rows) {
            sources.heads.kept.changed()
            throw ListUnavailable()
        }
        val own = sources.ownNumbers()
        return answer.value
            .filter { it.box != MessageBox.DRAFT }
            .map { shown(it, known, own) }
            .filter(spec::holds)
            .map { it.asEntry() }
    }

    private suspend fun shown(
        message: StoredMessage,
        known: Known,
        own: OwnNumbers,
    ): ShownMessage {
        val prints = printsOf(message, own)
        noteMoved(message, known.rows[message.ref])
        val indexed =
            known.rows[message.ref]?.takeIf { it.countsFor(message) && isPrintOf(it.exactPrint, message, own) }
        val note = known.notes[message.ref]?.takeIf { isPrintOf(it.exactPrint, message, own) }
        val row =
            indexed ?: run {
                val keys = KeyMaker(sources.formatter, own)
                val ofNow = note?.copy(exactPrint = prints.exact)
                standIn(message, prints, ofNow, known.rules.decisions, keys) { sources.countries.ofSim(it) }
            }
        val effect =
            if (indexed != null) {
                known.effect(row, note?.copy(exactPrint = row.exactPrint))
            } else {
                Effect(null, row.reason, row.placement, emptySet())
            }
        // With the numbers unknown, the stored print that fits is the one they would give.
        val fitting =
            (indexed?.exactPrint ?: note?.exactPrint)?.takeIf { own.isUnknown && isExactPrintOf(it, message, own) }
        return ShownMessage(
            handle = MessageHandle(message.ref, fitting ?: prints.exact),
            chatKey = row.chatKey,
            sender = message.sender,
            body = textOf(message),
            listDateMs = row.listDateMs,
            box = message.box,
            isRead = message.isRead,
            place = effect.placement,
            category = effect.category.takeIf { row.ruleCategory != null && indexed != null },
            reason = effect.reason,
            tags = row.tags.split(',').mapNotNull { name -> Tag.entries.firstOrNull { it.name == name } },
            warnings = effect.warnings,
            isStarred = note?.starredAt != null,
        )
    }

    // A message a list found to be from or to others than its row says: its chat is to find it.
    private fun noteMoved(
        message: StoredMessage,
        row: MessageRow?,
    ) {
        if (message.ref.kind == MessageKind.MMS && row?.partyMark != null) {
            if (row.partyMark != partyMarkOf(message.parties)) sources.heads.moved += message.ref
        }
    }

    private suspend fun known(refs: List<MessageRef>): Known {
        val byKind = refs.groupBy({ it.kind }, { it.id })
        val rows =
            readable {
                sources.databases.derived { derived ->
                    byKind.flatMap { (kind, ids) -> derived.dao().rowsAt(kind, ids) }
                }
            }
        if (rows == null && spec.category != null) throw ListUnavailable()
        val notes =
            readable {
                sources.databases.user { user -> byKind.flatMap { (kind, ids) -> user.dao().notesAt(kind, ids) } }
            }
        // The rules answered a moment ago: notes that do not would show what the person hid.
        if (notes == null && rules.decisions != null) throw ListUnavailable()
        return Known(
            rows.orEmpty().associateBy { MessageRef(it.kind, it.providerId) },
            notes.orEmpty().associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) },
            rules,
        )
    }
}

/** Null also when the read throws: a database that cannot be read is no failure of a list. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // What is thrown may quote a message.
internal suspend fun <T> readable(read: suspend () -> T?): T? =
    try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (unreadable: Exception) {
        null
    }

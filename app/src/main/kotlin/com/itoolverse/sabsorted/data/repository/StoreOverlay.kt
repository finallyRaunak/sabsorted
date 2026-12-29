// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.Effect
import com.itoolverse.sabsorted.data.decisions.place
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.decisions.warningsFrom
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.Prints
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.RowSource
import com.itoolverse.sabsorted.data.sync.SortedFacts
import com.itoolverse.sabsorted.data.sync.rowFor
import com.itoolverse.sabsorted.data.sync.textOf
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Tag
import kotlin.coroutines.cancellation.CancellationException

private val SHOWING = setOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)

/** Which messages a list is made of, whatever their category. */
internal class ListSpec(
    val places: Set<MessagePlace>,
    private val chatKey: String? = null,
    val starred: Boolean = false,
) {
    fun holds(message: ShownMessage) =
        message.place in places &&
            (chatKey == null || message.chatKey == chatKey) &&
            (!starred || message.isStarred)

    /**
     * Whether a message has to be read from the store. A row that hides, or one beside a note that is not of
     * it, is checked against the text: it may be of another message that had this id and date.
     */
    fun reads(
        row: MessageRow?,
        place: MessagePlace?,
        note: MessageDecisionRow?,
    ): Boolean =
        when {
            starred -> note?.starredAt != null
            row == null || place == null -> true
            note != null && note.exactPrint != row.exactPrint -> true
            else -> place != MessagePlace.INBOX || (place in places && (chatKey == null || row.chatKey == chatKey))
        }

    companion object {
        fun chats(place: MessagePlace) = ListSpec(if (place in SHOWING) SHOWING else setOf(place))

        fun chat(chatKey: String) = ListSpec(SHOWING, chatKey = chatKey)

        fun starred() = ListSpec(MessagePlace.entries.toSet() - MessagePlace.BIN, starred = true)
    }
}

/** What the two databases say about some messages. Each part is empty when its database cannot be read. */
private class Known(
    val rows: Map<MessageRef, MessageRow>,
    val notes: Map<MessageRef, MessageDecisionRow>,
    /** Null when user.db cannot be read: then the rows say where their messages are. */
    val decisions: DecisionSnapshot?,
) {
    /** The note of exactly the message that [row] is of. */
    fun noteOf(row: MessageRow): MessageDecisionRow? {
        val note = notes[MessageRef(row.kind, row.providerId)]
        return note?.takeIf { it.exactPrint == row.exactPrint }
    }

    fun effect(row: MessageRow): Effect =
        decisions?.let { place(row, noteOf(row), it) }
            ?: Effect(row.category, row.reason, row.placement, warningsFrom(row.warnings))
}

private class Indexed(
    val rows: List<MessageRow>,
    val generationId: String?,
    val anyAbroad: Boolean,
)

/**
 * Lays what the databases hold over the messages of the store. Text comes from the store alone. A row counts for
 * the message of its kind, id, date and exact print; any other message is shown as not sorted, with the notes
 * of exactly that message. Where a message is listed is worked out from the decisions of now.
 */
@Suppress("LongParameterList") // What it reads and asks.
internal class StoreOverlay(
    private val databases: ListDatabases,
    private val store: MessageStore,
    private val sims: SimCards,
    private val formatter: NumberFormatter,
    private val countries: Countries,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    /** Those of the store's messages at [dates] (ref to date) that may belong to [spec], in no set order. */
    suspend fun messages(
        dates: Map<MessageRef, Long>,
        spec: ListSpec,
    ): List<ShownMessage> {
        val known = known(dates.keys)
        if (spec.starred && known.decisions == null) throw ListUnavailable()
        val wanted =
            dates.filter { (ref, dateMs) ->
                val row = known.rows[ref]?.takeIf { it.dateMs == dateMs }
                spec.reads(row, row?.let { known.effect(it).placement }, known.notes[ref])
            }
        if (wanted.isEmpty()) return emptyList()
        val answer = store.read(wanted.keys) as? StoreAnswer.Rows ?: throw ListUnavailable()
        val own = ownNumbers()
        return answer.value
            .filter { it.box != MessageBox.DRAFT }
            .map { shown(it, known, own) }
            .filter(spec::holds)
    }

    private suspend fun shown(
        message: StoredMessage,
        known: Known,
        own: OwnNumbers,
    ): ShownMessage {
        val prints = printsOf(message, own)
        val indexed =
            known.rows[message.ref]?.takeIf { it.dateMs == message.dateMs && it.exactPrint == prints.exact }
        val note = known.notes[message.ref]?.takeIf { it.exactPrint == prints.exact }
        val row = indexed ?: standIn(message, prints, note, known.decisions, own)
        val effect = if (indexed != null) known.effect(row) else Effect(null, row.reason, row.placement, emptySet())
        return ShownMessage(
            handle = MessageHandle(message.ref, prints.exact),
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

    // The row the writer would make for a message that sorting has not read, placed by the same function. A
    // rule never moves one to Spam, as it may hold a code; only the person's own mark on it does, which no
    // message with a code gets. That is said to the placing function as "protected as a code".
    private suspend fun standIn(
        message: StoredMessage,
        prints: Prints,
        note: MessageDecisionRow?,
        decisions: DecisionSnapshot?,
        own: OwnNumbers,
    ): MessageRow {
        val markedAt = note?.markedSpamAt
        val notSpamAt = note?.notSpamAt
        val marked = markedAt != null && (notSpamAt == null || markedAt > notSpamAt)
        val facts =
            SortedFacts(
                prints.fingerprint,
                prints.exact,
                null,
                null,
                null,
                null,
                Category.GENERAL,
                null,
                "",
                null,
                !marked,
                "",
                0,
                0,
                null,
                "",
            )
        val country = note?.country ?: countries.ofSim(message.subId)
        return rowFor(
            message,
            RowSource(facts, old = null, markedStale = false, note = note, country = country),
            KeyMaker(formatter, own),
            decisions ?: DecisionSnapshot(0, emptyList(), emptyList(), emptyList(), null, false),
        )
    }

    private suspend fun known(refs: Collection<MessageRef>): Known {
        val byKind = refs.groupBy({ it.kind }, { it.id })
        val indexed =
            readable {
                databases.derived { derived ->
                    Indexed(
                        byKind.flatMap { (kind, ids) -> derived.dao().rowsAt(kind, ids) },
                        derived.dao().state(SyncKey.GENERATION_ID),
                        derived.dao().state(SyncKey.ANY_ABROAD)?.endsWith(true.toString()) == true,
                    )
                }
            }
        val anyAbroad = sims.anyAbroad() ?: indexed?.anyAbroad ?: false
        val decided =
            readable {
                databases.user { user ->
                    var snapshot = user.snapshot(anyAbroad)
                    // The word rule numbers in the rows are of another user.db: none of them catches.
                    if (user.dao().info()?.generationId != indexed?.generationId) {
                        snapshot =
                            DecisionSnapshot(
                                snapshot.lastChange,
                                user.dao().senderRules(),
                                user.dao().corrections(),
                                user.dao().spamRules().filter { it.ruleType == SpamRuleType.SENDER },
                                snapshot.derivedLostAt,
                                anyAbroad,
                            )
                    }
                    snapshot to byKind.flatMap { (kind, ids) -> user.dao().notesAt(kind, ids) }
                }
            }
        return Known(
            indexed?.rows.orEmpty().associateBy { MessageRef(it.kind, it.providerId) },
            decided?.second.orEmpty().associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) },
            decided?.first,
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

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The messages an act is about, as Android's store holds them now (DATA-10).

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.identity.isPartUnread
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.countsFor
import com.itoolverse.sabsorted.data.repository.saysChat
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.TEXT_TYPE
import com.itoolverse.sabsorted.data.store.mimeType
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.quickCheckFindsCode
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import kotlin.coroutines.cancellation.CancellationException

/** What is kept of a message while an act runs: who and which, never its text. */
@Suppress("LongParameterList") // One value for each thing an act asks about a message.
internal class Seen(
    val ref: MessageRef,
    val exactPrint: String,
    val fingerprint: String,
    val dateMs: Long,
    val incoming: Boolean,
    val chatKey: String,
    /** Of a received message, null without a sender. */
    val senderKey: String?,
    /** The key of the other party, also of a sent message. */
    val peerKey: String?,
    /** The country of its SIM, to record on a new note. */
    val country: String?,
    val codeProtected: Boolean,
    /** The word rules its row says catch it. Null when no row of it was read, which says nothing of them. */
    val wordRuleIds: List<Long>?,
    /** The note of this very message when it was looked up. */
    val noteId: Long?,
    /** A part of it cannot be read now, so a note made while it could is not known to be its own. */
    val isPartUnread: Boolean,
)

/** Numbers of notes. [complete] is false when the store did not say for some of them. */
internal class ChatNotes(
    val ids: List<Long>,
    val complete: Boolean,
)

/**
 * Each function gives null when the store does not answer, or user.db is not to be had where it is asked: then
 * nothing is known and nothing is done. The index is gone by only where it can be read.
 */
@Suppress("LongParameterList") // One for each thing it reads or asks.
internal class SeenMessages(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    private val countries: Countries,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
) {
    private val mayBe = ChatCandidates(databases, store, countries, formatter, ownNumbers)

    /** Those of [handles] that are still the message that was shown. */
    suspend fun shown(handles: Collection<MessageHandle>): List<Seen>? {
        val prints = handles.associate { it.ref to it.exactPrint }
        val seen = mutableListOf<Seen>()
        for (page in prints.keys.chunked(PAGE)) {
            val own = ownNumbers()
            val stored = store.read(page).rows()
            val messages = stored?.filter { isPrintOf(prints.getValue(it.ref), it, own) }
            seen += messages?.let { describe(it) } ?: return null
        }
        return seen
    }

    /**
     * Every message of the chat, as its reader has them, also one that has no row yet; no draft, which it does
     * not show. All are gone through by id, the light columns only, and one is read whole when its row names the
     * chat, or does not say the chat by itself and the message may be of it.
     */
    suspend fun chat(chatKey: String): List<Seen>? {
        val seen = mutableListOf<Seen>()
        for (kind in MessageKind.entries) {
            var after = Long.MIN_VALUE
            do {
                val stubs = store.stubs(kind, after, PAGE).rows()
                seen += stubs?.let { inChat(it, chatKey) } ?: return null
                after = stubs.lastOrNull()?.ref?.id ?: after
            } while (stubs?.isNotEmpty() == true)
        }
        return seen
    }

    private suspend fun inChat(
        stubs: List<MessageStub>,
        chatKey: String,
    ): List<Seen>? {
        val shown = stubs.filter { it.box != MessageBox.DRAFT }
        if (shown.isEmpty()) return emptyList()
        val rows = rowsOf(shown.map { it.ref })
        val (named, others) = shown.partition { rows[it.ref]?.chatKey == chatKey }
        // The same check as the reader's, so that an act takes in what it shows.
        val now = clock.nowMs()
        val untold =
            others.filterNot { stub ->
                val row = rows[stub.ref]
                row != null &&
                    saysChat(stub, row.dateMs, row.box, row.threadId, row.partyMark, row.isRead, now)
            }
        val candidates = mayBe.of(untold.map { it.ref }, chatKey)?.let { named.map { stub -> stub.ref } + it }
        val messages = candidates?.let { if (it.isEmpty()) emptyList() else store.read(it).rows() }
        return messages?.let { describe(it) }?.filter { it.chatKey == chatKey }
    }

    /**
     * Those of [notes] whose message is in the chat, by number. A row of the very message says which chat
     * that is; only without one is the store asked.
     */
    suspend fun ofChat(
        notes: List<MessageDecisionRow>,
        chatKey: String,
    ): ChatNotes {
        val linked = notes.mapNotNull { note -> note.providerId?.let { MessageRef(note.kind, it) to note } }
        val rows = rowsOf(linked.map { it.first })
        val (known, unknown) = linked.partition { (ref, note) -> rows[ref]?.exactPrint == note.exactPrint }
        val handles = unknown.map { (ref, note) -> MessageHandle(ref, note.exactPrint) }
        val maybe = mayBe.of(handles.map { it.ref }, chatKey)?.toSet()
        val answered = maybe?.let { refs -> shown(handles.filter { it.ref in refs }) }
        val inStore = answered.orEmpty().filter { it.chatKey == chatKey }.mapTo(mutableSetOf()) { it.ref }
        val ids =
            known.filter { (ref, _) -> rows[ref]?.chatKey == chatKey }.map { it.second.id } +
                unknown.filter { it.first in inStore }.map { it.second.id }
        return ChatNotes(ids, complete = answered != null)
    }

    /** How many messages in the store are exactly like [seen], or null when that cannot be told. */
    suspend fun countEqual(seen: List<Seen>): Map<MessageRef, Int?> {
        val own = ownNumbers()
        return seen
            .groupBy { it.ref.kind to it.dateMs }
            .flatMap { (at, ofDate) ->
                val stored = store.readAt(at.first, at.second).rows()
                ofDate.map { one ->
                    one.ref to stored?.count { isPrintOf(one.exactPrint, it, own) }?.takeIf { it > 0 }
                }
            }.toMap()
    }

    private suspend fun describe(messages: List<StoredMessage>): List<Seen>? {
        val own = ownNumbers()
        val keys = KeyMaker(formatter, own)
        val refs = messages.map { it.ref }
        val rows = rowsOf(refs)
        val notes =
            databases.user { user ->
                refs.groupBy { it.kind }.flatMap { (kind, ofKind) ->
                    user.dao().notesAt(kind, ofKind.map { it.id })
                }
            } ?: return null
        val noteAt = notes.associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }
        // As the rows and lists take it, so that a key made before there is a row is the key of the row.
        val countryOf = countries.remembering()
        return messages.map { message ->
            val prints = printsOf(message, own)
            val row = rows[message.ref]?.takeIf { isPrintOf(it.exactPrint, message, own) }
            val note = noteAt[message.ref]?.takeIf { isPrintOf(it.exactPrint, message, own) }
            val simCountry = countryOf.ofSim(message.subId)
            val country = note?.country ?: simCountry
            val incoming = message.box.isIncoming
            val senderKey =
                if (row != null) {
                    row.senderKey
                } else {
                    message.sender.takeIf { incoming }?.let { keys.senderKey(it, country)?.value }
                }
            // Never this phone's own number, which a picture message can name among those it went to.
            val recipient =
                message.parties.firstOrNull { it.role != PartyRole.FROM && !own.isOwn(it.address) }?.address
            Seen(
                ref = message.ref,
                // The prints of the note there is, so that the act lands on it.
                // Else the row's, so that the new note agrees with it.
                exactPrint =
                    note?.exactPrint
                        ?: row?.exactPrint?.takeIf { isExactPrintOf(it, message, own) }
                        ?: prints.exact,
                fingerprint = note?.fingerprint ?: prints.fingerprint,
                dateMs = message.dateMs,
                incoming = incoming,
                chatKey =
                    row
                        ?.takeIf {
                            it.countsFor(
                                message.dateMs,
                                message.box,
                                message.threadId,
                                partyMarkOf(message.parties),
                            )
                        }?.chatKey
                        ?: keys.chatKey(message, country),
                senderKey = senderKey,
                peerKey = if (incoming) senderKey else keys.senderKey(recipient, country)?.value,
                country = simCountry,
                codeProtected = isProtected(message, row, own),
                wordRuleIds = row?.let(::wordRuleIds),
                noteId = note?.id,
                isPartUnread = message.isPartUnread(),
            )
        }
    }

    // A missed code is worse than a mark that leaves one message out: a text that cannot be read may be a code,
    // and a row says there is none only of exactly what is read now.
    private fun isProtected(
        message: StoredMessage,
        row: MessageRow?,
        own: OwnNumbers,
    ): Boolean {
        if (row?.codeProtected == true || message.parts.any { it.isUnreadText }) return true
        val isRead = row?.ruleCategory != null && isExactPrintOf(row.exactPrint, message, own)
        return !isRead && quickCheckFindsCode(message, clock.zone())
    }

    private val StoredPart.isUnreadText get() = text == null && mimeType(contentType) == TEXT_TYPE

    // A decision must not be lost to a damaged derived.db, so without rows the store alone is gone by.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun rowsOf(refs: List<MessageRef>): Map<MessageRef, MessageRow> =
        try {
            databases
                .derived { derived ->
                    refs
                        .groupBy { it.kind }
                        .flatMap { (kind, ofKind) -> derived.dao().rowsAt(kind, ofKind.map { it.id }) }
                }.orEmpty()
                .associateBy { MessageRef(it.kind, it.providerId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreadable: Exception) {
            emptyMap()
        }

    private fun <T> StoreAnswer<T>.rows(): T? = (this as? StoreAnswer.Rows)?.value
}

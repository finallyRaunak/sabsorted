// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The messages an act is about, as Android's store holds them now (DATA-10).

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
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
    val wordRuleIds: List<Long>,
)

/** Each function gives null when the store does not answer: then nothing is known and nothing is done. */
internal class SeenMessages(
    private val user: UserDatabase,
    private val derived: DerivedDatabase,
    private val store: MessageStore,
    private val sims: SimCards,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    /** Those of [handles] that are still the message that was shown. */
    suspend fun shown(handles: Collection<MessageHandle>): List<Seen>? {
        val prints = handles.associate { it.ref to it.exactPrint }
        val seen = mutableListOf<Seen>()
        for (page in prints.keys.chunked(PAGE)) {
            val messages = store.read(page).rows() ?: return null
            seen += describe(messages).filter { it.exactPrint == prints[it.ref] }
        }
        return seen
    }

    /** Every message of the chat, also one that has no row yet. */
    suspend fun chat(chatKey: String): List<Seen>? {
        val seen = mutableListOf<Seen>()
        var position: StorePosition? = StorePosition()
        while (position != null) {
            val page = store.newestStubs(position, PAGE).rows()
            val found = page?.let { inChat(it.stubs, chatKey) } ?: return null
            seen += found
            position = page.next.takeUnless { page.isLast }
        }
        return seen
    }

    private suspend fun inChat(
        stubs: List<MessageStub>,
        chatKey: String,
    ): List<Seen>? {
        val rows = rowsOf(stubs.map { it.ref })
        // A row of another date is of an earlier message with the same id.
        val candidates =
            stubs.filter { stub ->
                val row = rows[stub.ref]
                row == null || row.dateMs != stub.dateMs || row.chatKey == chatKey
            }
        val messages = if (candidates.isEmpty()) emptyList() else store.read(candidates.map { it.ref }).rows()
        return messages?.let { describe(it) }?.filter { it.chatKey == chatKey }
    }

    /**
     * Those of [notes] whose message is in the chat, by number. A row of the very message says which chat
     * that is; only without one is the store read.
     */
    suspend fun ofChat(
        notes: List<MessageDecisionRow>,
        chatKey: String,
    ): List<Long> {
        val linked = notes.mapNotNull { note -> note.providerId?.let { MessageRef(note.kind, it) to note } }
        val rows = rowsOf(linked.map { it.first })
        val (known, unknown) = linked.partition { (ref, note) -> rows[ref]?.exactPrint == note.exactPrint }
        val handles = unknown.map { (ref, note) -> MessageHandle(ref, note.exactPrint) }
        val inStore =
            shown(handles)
                .orEmpty()
                .filter { it.chatKey == chatKey }
                .mapTo(mutableSetOf()) { it.ref }
        return known.filter { (ref, _) -> rows[ref]?.chatKey == chatKey }.map { it.second.id } +
            unknown.filter { it.first in inStore }.map { it.second.id }
    }

    /** How many messages in the store are exactly like [seen], or null when that cannot be told. */
    suspend fun countEqual(seen: List<Seen>): Map<MessageRef, Int?> {
        val own = ownNumbers()
        return seen
            .groupBy { it.ref.kind to it.dateMs }
            .flatMap { (at, ofDate) ->
                val prints = store.readAt(at.first, at.second).rows()?.map { printsOf(it, own).exact }
                ofDate.map { one -> one.ref to prints?.count { it == one.exactPrint }?.takeIf { it > 0 } }
            }.toMap()
    }

    private suspend fun describe(messages: List<StoredMessage>): List<Seen> {
        val own = ownNumbers()
        val keys = KeyMaker(formatter, own)
        val refs = messages.map { it.ref }
        val rows = rowsOf(refs)
        val notes =
            refs.groupBy { it.kind }.flatMap { (kind, ofKind) ->
                user.dao().notesAt(kind, ofKind.map { it.id })
            }
        val noteAt = notes.associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }
        val countries = mutableMapOf<Int?, String?>()
        return messages.map { message ->
            val prints = printsOf(message, own)
            val row = rows[message.ref]?.takeIf { it.exactPrint == prints.exact }
            val note = noteAt[message.ref]?.takeIf { it.exactPrint == prints.exact }
            val simCountry = countries.getOrPut(message.subId) { sims.countryOf(message.subId) }
            val country = note?.country ?: simCountry
            val incoming = message.box.isIncoming
            val senderKey =
                if (row != null) {
                    row.senderKey
                } else {
                    message.sender.takeIf { incoming }?.let { keys.senderKey(it, country)?.value }
                }
            val recipient = message.parties.firstOrNull { it.role != PartyRole.FROM }?.address
            Seen(
                ref = message.ref,
                exactPrint = prints.exact,
                fingerprint = prints.fingerprint,
                dateMs = message.dateMs,
                incoming = incoming,
                chatKey = row?.chatKey ?: keys.chatKey(message, country),
                senderKey = senderKey,
                peerKey = if (incoming) senderKey else keys.senderKey(recipient, country)?.value,
                country = simCountry,
                codeProtected = row?.codeProtected == true,
                wordRuleIds = row?.let(::wordRuleIds).orEmpty(),
            )
        }
    }

    // A decision must not be lost to a damaged derived.db, so without rows the store alone is gone by.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun rowsOf(refs: List<MessageRef>): Map<MessageRef, MessageRow> =
        try {
            refs
                .groupBy { it.kind }
                .flatMap { (kind, ofKind) -> derived.dao().rowsAt(kind, ofKind.map { it.id }) }
                .associateBy { MessageRef(it.kind, it.providerId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreadable: Exception) {
            emptyMap()
        }

    private fun <T> StoreAnswer<T>.rows(): T? = (this as? StoreAnswer.Rows)?.value
}

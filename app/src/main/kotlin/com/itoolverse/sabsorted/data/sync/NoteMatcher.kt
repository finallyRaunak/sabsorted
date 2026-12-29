// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Matches notes to messages (DATA-10): what is to change, found by asking the store, and the change itself.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDao

/** Prints asked of user.db at a time. */
private const val PRINTS_AT_ONCE = 100
private const val MILLIS = 1_000L

/** A message of the page, with what tells it apart. */
internal class Told(
    val message: StoredMessage,
    val exactPrint: String,
    val fingerprint: String,
)

/** What a page asks of the notes. Holds notes and numbers, never text. */
internal class NotePlan(
    /** Notes at an id that holds another message now. */
    val unlink: List<MessageDecisionRow>,
    val links: List<Link>,
    val follows: List<Follow>,
    val counts: List<Count>,
) {
    /** A note that goes whole to a message exactly its own: one of [ids], which are all equal. */
    class Link(
        val noteId: Long,
        val ids: List<Long>,
    )

    /** A note with one compatible message: only what may follow goes there (DATA-42). */
    class Follow(
        val noteId: Long,
        val to: MessageRef,
        val exactPrint: String,
        val fingerprint: String,
        val dateMs: Long,
    )

    /** How many messages in the store are exactly like the one in a bin note. */
    class Count(
        val noteId: Long,
        val equal: Int,
    )
}

/** What the store was asked for the notes of one page. Under the lock only this is read. */
internal class StoreMemory {
    val dated = mutableMapOf<Pair<MessageKind, Long>, List<Told>>()

    /** The message at an id, null where there is none. */
    val atIds = mutableMapOf<MessageRef, Told?>()
}

internal sealed interface Planned {
    class Ready(
        val plan: NotePlan,
    ) : Planned

    /** The store did not say: then nothing is changed. */
    data object Silent : Planned

    /** Something is not in the memory, and the store was not to be asked. */
    data object Unread : Planned
}

private class NoAnswer : Exception("store gave no answer")

private class NotRead : Exception("not read yet")

internal class NoteMatcher(
    private val store: MessageStore,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val formatter: NumberFormatter,
) {
    /**
     * Reads only. The messages of [page] must be what the store holds now at their ids. With [mayAsk] false
     * the store is not asked, and [memory] has to hold the answers.
     */
    suspend fun plan(
        dao: UserDao,
        page: List<Told>,
        memory: StoreMemory,
        mayAsk: Boolean,
    ): Planned =
        try {
            Planned.Ready(Planning(dao, page, ownNumbers(), memory, mayAsk).plan())
        } catch (ignored: NoAnswer) {
            Planned.Silent
        } catch (ignored: NotRead) {
            Planned.Unread
        }

    private inner class Planning(
        private val dao: UserDao,
        private val page: List<Told>,
        private val own: OwnNumbers,
        private val memory: StoreMemory,
        private val mayAsk: Boolean,
    ) {
        private val atPage = page.associateBy { it.message.ref }

        suspend fun plan(): NotePlan {
            val unlink = mutableListOf<MessageDecisionRow>()
            val loose = mutableListOf<MessageDecisionRow>()
            val counts = mutableListOf<NotePlan.Count>()
            for ((kind, ofKind) in page.groupBy { it.message.ref.kind }) {
                dao.notesAt(kind, ofKind.map { it.message.ref.id }).forEach { note ->
                    val there = atPage[MessageRef(kind, checkNotNull(note.providerId))]
                    // Prints of another recipe cannot be compared (DATA-9).
                    if (note.recipe == PRINT_RECIPE && !mayStay(note, there)) unlink += note
                }
                val here = ofKind.mapTo(mutableSetOf()) { it.message.ref.id }
                val alike =
                    ofKind
                        .map { it.fingerprint }
                        .distinct()
                        .chunked(PRINTS_AT_ONCE)
                        .flatMap { dao.notesByFingerprint(it) }
                        .filter { it.kind == kind && it.recipe == PRINT_RECIPE }
                loose += alike.filter { it.providerId == null }
                val elsewhere = alike.filter { note -> note.providerId.let { it != null && it !in here } }
                val gone = goneFrom(kind, elsewhere)
                unlink += gone
                counts += countsFor(alike.filter { it.providerId != null } - gone.toSet(), ofKind)
            }
            val links = mutableListOf<NotePlan.Link>()
            val follows = mutableListOf<NotePlan.Follow>()
            (loose + unlink).distinctBy { it.id }.sortedBy { it.id }.forEach { note ->
                val equal = at(note.kind, note.dateMs).filter { it.isOf(note) }
                if (equal.isEmpty()) {
                    compatibleWith(note)?.let {
                        val to = it.message
                        follows += NotePlan.Follow(note.id, to.ref, it.exactPrint, it.fingerprint, to.dateMs)
                    }
                } else if (mayPoint(note, equal.size)) {
                    links += NotePlan.Link(note.id, equal.map { it.message.ref.id }.sorted())
                }
            }
            return NotePlan(unlink, links, follows, counts)
        }

        // Those whose message is not at their id any more.
        private suspend fun goneFrom(
            kind: MessageKind,
            notes: List<MessageDecisionRow>,
        ): List<MessageDecisionRow> {
            val refs = notes.map { MessageRef(kind, checkNotNull(it.providerId)) }
            val unread = refs.filterNot { it in memory.atIds }
            if (unread.isNotEmpty()) {
                val stored = ask { store.read(unread) }.associate { it.ref to told(it) }
                unread.forEach { memory.atIds[it] = stored[it] }
            }
            return notes.filterNot { mayStay(it, memory.atIds[MessageRef(kind, checkNotNull(it.providerId))]) }
        }

        private fun Told.isOf(note: MessageDecisionRow) = isPrintOf(note.exactPrint, message, own)

        // A message with a part that cannot be read now, of the note's date, may be the note's own: a read that
        // failed unlinks nothing. The note is not applied to it, as its print differs.
        private fun mayStay(
            note: MessageDecisionRow,
            there: Told?,
        ) = there != null &&
            (there.isOf(note) || (there.message.isPartUnread() && there.message.dateMs == note.dateMs))

        // A bin entry counts again when another message equal to it is here.
        private suspend fun countsFor(
            notes: List<MessageDecisionRow>,
            ofKind: List<Told>,
        ): List<NotePlan.Count> =
            notes
                .filter { note ->
                    note.binAt != null &&
                        ofKind.any { it.exactPrint == note.exactPrint && it.message.ref.id != note.providerId }
                }.map { note ->
                    NotePlan.Count(note.id, at(note.kind, note.dateMs).count { it.isOf(note) })
                }

        private suspend fun at(
            kind: MessageKind,
            dateMs: Long,
        ): List<Told> =
            memory.dated[kind to dateMs]
                ?: ask { store.readAt(kind, dateMs) }.map { told(it) }.also { memory.dated[kind to dateMs] = it }

        private fun told(message: StoredMessage): Told {
            val prints = printsOf(message, own)
            return Told(message, prints.exact, prints.fingerprint)
        }

        // The only message that nothing tells apart from the note's, when there is exactly one.
        private suspend fun compatibleWith(note: MessageDecisionRow): Told? {
            val alike = page.filter { it.message.ref.kind == note.kind && it.fingerprint == note.fingerprint }
            // Other tools keep whole seconds only, so a copy may be at the start of the note's second.
            val wholeSecond = note.dateMs - note.dateMs.mod(MILLIS)
            val dated = (alike.map { it.message.dateMs } + note.dateMs + wholeSecond).distinct()
            val pool =
                (alike + dated.flatMap { at(note.kind, it) })
                    .filter { it.fingerprint == note.fingerprint }
                    .distinctBy { it.message.ref }
            return pool.filter { isCompatible(it.message, note, own, formatter) }.singleOrNull()
        }

        private suspend fun <T> ask(question: suspend () -> StoreAnswer<T>): T {
            if (!mayAsk) throw NotRead()
            return (question() as? StoreAnswer.Rows)?.value ?: throw NoAnswer()
        }
    }
}

// The stricter rule of a bin entry: with fewer equal messages than it counted, the missing one may be it.
private fun mayPoint(
    note: MessageDecisionRow,
    equal: Int,
): Boolean = note.binAt == null || note.identicalCount.let { it != null && equal >= it }

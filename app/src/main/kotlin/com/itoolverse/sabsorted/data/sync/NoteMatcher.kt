// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Matches notes to messages (DATA-10): what is to change, found by asking the store, and the change itself.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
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

/** Thrown when the store does not say: then nothing is changed. */
private class NoAnswer : Exception("store gave no answer")

internal class NoteMatcher(
    private val store: MessageStore,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val formatter: NumberFormatter,
) {
    /**
     * Reads only. The messages of [page] must be what the store holds now at their ids. Null when the store
     * did not answer for something: then nothing is known.
     */
    suspend fun plan(
        dao: UserDao,
        page: List<Told>,
    ): NotePlan? =
        try {
            Planning(dao, page, ownNumbers()).plan()
        } catch (ignored: NoAnswer) {
            null
        }

    private inner class Planning(
        private val dao: UserDao,
        private val page: List<Told>,
        private val own: OwnNumbers,
    ) {
        private val atPage = page.associateBy { it.message.ref }
        private val dates = mutableMapOf<Pair<MessageKind, Long>, List<Told>>()

        suspend fun plan(): NotePlan {
            val unlink = mutableListOf<MessageDecisionRow>()
            val loose = mutableListOf<MessageDecisionRow>()
            val counts = mutableListOf<NotePlan.Count>()
            for ((kind, ofKind) in page.groupBy { it.message.ref.kind }) {
                dao.notesAt(kind, ofKind.map { it.message.ref.id }).forEach { note ->
                    val there = atPage[MessageRef(kind, checkNotNull(note.providerId))]
                    if (there?.exactPrint != note.exactPrint) unlink += note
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
                val equal = at(note.kind, note.dateMs).filter { it.exactPrint == note.exactPrint }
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
            if (notes.isEmpty()) return emptyList()
            val stored =
                answer(store.read(notes.map { MessageRef(kind, checkNotNull(it.providerId)) }))
                    .associate { it.ref.id to printsOf(it, own).exact }
            return notes.filter { stored[it.providerId] != it.exactPrint }
        }

        // A bin entry counts again when another message equal to it is here.
        private suspend fun countsFor(
            notes: List<MessageDecisionRow>,
            ofKind: List<Told>,
        ): List<NotePlan.Count> =
            notes
                .filter { note ->
                    note.binAt != null &&
                        ofKind.any { it.exactPrint == note.exactPrint && it.message.ref.id != note.providerId }
                }
                .map { note ->
                    NotePlan.Count(note.id, at(note.kind, note.dateMs).count { it.exactPrint == note.exactPrint })
                }

        private suspend fun at(
            kind: MessageKind,
            dateMs: Long,
        ): List<Told> =
            dates.getOrPut(kind to dateMs) {
                answer(store.readAt(kind, dateMs)).map { told(it) }
            }

        private fun told(message: StoredMessage): Told {
            val prints = printsOf(message, own)
            return Told(message, prints.exact, prints.fingerprint)
        }

        // The only message that nothing tells apart from the note's, when there is exactly one.
        private suspend fun compatibleWith(note: MessageDecisionRow): Told? {
            val alike = page.filter { it.message.ref.kind == note.kind && it.fingerprint == note.fingerprint }
            val dated = alike.map { it.message.dateMs }.distinct() + note.dateMs
            val pool =
                (alike + dated.flatMap { at(note.kind, it) })
                    .filter { it.fingerprint == note.fingerprint }
                    .distinctBy { it.message.ref }
            return pool.filter { isCompatible(it.message, note, own, formatter) }.singleOrNull()
        }

        private fun <T> answer(answer: StoreAnswer<T>): T = (answer as? StoreAnswer.Rows)?.value ?: throw NoAnswer()
    }
}

// The stricter rule of a bin entry: with fewer equal messages than it counted, the missing one may be it.
private fun mayPoint(
    note: MessageDecisionRow,
    equal: Int,
): Boolean = note.binAt == null || note.identicalCount.let { it != null && equal >= it }

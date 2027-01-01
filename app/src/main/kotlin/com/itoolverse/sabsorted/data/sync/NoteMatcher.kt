// Matches notes to messages (DATA-10): what is to change, found by asking the store, and the change itself.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.mayBeUnread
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
        /** Those of [ids] whose message has a decision of its own already, which is the newer one. */
        val decided: Set<Long> = emptySet(),
        /** The exact prints of those messages, which may be other than the note's. */
        val prints: Set<String> = emptySet(),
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

    /** The messages of one whole second, by where it starts. */
    val seconds = mutableMapOf<Pair<MessageKind, Long>, List<Told>>()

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
        databases: DatabaseAccess,
        page: List<Told>,
        memory: StoreMemory,
        mayAsk: Boolean,
    ): Planned =
        try {
            Planned.Ready(Planning(databases, page, ownNumbers(), memory, mayAsk).plan())
        } catch (ignored: NoAnswer) {
            Planned.Silent
        } catch (ignored: NotRead) {
            Planned.Unread
        }

    /**
     * For a write that may not ask the store and cannot plan without it: only takes the notes of other messages
     * off the ids of [page]. Those, and those that wait, are matched by a later pass.
     */
    suspend fun unlinkOnly(
        databases: DatabaseAccess,
        page: List<Told>,
    ): NotePlan {
        val own = ownNumbers()
        val atPage = page.associateBy { it.message.ref }
        val unlink =
            page.groupBy { it.message.ref.kind }.flatMap { (kind, ofKind) ->
                databases
                    .question { notesAt(kind, ofKind.map { it.message.ref.id }) }
                    .filter { note ->
                        val there = atPage.getValue(MessageRef(kind, checkNotNull(note.providerId))).message
                        note.recipe == PRINT_RECIPE &&
                            !isPrintOf(note.exactPrint, there, own) &&
                            !there.mayBeUnread(note.dateMs)
                    }
            }
        return NotePlan(unlink, emptyList(), emptyList(), emptyList())
    }

    private inner class Planning(
        private val databases: DatabaseAccess,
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
            // Bin entries about to take the print their message has now, under which more may be equal.
            val reread = mutableListOf<Pair<MessageDecisionRow, Told>>()
            for ((kind, ofKind) in page.groupBy { it.message.ref.kind }) {
                // Prints of another recipe cannot be compared (DATA-9).
                val (staying, moved) =
                    databases
                        .question { notesAt(kind, ofKind.map { it.message.ref.id }) }
                        .filter { it.recipe == PRINT_RECIPE }
                        .map { it to atPage[MessageRef(kind, checkNotNull(it.providerId))] }
                        .partition { (note, there) -> mayStay(note, there) }
                unlink += moved.map { it.first }
                reread +=
                    staying.mapNotNull { (note, there) ->
                        there?.takeIf { note.binAt != null && it.exactPrint != note.exactPrint }?.let { note to it }
                    }
                val here = ofKind.mapTo(mutableSetOf()) { it.message.ref.id }
                val alike =
                    ofKind
                        .map { it.fingerprint }
                        .distinct()
                        .chunked(PRINTS_AT_ONCE)
                        .flatMap { databases.question { notesByFingerprint(it) } }
                        .filter { it.kind == kind && it.recipe == PRINT_RECIPE }
                loose += alike.filter { it.providerId == null }
                val elsewhere = alike.filter { note -> note.providerId.let { it != null && it !in here } }
                val gone = goneFrom(kind, elsewhere)
                unlink += gone
                counts += countsFor(alike.filter { it.providerId != null } - gone.toSet(), ofKind)
            }
            counts +=
                reread.map { (note, there) ->
                    val equal = at(note.kind, note.dateMs).count { isPrintOf(there.exactPrint, it.message, own) }
                    NotePlan.Count(note.id, equal)
                }
            val links = mutableListOf<NotePlan.Link>()
            val follows = mutableListOf<NotePlan.Follow>()
            // The person's latest act first, so that it is what a message takes when several notes fit it.
            // A compatible match leaves two notes of one act: then the one that still has something to carry.
            val newestFirst =
                compareByDescending<MessageDecisionRow> { it.decidedSeq ?: 0L }
                    .thenByDescending { it.mayLetSomethingFollow() }
                    .thenBy { it.id }
            (loose + unlink).distinctBy { it.id }.sortedWith(newestFirst).forEach { note ->
                val equal = at(note.kind, note.dateMs).filter { it.isOf(note) }
                // Counted whether or not the note is linked: after one of them goes, the other may be any.
                if (note.binAt != null && equal.isNotEmpty()) counts += NotePlan.Count(note.id, equal.size)
                if (equal.isEmpty()) {
                    compatibleWith(note)?.takeUnless { holdsDecision(it) }?.let {
                        val to = it.message
                        follows += NotePlan.Follow(note.id, to.ref, it.exactPrint, it.fingerprint, to.dateMs)
                    }
                } else if (mayPoint(note, equal.size)) {
                    val decided = equal.filter { holdsDecision(it) }.mapTo(mutableSetOf()) { it.message.ref.id }
                    val ids = equal.map { it.message.ref.id }.sorted()
                    links += NotePlan.Link(note.id, ids, decided, equal.mapTo(mutableSetOf()) { it.exactPrint })
                }
            }
            return NotePlan(unlink, links, follows, counts)
        }

        // Whether the note at the id of [there] is of that message and records what the person decided.
        private suspend fun holdsDecision(there: Told) =
            databases
                .question { notesAt(there.message.ref.kind, listOf(there.message.ref.id)) }
                .any { it.recipe == PRINT_RECIPE && it.holdsDecision && mayStay(it, there) }

        // Those whose message is not at their id any more.
        private suspend fun goneFrom(
            kind: MessageKind,
            notes: List<MessageDecisionRow>,
        ): List<MessageDecisionRow> {
            val refs = notes.map { MessageRef(kind, checkNotNull(it.providerId)) }
            val unread = refs.filterNot { it in memory.atIds }
            if (unread.isNotEmpty()) {
                val stored = ask { store.read(unread) }.associate { it.ref to told(it, own) }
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
            (there.isOf(note) || there.message.mayBeUnread(note.dateMs))

        // A bin entry counts again when another message equal to it is here.
        private suspend fun countsFor(
            notes: List<MessageDecisionRow>,
            ofKind: List<Told>,
        ): List<NotePlan.Count> =
            notes
                .filter { note ->
                    note.binAt != null &&
                        ofKind.any { it.message.ref.id != note.providerId && it.isOf(note) }
                }.map { note ->
                    NotePlan.Count(note.id, at(note.kind, note.dateMs).count { it.isOf(note) })
                }

        private suspend fun at(
            kind: MessageKind,
            dateMs: Long,
        ): List<Told> =
            memory.dated[kind to dateMs]
                ?: ask { store.readAt(kind, dateMs) }.map { told(it, own) }.also { memory.dated[kind to dateMs] = it }

        // Those of the second that starts at [secondMs].
        private suspend fun within(
            kind: MessageKind,
            secondMs: Long,
        ): List<Told> =
            memory.seconds[kind to secondMs]
                ?: ask { store.readInSecond(kind, secondMs) }
                    .map { told(it, own) }
                    .also { memory.seconds[kind to secondMs] = it }

        // The only message that nothing tells apart from the note's, when there is exactly one in the store.
        // Other tools keep whole seconds only: so a time without milliseconds fits every one of its second,
        // and another fits itself and the start of its second.
        private suspend fun compatibleWith(note: MessageDecisionRow): Told? {
            val wholeSecond = note.dateMs - note.dateMs.mod(MILLIS)
            val pool =
                if (note.dateMs == wholeSecond) {
                    within(note.kind, wholeSecond)
                } else {
                    at(note.kind, note.dateMs) + at(note.kind, wholeSecond)
                }
            return pool
                .filter { it.fingerprint == note.fingerprint && isCompatible(it.message, note, own, formatter) }
                .singleOrNull()
        }

        private suspend fun <T> ask(question: suspend () -> StoreAnswer<T>): T {
            if (!mayAsk) throw NotRead()
            return (question() as? StoreAnswer.Rows)?.value ?: throw NoAnswer()
        }
    }
}

private fun told(
    message: StoredMessage,
    own: OwnNumbers,
): Told {
    val prints = printsOf(message, own)
    return Told(message, prints.exact, prints.fingerprint)
}

// The stricter rule of a bin entry: with fewer equal messages than it counted, the missing one may be it.
private fun mayPoint(
    note: MessageDecisionRow,
    equal: Int,
): Boolean = note.binAt == null || note.identicalCount.let { it != null && equal >= it }

// Held no longer than for the one question, as the store is asked in between.
private suspend fun <T> DatabaseAccess.question(asked: suspend UserDao.() -> T): T = requireUser { it.dao().asked() }

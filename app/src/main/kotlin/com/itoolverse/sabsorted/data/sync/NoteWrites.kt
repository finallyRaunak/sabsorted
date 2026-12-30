// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The writes of a note plan, inside one transaction on user.db. A decision may have been made since the plan,
// so each note is read again.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDao

/** Applies [plan] under the change number [seq]. True when a note was written. */
@Suppress("TooManyFunctions") // One for each thing a plan asks, and one to tell what it would do.
internal class NoteWrites(
    private val dao: UserDao,
    private val seq: Long,
    private val nowMs: Long,
) {
    var wrote = false
        private set

    /** The messages that [plan] would give a note, or a part of one, as far as the notes show now. */
    suspend fun takers(plan: NotePlan): List<MessageRef> {
        val claims = claims(plan)
        val links =
            plan.links.flatMap { link ->
                val note = note(link.noteId)
                link.ids
                    .filterNot { it in link.decided || isClaimed(claims, note, it) || isHeld(it, note) }
                    .map { MessageRef(note.kind, it) }
            }
        val follows =
            claims.keys.mapNotNull { follow ->
                val note = note(follow.noteId)
                follow.to.takeIf {
                    note.mayLetSomethingFollow() && !isHeld(follow.to.id, note, follow.exactPrint)
                }
            }
        return (links + follows).distinct()
    }

    // Ids are emptied before they are given to other notes, which the unique index asks.
    suspend fun apply(plan: NotePlan) {
        plan.unlink.forEach { planned ->
            val note = note(planned.id)
            if (note == planned) unlink(note)
        }
        val claims = claims(plan)
        plan.links.forEach { link(it, claims) }
        claims.keys.forEach { follow(it) }
        plan.counts.forEach { count ->
            val note = note(count.noteId)
            // One that was never counted takes a count only at a message: without one, the count would let
            // it move to a message that may not be the one that was binned.
            val mayCount = note.identicalCount != null || note.providerId != null
            if (note.binAt != null && mayCount && count.equal > (note.identicalCount ?: 0)) {
                update(note.copy(identicalCount = count.equal))
            }
        }
    }

    // Each message that fits notes compatibly goes to the first of them, the one acted on last, also when that
    // one has nothing to carry there: an older note must not bring back what was taken off since. With each, the
    // number of that act. A note that only hides claims nothing: it cannot follow, and would only keep an older
    // note's star or "not spam" from the message.
    private suspend fun claims(plan: NotePlan): Map<NotePlan.Follow, Long> =
        plan.follows
            .map { it to note(it.noteId) }
            .filterNot { (_, note) -> note.onlyHides() }
            .distinctBy { (follow, _) -> follow.to }
            .associate { (follow, note) -> follow to (note.decidedSeq ?: 0L) }

    // Whether a note acted on later than [note] has claimed the message, which comes before an exact match.
    private fun isClaimed(
        claims: Map<NotePlan.Follow, Long>,
        note: MessageDecisionRow,
        id: Long,
    ) = claims.any { (follow, seq) -> follow.to == MessageRef(note.kind, id) && seq > (note.decidedSeq ?: 0L) }

    // One note to one message: the lowest id that no other decision holds.
    private suspend fun link(
        link: NotePlan.Link,
        claims: Map<NotePlan.Follow, Long>,
    ) {
        val note = note(link.noteId)
        val tooFew = note.binAt != null && (note.identicalCount ?: Int.MAX_VALUE) > link.ids.size
        if (note.providerId != null || tooFew) return
        val free = link.ids.filterNot { it in link.decided || isClaimed(claims, note, it) }
        val id = free.firstOrNull { !isHeld(it, note) } ?: return
        val holder = at(note.kind, id)
        if (holder != null) unlink(holder)
        update(
            note.copy(
                providerId = id,
                unmatchedSince = null,
                // The days of a bin entry count from the moment it is matched again.
                binAt = note.binAt?.let { nowMs },
                country =
                    note.country
                        ?: holder?.takeIf { it.exactPrint == note.exactPrint || it.exactPrint in link.prints }?.country,
            ),
        )
    }

    // A note of another message gives way, and so does one that records only a country, but not to another
    // such note: the two would change places at every write. A note of another recipe cannot be compared, and
    // stays.
    private suspend fun isHeld(
        id: Long,
        note: MessageDecisionRow,
        exactPrint: String = note.exactPrint,
    ): Boolean {
        val holder = at(note.kind, id) ?: return false
        val stays = holder.exactPrint == exactPrint && (holder.decidedAt != null || note.decidedAt == null)
        return holder.recipe != PRINT_RECIPE || stays
    }

    private suspend fun follow(follow: NotePlan.Follow) {
        val note = note(follow.noteId)
        val claimed = isHeld(follow.to.id, note, follow.exactPrint)
        if (note.providerId != null || claimed || !note.mayLetSomethingFollow()) return
        at(note.kind, follow.to.id)?.let { unlink(it) }
        dao.insertNote(
            MessageDecisionRow(
                kind = note.kind,
                providerId = follow.to.id,
                fingerprint = follow.fingerprint,
                exactPrint = follow.exactPrint,
                recipe = PRINT_RECIPE,
                dateMs = follow.dateMs,
                starredAt = note.starredAt,
                correctedCategory = note.correctedCategory,
                country = note.country,
                notSpamAt = note.notSpamAt,
                keptAt = note.keptAt,
                decidedAt = note.decidedAt,
                decidedSeq = note.decidedSeq,
                changeSeq = seq,
            ),
        )
        update(
            note.copy(starredAt = null, correctedCategory = null, country = null, notSpamAt = null, keptAt = null),
        )
    }

    /**
     * A note made while a part of its message could not be read takes the prints of the message as it is read
     * now, and nothing else of it changes. Gives the note of the message as it is after that.
     */
    suspend fun reprint(
        one: Told,
        note: MessageDecisionRow?,
        own: OwnNumbers,
    ): MessageDecisionRow? {
        val isBehind =
            note != null &&
                note.recipe == PRINT_RECIPE &&
                note.exactPrint != one.exactPrint &&
                isPrintOf(note.exactPrint, one.message, own)
        if (!isBehind) return note
        val after = note.copy(exactPrint = one.exactPrint, fingerprint = one.fingerprint)
        update(after)
        return after
    }

    /** The SIM's country is written once, so that a later change of the setting leaves this key (DATA-41). */
    suspend fun recordCountry(
        one: Told,
        note: MessageDecisionRow?,
        country: String,
    ) {
        if (note == null) {
            val ref = one.message.ref
            insert(
                MessageDecisionRow(
                    kind = ref.kind,
                    providerId = ref.id,
                    fingerprint = one.fingerprint,
                    exactPrint = one.exactPrint,
                    recipe = PRINT_RECIPE,
                    dateMs = one.message.dateMs,
                    country = country,
                    changeSeq = seq,
                ),
            )
        } else if (note.exactPrint == one.exactPrint && note.country == null) {
            update(note.copy(country = country))
        }
    }

    private suspend fun note(id: Long) = dao.notesById(listOf(id)).single()

    private suspend fun at(
        kind: MessageKind,
        id: Long,
    ) = dao.notesAt(kind, listOf(id)).singleOrNull()

    private suspend fun unlink(note: MessageDecisionRow) = update(note.copy(providerId = null, unmatchedSince = nowMs))

    private suspend fun update(note: MessageDecisionRow) {
        dao.updateNote(note.copy(changeSeq = seq))
        wrote = true
    }

    private suspend fun insert(note: MessageDecisionRow) {
        dao.insertNote(note.copy(changeSeq = seq))
        wrote = true
    }
}

private fun MessageDecisionRow.onlyHides() =
    !mayLetSomethingFollow() && listOf(binAt, archivedAt, markedSpamAt).any { it != null }

internal fun MessageDecisionRow.mayLetSomethingFollow() =
    listOf(starredAt, correctedCategory, country, notSpamAt, keptAt).any { it != null }

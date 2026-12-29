// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The writes of a note plan, inside one transaction on user.db. A decision may have been made since the plan,
// so each note is read again.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDao

/** Applies [plan] under the change number [seq]. True when a note was written. */
internal class NoteWrites(
    private val dao: UserDao,
    private val seq: Long,
    private val nowMs: Long,
) {
    var wrote = false
        private set

    // Ids are emptied before they are given to other notes, which the unique index asks.
    suspend fun apply(plan: NotePlan) {
        plan.unlink.forEach { planned ->
            val note = note(planned.id)
            if (note == planned) unlink(note)
        }
        plan.links.forEach { link(it) }
        plan.follows.forEach { follow(it) }
        plan.counts.forEach { count ->
            val note = note(count.noteId)
            if (note.binAt != null && count.equal > (note.identicalCount ?: 0)) {
                update(note.copy(identicalCount = count.equal))
            }
        }
    }

    // One note to one message: the lowest id that no other decision holds.
    private suspend fun link(link: NotePlan.Link) {
        val note = note(link.noteId)
        if (note.providerId != null) return
        if (note.binAt != null && (note.identicalCount ?: Int.MAX_VALUE) > link.ids.size) return
        for (id in link.ids) {
            val holder = at(note.kind, id)
            // A note of another message, or one that records only a country, gives way.
            if (holder != null && holder.exactPrint == note.exactPrint && holder.decidedAt != null) continue
            if (holder != null) unlink(holder)
            update(
                note.copy(
                    providerId = id,
                    unmatchedSince = null,
                    // The days of a bin entry count from the moment it is matched again.
                    binAt = note.binAt?.let { nowMs },
                    country = note.country ?: holder?.takeIf { it.exactPrint == note.exactPrint }?.country,
                ),
            )
            return
        }
    }

    private suspend fun follow(follow: NotePlan.Follow) {
        val note = note(follow.noteId)
        val holder = at(note.kind, follow.to.id)
        val claimed = holder != null && holder.exactPrint == follow.exactPrint && holder.decidedAt != null
        if (note.providerId != null || claimed || !note.mayLetSomethingFollow()) return
        if (holder != null) unlink(holder)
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
                changeSeq = seq,
            ),
        )
        update(
            note.copy(starredAt = null, correctedCategory = null, country = null, notSpamAt = null, keptAt = null),
        )
    }

    private fun MessageDecisionRow.mayLetSomethingFollow() =
        listOf(starredAt, correctedCategory, country, notSpamAt, keptAt).any { it != null }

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

    private suspend fun unlink(note: MessageDecisionRow) =
        update(note.copy(providerId = null, unmatchedSince = nowMs))

    private suspend fun update(note: MessageDecisionRow) {
        dao.updateNote(note.copy(changeSeq = seq))
        wrote = true
    }

    private suspend fun insert(note: MessageDecisionRow) {
        dao.insertNote(note.copy(changeSeq = seq))
        wrote = true
    }
}

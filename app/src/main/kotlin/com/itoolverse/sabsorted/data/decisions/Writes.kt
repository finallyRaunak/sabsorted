// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The writes of an act, inside its transaction on user.db.

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.repository.SpamRule
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category

/** Sets one part of the note of [seen]. A note is made only when there is something to write on it. */
internal suspend fun <V> Change.onNote(
    seen: Seen,
    nowMs: Long,
    field: NoteField<V>,
    value: (V) -> V,
) {
    // Only the note of exactly this message.
    val note =
        dao
            .notesAt(
                seen.ref.kind,
                listOf(seen.ref.id),
            ).singleOrNull()
            // Or the note looked up before, given a new print of the same message since then.
            ?.takeIf { it.exactPrint == seen.exactPrint || (it.id == seen.noteId && it.dateMs == seen.dateMs) }
    val before = if (note != null) field.get(note) else field.blank
    val after = value(before)
    if (after != before) {
        val made = if (note == null) newNote(seen, nowMs) else null
        val id = note?.id ?: checkNotNull(made).id
        val slot = NoteSlot(id, field, nowMs)
        // Before the field, so that Undo takes the field back first and then finds the new note empty.
        made?.replaced?.let { did(StandInSlot(id, it, slot.key, nowMs), before = false, written = true) }
        set(slot, after)
    } else if (note != null) {
        kept += NoteSlot(note.id, field, nowMs).key
    }
}

/** A note made by an act. [replaced] is one that may be of the same message, as it was. */
private class NewNote(
    val id: Long,
    val replaced: MessageDecisionRow?,
)

// A note that another message left at this id is unlinked whole, never written over (DATA-10). While a part of
// the message cannot be read, one of the same date may be its own, made when it could. The person has just
// acted on a message that shows, so nothing in that note may hide it later.
private suspend fun Change.newNote(
    seen: Seen,
    nowMs: Long,
): NewNote {
    var replaced: MessageDecisionRow? = null
    dao.notesAt(seen.ref.kind, listOf(seen.ref.id)).forEach {
        val unlinked = it.copy(providerId = null, unmatchedSince = nowMs, changeSeq = seq)
        val mayBeThis = seen.isPartUnread && it.dateMs == seen.dateMs
        if (mayBeThis) replaced = it
        dao.updateNote(if (mayBeThis) unlinked.showing() else unlinked)
    }
    val id =
        dao.insertNote(
            MessageDecisionRow(
                kind = seen.ref.kind,
                providerId = seen.ref.id,
                fingerprint = seen.fingerprint,
                exactPrint = seen.exactPrint,
                recipe = PRINT_RECIPE,
                dateMs = seen.dateMs,
                country = seen.country,
                decidedAt = nowMs,
                changeSeq = seq,
            ),
        )
    wrote("new:$id")
    return NewNote(id, replaced)
}

private fun MessageDecisionRow.showing() =
    copy(binAt = null, identicalCount = null, archivedAt = null, markedSpamAt = null)

/** Puts a rule or list entry in force; one in force already keeps the time it was made. */
internal suspend fun Change.enliven(
    slot: LifeSlot,
    nowMs: Long,
) {
    if (slot.read(dao).isLive) kept += slot.key else set(slot, Life(nowMs, null))
}

internal suspend fun Change.remove(
    slot: LifeSlot,
    nowMs: Long,
) {
    val life = slot.read(dao)
    if (life != null && life.removedAt == null) set(slot, Life(life.createdAt, nowMs))
}

/**
 * Ending trust is an act of the person, so the sender's rule counts again, also for messages that were held
 * from it: it takes this change's number. When it was made stays.
 */
internal suspend fun Change.countAgain(senderKey: String) {
    val rule =
        dao.spamRules().firstOrNull {
            it.ruleType == SpamRuleType.SENDER && it.value == senderKey && it.removedAt == null
        } ?: return
    dao.upsertSpamRule(SpamRuleRow(rule.id, rule.ruleType, rule.value, rule.createdAt, null, seq))
}

/** A new choice for the sender ends the one before. Two never share a time, also when the clock stands. */
internal suspend fun Change.correct(
    senderKey: String,
    category: Category,
    nowMs: Long,
) {
    val ofSender = dao.corrections().filter { it.senderKey == senderKey }
    // The choice that is in force already is not made anew.
    val live = ofSender.singleOrNull { it.removedAt == null }
    if (live != null && live.category == category) {
        kept += CorrectionSlot(senderKey, category, live.createdAt).key
        return
    }
    val at = maxOf(nowMs, (ofSender.maxOfOrNull { it.createdAt } ?: 0) + 1)
    together {
        ofSender.filter { it.removedAt == null }.forEach {
            set(CorrectionSlot(senderKey, it.category, it.createdAt), Life(it.createdAt, at))
        }
        set(CorrectionSlot(senderKey, category, at), Life(at, null))
    }
}

// SPAM-4. In a group no rule or list entry of a member changes.
internal suspend fun Change.notSpam(
    seen: Seen,
    now: Long,
) {
    val caughtBy =
        dao.spamRules().filter {
            val catches =
                when (it.ruleType) {
                    SpamRuleType.SENDER -> it.value == seen.senderKey

                    // Without a row every word rule may, so that the choice made now stands above it.
                    SpamRuleType.WORDS -> seen.wordRuleIds?.contains(it.id) != false
                }
            it.removedAt == null && catches
        }
    val newestRule = caughtBy.maxOfOrNull { it.createdAt } ?: 0
    onNote(seen, now, SPAM) {
        // One said already that stands above every rule that catches it is left as it is.
        val stands = it.markedAt == null && it.notSpamAt != null && it.notSpamAt > newestRule
        val newerThan = maxOf(newestRule, it.markedAt ?: 0) + 1
        if (stands) it else SpamChoice(null, maxOf(now, newerThan, it.notSpamAt ?: 0))
    }
    val key = seen.senderKey
    if (key != null && !isGroupChat(seen.chatKey)) {
        remove(SpamSlot(SpamRuleType.SENDER, key, now), now)
        enliven(ListSlot(key, SenderList.NOT_SPAM, now), now)
    }
}

/** A rule of user.db as a list shows it. */
internal fun SpamRuleRow.shown(): SpamRule {
    val bySender = ruleType == SpamRuleType.SENDER
    return SpamRule(id, value.takeIf { bySender }, if (bySender) emptyList() else wordsOf(value), createdAt)
}

/**
 * False, changing nothing, when the rule with the number of [shown] is not that rule: a user.db that replaced
 * another numbers its rules anew.
 */
internal suspend fun Change.removeRule(
    shown: SpamRule,
    now: Long,
): Boolean {
    val rule =
        dao.spamRules().firstOrNull {
            val here = it.shown()
            it.id == shown.id &&
                here.createdAt == shown.createdAt &&
                here.senderKey == shown.senderKey &&
                here.words == shown.words
        } ?: return false
    remove(SpamSlot(rule.ruleType, rule.value, now), now)
    return true
}

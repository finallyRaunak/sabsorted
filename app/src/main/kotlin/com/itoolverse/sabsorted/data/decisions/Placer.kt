// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.Warning

/** The result of one message with the person's decisions applied (DATA-12). */
class Effect(
    val category: Category?,
    val reason: Reason?,
    val placement: MessagePlace,
    val warnings: Set<Warning>,
)

private class Spot(
    val placement: MessagePlace,
    val reason: Reason?,
)

/**
 * The one function that says where a message is listed and what it shows. [row] holds what the rules said
 * without the person. [note] counts only when it is of exactly this message.
 */
fun place(
    row: MessageRow,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Effect {
    val own = note?.takeIf { it.exactPrint == row.exactPrint }
    val spot = spotOf(row, own, decisions)
    val moved = own?.correctedCategory
    val chosen = correctionFor(row, decisions)
    val reason =
        spot.reason ?: when {
            moved != null -> Reason.USER_MOVED_MESSAGE
            chosen != null -> Reason.USER_MOVED_SENDER
            else -> row.ruleReason
        }
    return Effect(moved ?: chosen ?: row.ruleCategory, reason, spot.placement, warningsOf(row, own, decisions))
}

// First match wins.
private fun spotOf(
    row: MessageRow,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Spot {
    if (note?.binAt != null) return Spot(MessagePlace.BIN, null)
    if (isBlocked(row, decisions)) return Spot(MessagePlace.BLOCKED, Reason.USER_BLOCKED_SENDER)
    val spam = spamStep(row, note, decisions)
    val placement =
        when {
            spam == Reason.USER_MARKED_SPAM || spam == Reason.USER_SPAM_RULE -> MessagePlace.SPAM
            note?.archivedAt != null -> MessagePlace.ARCHIVE
            else -> MessagePlace.INBOX
        }
    return Spot(placement, spam)
}

// A key that was made with India assumed may be of somebody else when a SIM of another country is in.
private fun actingKey(
    row: MessageRow,
    decisions: DecisionSnapshot,
): String? = row.senderKey.takeUnless { row.keyAssumed && decisions.anyAbroad }

private fun isBlocked(
    row: MessageRow,
    decisions: DecisionSnapshot,
) = row.box.isIncoming && decisions.isListed(actingKey(row, decisions), SenderList.BLOCKED)

private fun correctionFor(
    row: MessageRow,
    decisions: DecisionSnapshot,
): Category? = actingKey(row, decisions)?.let { decisions.correctionAt(it, row.dateMs) }

/** What the mark and the rules come to: a reason for Spam, one for what held them back, or null. */
private fun spamStep(
    row: MessageRow,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Reason? {
    // RULE-63: never a message with a code. One not yet sorted may have one.
    if (row.codeProtected || row.ruleCategory == null) return null
    val notSpamAt = note?.notSpamAt
    val markedAt = note?.markedSpamAt
    val rules = ruleTimes(row, decisions)

    fun stands(at: Long) = notSpamAt == null || at > notSpamAt
    val marked = markedAt != null && stands(markedAt)
    val caught = rules.any(::stands)
    val trusted = decisions.isListed(row.senderKey, SenderList.TRUSTED)
    return when {
        marked -> Reason.USER_MARKED_SPAM
        caught && !(trusted && markedAt != null) -> if (trusted) Reason.USER_TRUSTED_SENDER else Reason.USER_SPAM_RULE
        markedAt != null || rules.isNotEmpty() -> Reason.USER_NOT_SPAM
        else -> null
    }
}

/** When each rule of the person that acts on [row] was made. */
private fun ruleTimes(
    row: MessageRow,
    decisions: DecisionSnapshot,
): List<Long> {
    if (!row.box.isIncoming) return emptyList()
    val ofSender = actingKey(row, decisions)?.let(decisions::senderSpamRule)
    val ofWords = wordRuleIds(row).mapNotNull(decisions::wordRule)
    val lostAt = decisions.derivedLostAt
    // What was showing before derived.db was lost is not known, so older rules leave older messages alone.
    return (listOfNotNull(ofSender) + ofWords)
        .filter { lostAt == null || row.dateMs >= lostAt || it.createdAt > lostAt }
        .map { it.createdAt }
}

private fun wordRuleIds(row: MessageRow): List<Long> = row.wordRuleIds.split(',').mapNotNull(String::toLongOrNull)

private fun warningsOf(
    row: MessageRow,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Set<Warning> {
    val byRules = warningsFrom(row.ruleWarnings) - Warning.POSSIBLE_SCAM
    val scam =
        row.scamFinding != null &&
            note?.notSpamAt == null &&
            !decisions.isListed(row.senderKey, SenderList.TRUSTED) &&
            !decisions.isListed(row.senderKey, SenderList.NOT_SPAM)
    return if (scam) byRules + Warning.POSSIBLE_SCAM else byRules
}

/** How the warning columns of a row are written: each name with a comma after it. */
fun warningsText(warnings: Set<Warning>): String = warnings.sorted().joinToString("") { "${it.name}," }

fun warningsFrom(text: String): Set<Warning> =
    text.split(',').mapNotNullTo(mutableSetOf()) { name -> Warning.entries.firstOrNull { it.name == name } }

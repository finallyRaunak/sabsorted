// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

@file:Suppress("MatchingDeclarationName") // Named for the function; the class is only its answer.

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
): Effect = placeHeld(row, row.heldSeq, note, decisions)

/** [place] with another `held_seq` than the row has. */
internal fun placeHeld(
    row: MessageRow,
    heldSeq: Long,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Effect {
    val own = note?.takeIf { it.exactPrint == row.exactPrint }
    val spot = spotOf(row, heldSeq, own, decisions)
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
    heldSeq: Long,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Spot {
    val spam = spamStep(row, heldSeq, note, decisions)
    return when {
        note?.binAt != null -> Spot(MessagePlace.BIN, null)
        isBlocked(row, decisions) -> Spot(MessagePlace.BLOCKED, Reason.USER_BLOCKED_SENDER)
        spam == Reason.USER_MARKED_SPAM || spam == Reason.USER_SPAM_RULE -> Spot(MessagePlace.SPAM, spam)
        note?.archivedAt != null -> Spot(MessagePlace.ARCHIVE, spam)
        else -> Spot(MessagePlace.INBOX, spam)
    }
}

// A key that was made with India assumed may be of somebody else when a SIM of another country is in.
internal fun actingKey(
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

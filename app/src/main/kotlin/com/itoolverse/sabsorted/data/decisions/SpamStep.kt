// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The mark and the spam rules of the person, as they bear on one row.

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.hasUnreadText
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Reason

/** What the mark and the rules come to: a reason for Spam, one for what held them back, or null. */
internal fun spamStep(
    row: MessageRow,
    heldSeq: Long,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Reason? {
    // RULE-63: never a message with a code. One not yet sorted may have one.
    if (row.codeProtected || row.ruleCategory == null) return null
    val notSpamAt = note?.notSpamAt
    val markedAt = note?.markedSpamAt
    // Nor does a rule move one whose text cannot be read, as that may hold one. A mark on the message stays.
    val rules = if (hasUnreadText(row.contentPrints)) emptyList() else rulesOn(row, decisions)

    fun stands(at: Long) = notSpamAt == null || at > notSpamAt
    val standing = rules.filter { stands(it.createdAt) }
    return when {
        markedAt != null && stands(markedAt) -> {
            Reason.USER_MARKED_SPAM
        }

        standing.isEmpty() -> {
            Reason.USER_NOT_SPAM.takeIf { markedAt != null || rules.isNotEmpty() }
        }

        decisions.isListed(row.senderKey, SenderList.TRUSTED) -> {
            if (markedAt == null) Reason.USER_TRUSTED_SENDER else Reason.USER_NOT_SPAM
        }

        standing.any { mayMove(it, heldSeq) } -> {
            Reason.USER_SPAM_RULE
        }

        else -> {
            Reason.USER_NOT_SPAM.takeIf { markedAt != null }
        }
    }
}

// RULE-51: a sender rule does not move what was showing since it last changed. It still says why it might.
private fun mayMove(
    rule: SpamRuleRow,
    heldSeq: Long,
) = rule.ruleType != SpamRuleType.SENDER || rule.changeSeq > heldSeq

/** The rules of the person that act on [row]. */
private fun rulesOn(
    row: MessageRow,
    decisions: DecisionSnapshot,
): List<SpamRuleRow> {
    if (!row.box.isIncoming) return emptyList()
    val ofSender = actingKey(row, decisions)?.let(decisions::senderSpamRule)
    val ofWords = wordRuleIds(row).mapNotNull(decisions::wordRule)
    val lostAt = decisions.derivedLostAt
    // What was showing before derived.db was lost is not known, so older rules leave older messages alone.
    return (listOfNotNull(ofSender) + ofWords)
        .filter { lostAt == null || row.dateMs >= lostAt || it.createdAt > lostAt }
}

internal fun wordRuleIds(row: MessageRow): List<Long> = row.wordRuleIds.split(',').mapNotNull(String::toLongOrNull)

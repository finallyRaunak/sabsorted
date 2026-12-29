// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Steps 1 to 5 of RULE-15, in their order, with the conflicts of RULE-48.

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.EarlierPlace
import com.itoolverse.sabsorted.parser.EarlierResult
import com.itoolverse.sabsorted.parser.Evidence
import com.itoolverse.sabsorted.parser.PersonDecisions
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SpamRule
import com.itoolverse.sabsorted.parser.WordSpamRule
import com.itoolverse.sabsorted.parser.sender.senderIdentity
import com.itoolverse.sabsorted.parser.spam.RuleGuards
import com.itoolverse.sabsorted.parser.spam.matchesRule
import com.itoolverse.sabsorted.parser.text.MessageText
import java.time.Instant

/** One of the person's rules that matches; [word] is the entry of a word rule that did. */
internal class RuleHit(
    val createdAt: Instant,
    val word: String?,
)

/** `Not spam` is not weighed here, nor trust: those are steps 3 and 4. */
internal fun ruleHits(
    rules: List<SpamRule>,
    sender: String?,
    text: MessageText,
    guards: RuleGuards,
): List<RuleHit> {
    val from = lazy { senderIdentity(sender) }
    return rules.mapNotNull { rule ->
        if (rule is WordSpamRule) {
            rule.words
                .firstOrNull { matchesRule(WordSpamRule(listOf(it), rule.createdAt), sender, text, guards, from) }
                ?.let { RuleHit(rule.createdAt, it) }
        } else {
            RuleHit(rule.createdAt, null).takeIf { matchesRule(rule, sender, text, guards, from) }
        }
    }
}

internal class PlacementDecision(
    val placement: Placement,
    /** Null when steps 1 to 7 did not match, so that the category gives the reason. */
    val reason: Reason? = null,
    val evidence: Evidence = Evidence(),
)

/** What still matches once a `Not spam` is weighed against it, and what that held back. */
private class Weighed(
    decisions: PersonDecisions,
    codeProtected: Boolean,
    rules: List<RuleHit>,
) {
    private val notSpamAt = decisions.notSpamAt
    private val marked = decisions.markedSpamAt.takeUnless { codeProtected }
    val mark = marked != null && (notSpamAt == null || marked > notSpamAt)
    val rule = rules.firstOrNull { notSpamAt == null || it.createdAt > notSpamAt }

    /** Step 3 holds: without the `Not spam` a step it counts against would have put the message in Spam. */
    val notSpamHeld =
        (marked != null && !mark && (decisions.trusted || rule == null)) ||
            (rule == null && rules.isNotEmpty())
}

/**
 * A message that was showing is not moved by an older rule (RULE-51), but where trust or `Not spam`
 * holds one back, that is still the reason.
 */
internal fun placementFor(
    decisions: PersonDecisions,
    codeProtected: Boolean,
    rules: List<RuleHit>,
    earlier: EarlierResult?,
): PlacementDecision {
    val all = decide(decisions, codeProtected, rules)
    if (earlier?.place != EarlierPlace.SHOWN) return all
    val newer = rules.filter { it.createdAt > earlier.sortedAt }
    val held = all.reason == Reason.USER_TRUSTED_SENDER || all.reason == Reason.USER_NOT_SPAM
    return if (held) all else decide(decisions, codeProtected, newer)
}

private fun decide(
    decisions: PersonDecisions,
    codeProtected: Boolean,
    rules: List<RuleHit>,
): PlacementDecision {
    val weighed = Weighed(decisions, codeProtected, rules)
    val rule = weighed.rule
    return when {
        // 1
        decisions.blocked -> {
            PlacementDecision(Placement.BLOCKED, Reason.USER_BLOCKED_SENDER)
        }

        // 2
        weighed.mark -> {
            PlacementDecision(Placement.SPAM, Reason.USER_MARKED_SPAM)
        }

        // 3
        weighed.notSpamHeld -> {
            PlacementDecision(Placement.INBOX, Reason.USER_NOT_SPAM)
        }

        // 4
        decisions.trusted && rule != null -> {
            PlacementDecision(Placement.INBOX, Reason.USER_TRUSTED_SENDER)
        }

        // 5
        rule != null -> {
            PlacementDecision(Placement.SPAM, Reason.USER_SPAM_RULE, Evidence(words = rule.word))
        }

        else -> {
            PlacementDecision(Placement.INBOX)
        }
    }
}

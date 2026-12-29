// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// When the words of a message may put it in Spam on their own (RULE-40).

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.text.Link
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

/** An automatic pattern that the words match. It says nothing about who the sender is. */
internal class SpamHit(
    val finding: SpamFinding,
) {
    val reason: Reason
        get() =
            when (finding) {
                SpamFinding.ACCOUNT_THREAT,
                SpamFinding.POWER_CUT,
                SpamFinding.PRIZE,
                SpamFinding.EASY_MONEY,
                SpamFinding.APP_FILE,
                -> Reason.SPAM_SCAM_PATTERN

                SpamFinding.BETTING,
                SpamFinding.LOANS_OR_CARDS,
                SpamFinding.PROPERTY,
                -> Reason.SPAM_BULK_NUMBER
            }
}

private val LAKHS = Phrases("lakh", "lakhs", "lac", "crore", "crores", "लाख", "करोड़")

/** A sum such as `25 lakh`, written with no rupee sign and so read as no amount. */
internal fun namesLakhs(text: MessageText): Boolean =
    LAKHS.all(text).any { sum ->
        val count = text.words.getOrNull(sum.first - 1)?.text
        count != null && count.all { it.isDigit() || it == '.' || it == ',' }
    }

/** What the patterns look at besides the sender. */
internal class PatternInput(
    val text: MessageText,
    val links: List<Link>,
    hasCallBackNumber: Boolean,
) {
    val hasLink = links.isNotEmpty()
    val hasLinkOrNumber = hasLink || hasCallBackNumber
    val hasAmount = text.words.any { it.amount != null }
}

/** One row of RULE-40, with what stops it. */
internal class SpamPattern(
    val finding: SpamFinding,
    val stops: Set<Stop>,
    val matches: (PatternInput) -> Boolean,
)

/** The first pattern that matches, the scam patterns before the bulk ones (RULE-15). */
internal fun findPattern(
    text: MessageText,
    links: List<Link>,
    hasCallBackNumber: Boolean,
): SpamHit? {
    val input = PatternInput(text, links, hasCallBackNumber)
    val stops = stopsIn(text)
    return (SCAM_PATTERNS + BULK_PATTERNS)
        .firstOrNull { pattern -> pattern.stops.none(stops::contains) && pattern.matches(input) }
        ?.let { SpamHit(it.finding) }
}

/**
 * Conditions 1 to 5 of RULE-40; a matching pattern is the sixth. Anything not known gives false.
 * [senderNotSpam] is a "Not spam" for one of the sender's messages.
 */
internal fun mayBeAutomaticSpam(
    kind: SenderKind,
    facts: SenderFacts,
    trusted: Boolean,
    senderNotSpam: Boolean,
    codeProtected: Boolean,
): Boolean =
    kind == SenderKind.PHONE_NUMBER &&
        facts.savedContact == Known.NO &&
        facts.nearContact == Known.NO &&
        facts.wroteTo == Known.NO &&
        !trusted &&
        !senderNotSpam &&
        !codeProtected

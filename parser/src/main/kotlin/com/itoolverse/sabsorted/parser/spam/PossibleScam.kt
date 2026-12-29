// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// When the words of a message may mark it as a possible scam (RULE-40).

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.text.Link
import com.itoolverse.sabsorted.parser.text.MessageText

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
): SpamFinding? {
    val input = PatternInput(text, links, hasCallBackNumber)
    val stops = stopsIn(text)
    return (SCAM_PATTERNS + BULK_PATTERNS)
        .firstOrNull { pattern -> pattern.stops.none(stops::contains) && pattern.matches(input) }
        ?.finding
}

/**
 * Conditions 1 to 5 of RULE-40; a matching pattern is the sixth. Anything not known gives false.
 * [notSpam] is a "Not spam" for this message or for one of the sender's.
 */
internal fun mayBeMarked(
    kind: SenderKind,
    facts: SenderFacts,
    trusted: Boolean,
    notSpam: Boolean,
    codeProtected: Boolean,
): Boolean =
    kind == SenderKind.PHONE_NUMBER &&
        facts.savedContact == Known.NO &&
        facts.nearContact == Known.NO &&
        facts.wroteTo == Known.NO &&
        !trusted &&
        !notSpam &&
        !codeProtected

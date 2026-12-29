// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// A failure word stops the movement in its sentence, unless the money paid for that failure.

private val FAILURES =
    Phrases(
        "failed",
        "declined",
        "requested",
        "unsuccessful",
        "not successful",
        "could not be processed",
        "not processed",
        "विफल",
        "असफल",
        "फेल",
        "fail ho",
        "fail {hua}",
    )
private val CHARGES = Phrases("charge", "charges", "charged", "fee", "penalty", "शुल्क")
private val PAID_FOR = setOf("for", "towards")

// More than one sentence has any use for; a bound, so that a long run is read once.
private const val PER_SENTENCE = 4

internal class Failures(
    private val text: MessageText,
) {
    private val failed = bySentence()
    private val charges = CHARGES.all(text).groupBy { sentence(it.first) }

    // How many `for` and `towards` stand before each word.
    private val links =
        text.words.runningFold(0) { count, word -> if (word.text in PAID_FOR) count + 1 else count }

    fun stops(movement: Match): Boolean =
        failed[sentence(movement.first)].orEmpty().take(PER_SENTENCE).any { failure ->
            !isChargedBefore(failure, movement) && !isPaidFor(movement, failure)
        }

    private fun sentence(index: Int) = text.words[index].sentence

    // `as requested` is no failure, and neither is one that only may happen: `if failed`.
    private fun bySentence(): Map<Int, List<Match>> {
        val firstIf = HashMap<Int, Int>()
        text.words.forEachIndexed { index, word -> if (word.text == "if") firstIf.putIfAbsent(word.sentence, index) }
        return FAILURES
            .all(text)
            .filterNot { text.words[it.first].text == "requested" && text.words.getOrNull(it.first - 1)?.text == "as" }
            .filterNot { (firstIf[sentence(it.first)] ?: it.first) < it.first }
            .groupBy { sentence(it.first) }
    }

    // `towards charges, mandate not processed`. The movement word `charged` is not such a charge itself.
    private fun isChargedBefore(
        failure: Match,
        movement: Match,
    ): Boolean =
        charges[sentence(failure.first)]
            .orEmpty()
            .take(PER_SENTENCE)
            .any { it.first < failure.first && it.first !in movement.first..movement.last }

    // `charged for unsuccessful auto-debit`.
    private fun isPaidFor(
        movement: Match,
        failure: Match,
    ): Boolean {
        val from = minOf(movement.last, failure.last) + 1
        val to = maxOf(movement.first, failure.first)
        return from < to && links[to] > links[from]
    }
}

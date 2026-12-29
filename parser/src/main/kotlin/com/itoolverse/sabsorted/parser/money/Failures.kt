// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// A failure word stops the movement in its sentence, unless the money paid for that failure.
// Where that is in doubt the payment failed: reading a failed one as money moved is the worse fault.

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
private val CHARGES = setOf("charge", "charges", "charged", "fee", "penalty", "शुल्क")
private val PAID_FOR = setOf("for", "towards")

// More than one sentence has any use for; a bound, so that a long run is read once.
private const val PER_SENTENCE = 4

internal class Failures(
    private val text: MessageText,
) {
    private val failed = bySentence()

    // How many charge words stand before each word.
    private val charges =
        text.words.runningFold(0) { count, word -> if (word.text in CHARGES) count + 1 else count }

    fun stops(movement: Match): Boolean =
        failed[sentence(movement.first)].orEmpty().take(PER_SENTENCE).any { failure ->
            !isPaidFor(failure) && !isChargeBetween(movement, failure)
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

    // `charged for unsuccessful auto-debit`, but not `for Netflix failed`.
    private fun isPaidFor(failure: Match): Boolean {
        val before = text.words.getOrNull(failure.first - 1)
        return before != null && before.sentence == sentence(failure.first) && before.text in PAID_FOR
    }

    // `towards charges, mandate not processed`. The movement word `charged` stands outside the range.
    private fun isChargeBetween(
        movement: Match,
        failure: Match,
    ): Boolean {
        val from = minOf(movement.last, failure.last) + 1
        val to = maxOf(movement.first, failure.first)
        return from < to && charges[to] > charges[from]
    }
}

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

// `no charges apply` names no charge.
private val NOTHING_CHARGED = setOf("no", "nil", "zero")

// What sets a failure apart from the charge: `charges since mandate failed`. So do a comma and `due to`.
private val REASONS = setOf("as", "since", "because")

// More than one sentence has any use for; a bound, so that a long run is read once.
private const val PER_SENTENCE = 4

internal class Failures(
    private val text: MessageText,
) {
    private val failed = bySentence()

    // For each word, the last charge word up to it, or -1.
    private val lastCharge =
        text.words.indices
            .runningFold(-1) { last, index -> if (isCharge(index)) index else last }
            .drop(1)

    // How many commas and words of reason stand up to each word.
    private val breaks =
        text.words.indices
            .runningFold(0) { count, index -> count + if (isBreak(index)) 1 else 0 }
            .drop(1)

    fun stops(movement: Match): Boolean =
        failed[sentence(movement.first)].orEmpty().take(PER_SENTENCE).any { failure ->
            !isPaidFor(failure) && !isSetApartFromCharge(movement, failure)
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

    private fun isCharge(index: Int): Boolean =
        text.words[index].text in CHARGES && text.words.getOrNull(index - 1)?.text !in NOTHING_CHARGED

    private fun isBreak(index: Int): Boolean {
        val word = text.words[index].text
        val reason = word in REASONS || (word == "due" && text.words.getOrNull(index + 1)?.text == "to")
        return reason || (index > 0 && ',' in text.between(index - 1, index))
    }

    // `towards charges, mandate not processed`, but not `for exam fee failed`. The movement word `charged`
    // is not such a charge itself.
    private fun isSetApartFromCharge(
        movement: Match,
        failure: Match,
    ): Boolean {
        val after = failure.first > movement.last
        var charge = lastCharge.getOrNull((if (after) failure.first else movement.first) - 1) ?: -1
        if (charge in movement.first..movement.last) charge = lastCharge.getOrNull(movement.first - 1) ?: -1
        return when {
            charge < 0 || sentence(charge) != sentence(failure.first) -> false
            after -> breaks[failure.first] > breaks[maxOf(charge, movement.last)]
            else -> charge > failure.last && breaks[charge] > breaks[failure.last]
        }
    }
}

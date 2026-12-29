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
        "could not be placed",
        "could not be completed",
        "was not done",
        "विफल",
        "असफल",
        "अस्वीकृत",
        "अस्वीकार",
        "नहीं हो सका",
        "नहीं हो पाया",
        "nahi ho saka",
        "nahi ho paya",
        "फेल",
        "fail ho",
        "fail {hua}",
    )
private val CHARGES = setOf("charge", "charges", "charged", "fee", "penalty", "शुल्क")
private val PAID_FOR = setOf("for", "towards")

// `failed, Rs 590 debited as charges`, `towards bounce charges`: the money paid for the failure.
private val AS = setOf("as", "towards")
private const val AS_REACH = 2

// These may speak of what the money was for: `debited, but your recharge could not be completed`.
private val OF_SOMETHING_ELSE = Phrases("could not be placed", "could not be completed", "was not done")
private val TURNS = setOf("but", "however", "lekin", "लेकिन")
private val PAYMENTS = setOf("payment", "transaction", "txn", "debit", "transfer")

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
            !isPaidFor(failure) && !isSetApartFromCharge(movement, failure) && !isOfSomethingElse(movement, failure) &&
                !isThenCharged(movement, failure)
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
            // `was not done by you` asks about a payment that was made.
            .filterNot { text.words[it.last].text == "done" && text.words.getOrNull(it.last + 1)?.text == "by" }
            .groupBy { sentence(it.first) }
    }

    // `charged for unsuccessful auto-debit`, but not `for Netflix failed`.
    private fun isPaidFor(failure: Match): Boolean {
        val before = text.words.getOrNull(failure.first - 1)
        return before != null && before.sentence == sentence(failure.first) && before.text in PAID_FOR
    }

    private fun isThenCharged(
        movement: Match,
        failure: Match,
    ): Boolean {
        val parted = failure.last < movement.first && breaks[movement.first] > breaks[failure.last]
        return parted &&
            (movement.last + 1 until text.words.size)
                .asSequence()
                .takeWhile { sentence(it) == sentence(movement.first) }
                .any { at -> isCharge(at) && (at - AS_REACH until at).any { text.words[it].text in AS } }
    }

    private fun isOfSomethingElse(
        movement: Match,
        failure: Match,
    ): Boolean =
        OF_SOMETHING_ELSE.at(text, failure.first) != null &&
            text.words[failure.first - 1].text !in PAYMENTS + TURNS &&
            (movement.last + 1 until failure.first).any { text.words[it].text in TURNS }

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

            // A bare `, declined` is about the payment itself: a failure of something else names it.
            after -> !isBreak(failure.first) && breaks[failure.first] > breaks[maxOf(charge, movement.last)]

            else -> charge > failure.last && breaks[charge] > breaks[failure.last]
        }
    }
}

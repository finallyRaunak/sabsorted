// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// A failure word stops the movement in its sentence, unless the money paid for that failure.
// Where that is in doubt the payment failed: reading a failed one as money moved is the worse fault.

private val OWNED = setOf("your", "a", "the")

// `for your cheque returned unpaid` is what a charge was paid for.
private val INSTRUMENTS = setOf("cheque", "chq", "ecs", "nach", "mandate", "emi", "autopay", "auto-debit")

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

// More than one sentence has any use for; a bound, so that a long run is read once.
private const val PER_SENTENCE = 4

internal class Failures(
    private val text: MessageText,
) {
    private val failed = failuresBySentence(text)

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
            !isPaidFor(failure) && !isWhy(movement, failure) && !isSetApart(movement, failure.match)
        }

    private fun isSetApart(
        movement: Match,
        failure: Match,
    ): Boolean =
        isSetApartFromCharge(movement, failure) || isOfSomethingElse(movement, failure) ||
            isThenCharged(movement, failure)

    private fun sentence(index: Int) = text.words[index].sentence

    // `credited as your booking was rejected` says why the money moved.
    private fun isWhy(
        movement: Match,
        failure: Failure,
    ): Boolean =
        failure.turnedBack && movement.last < failure.match.first &&
            (movement.last + 1 until failure.match.first).any { isReason(text, it) }

    private fun isPaidFor(failure: Failure): Boolean {
        var at = failure.match.first - 1
        if (failure.turnedBack) {
            if (text.words.getOrNull(at)?.text in INSTRUMENTS) at--
            if (text.words.getOrNull(at)?.text in OWNED) at--
        }
        val before = text.words.getOrNull(at)
        return before != null && before.sentence == sentence(failure.match.first) && before.text in PAID_FOR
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

    private fun isBreak(index: Int): Boolean =
        isReason(text, index) || (index > 0 && ',' in text.between(index - 1, index))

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

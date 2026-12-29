// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// A failure word stops the movement in its sentence, unless the money paid for that failure.
// Where that is in doubt the payment failed: reading a failed one as money moved is the worse fault.

// One list for money and for offers: a payment that failed is neither.
internal val FAILURE_WORDS =
    Phrases(
        "failed",
        "declined",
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
    )

// The same list, the words that ordinary talk of money that did move may hold too.
internal val TURNED_BACK_WORDS =
    Phrases(
        "fail",
        "failure",
        "bounced",
        "rejected",
        "returned unpaid",
        "dishonoured",
        "dishonored",
        "did not go through",
        "didn't go through",
        "nahi hua",
        "nahin hua",
        "नहीं हुआ",
        "नहीं हो सकी",
        "नहीं हो पाई",
        "नहीं हो पाए",
        "nahi ho saki",
        "nahin ho saka",
        "nahin ho paya",
        "nahin ho payi",
        "nahi ho payi",
        "nahi ho paye",
    )

// Only money reads these: a request moved nothing yet.
private val NOT_DONE = Phrases("requested", "fail ho", "fail {hua}")

// `agar aapse nahi hua`, `in case of failure`.
private val SUPPOSING = setOf("if", "case", "agar", "अगर", "yadi", "यदि")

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

// What sets a failure apart from the charge: `charges since mandate failed`. So do a comma and `due to`.
private val REASONS = setOf("as", "since", "because")

// More than one sentence has any use for; a bound, so that a long run is read once.
private const val PER_SENTENCE = 4

private class Failure(
    val match: Match,
    val turnedBack: Boolean,
)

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
            !isPaidFor(failure) && !isWhy(movement, failure) && !isSetApart(movement, failure.match)
        }

    private fun isSetApart(
        movement: Match,
        failure: Match,
    ): Boolean =
        isSetApartFromCharge(movement, failure) || isOfSomethingElse(movement, failure) ||
            isThenCharged(movement, failure)

    private fun sentence(index: Int) = text.words[index].sentence

    // `as requested` is no failure, and neither is one that only may happen: `if failed`.
    private fun bySentence(): Map<Int, List<Failure>> {
        val firstIf = firstOfSentences(setOf("if"))
        val firstSupposed = firstOfSentences(SUPPOSING)
        val plain = (FAILURE_WORDS.all(text) + NOT_DONE.all(text)).map { Failure(it, turnedBack = false) }
        val plainAt = plain.map { it.match.first }.toSet()
        val turned =
            TURNED_BACK_WORDS
                .all(text)
                .filterNot { it.first in plainAt }
                .filterNot { (firstSupposed[sentence(it.first)] ?: it.first) < it.first }
                .filterNot { text.words.getOrNull(it.first - 1)?.text == "without" }
                .map { Failure(it, turnedBack = true) }
        return (plain + turned)
            .filterNot {
                val at = it.match.first
                text.words[at].text == "requested" && text.words.getOrNull(at - 1)?.text == "as"
            }.filterNot { (firstIf[sentence(it.match.first)] ?: it.match.first) < it.match.first }
            // `was not done by you` asks about a payment that was made.
            .filterNot {
                text.words[it.match.last].text == "done" && text.words.getOrNull(it.match.last + 1)?.text == "by"
            }.sortedBy { it.match.first }
            .groupBy { sentence(it.match.first) }
    }

    private fun firstOfSentences(words: Set<String>): Map<Int, Int> {
        val first = HashMap<Int, Int>()
        text.words.forEachIndexed { index, word -> if (word.text in words) first.putIfAbsent(word.sentence, index) }
        return first
    }

    // `credited as your booking was rejected` says why the money moved.
    private fun isWhy(
        movement: Match,
        failure: Failure,
    ): Boolean =
        failure.turnedBack && movement.last < failure.match.first &&
            (movement.last + 1 until failure.match.first).any(::isReason)

    private fun isReason(index: Int): Boolean {
        val word = text.words[index].text
        return word in REASONS || (word == "due" && text.words.getOrNull(index + 1)?.text == "to")
    }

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

    private fun isBreak(index: Int): Boolean = isReason(index) || (index > 0 && ',' in text.between(index - 1, index))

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

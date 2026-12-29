// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.wordsBetween

// Which amount a bill asks for.

private const val MINIMUM_REACH = 2

// The word before the label, in `outstanding balance Rs 5` and `outstanding balance is Rs 5`.
private const val BEFORE_LABEL = 2
private const val BEFORE_LINKED_LABEL = 3

private val MINIMUM = setOf("minimum", "min", "न्यूनतम")

// `outstanding balance` is what is owed, not what the account holds.
private val OWING = setOf("outstanding", "due", "बकाया")

// Labels of another figure, before the amount and after it.
private val OTHER_BEFORE =
    Phrases(
        "late fee",
        "late payment fee",
        "cashback",
        "win",
        "get",
        "up to",
        "upto",
        "annual fee",
        "deposit",
        "sum assured",
        "loan amount",
        "already paid",
        "credit limit",
        "total limit",
        "लेट फीस",
        "विलंब शुल्क",
        "कैशबैक",
    )
private val OTHER_AFTER = Phrases("late fee", "cashback", "कैशबैक", "लेट फीस", "tak", "तक")
private val LABEL_LINKS = setOf("of", "is", "a", "flat", "hai", "है")

// `security deposit` names money held, where a bare `deposit` asks for payment.
private val DEPOSIT_KINDS =
    setOf("security", "caution", "refundable", "initial", "fixed", "booking", "your", "a", "the")

// `without late fee` labels the amount that is asked for.
private val LEFT_OUT = setOf("without", "excluding", "excl", "bina", "बिना")

// An amount is what an advert holds out only when one of these is tied to it: before it, with at most one
// word between, or directly after it.
private val TIED_BEFORE =
    Phrases(
        "win",
        "get",
        "unlock",
        "save",
        "offer of",
        "loan of",
        "loan up to",
        "loan upto",
        "pre-approved loan of",
        "cashback of",
    )
private val TIED_AFTER = setOf("loan", "cashback", "off", "लोन", "कैशबैक")

// Beside one of these the amount is owed, whatever else stands there.
private val OWED_BESIDE = setOf("due", "payable", "bill", "emi", "interest", "repayment")
private const val LONGEST_TIE = 4
private const val LONGEST_LABEL = 3

/** The amounts that a label says are not what a bill asks for. */
internal fun neverBillAmounts(text: MessageText): Set<Int> =
    text.words.indices
        .filter {
            text.words[it].amount != null &&
                (isHeldOut(text, it) || isLabelledBefore(text, it) || isLabelledAfter(text, it))
        }.toSet()

private fun isHeldOut(
    text: MessageText,
    amount: Int,
): Boolean {
    val sentence = text.words[amount].sentence

    fun word(at: Int) =
        text.words
            .getOrNull(at)
            ?.takeIf { it.sentence == sentence }
            ?.text
    val before = if (word(amount - 1) in LABEL_LINKS) amount - 2 else amount - 1
    val owed = word(before) in OWED_BESIDE || word(amount + 1) in OWED_BESIDE
    val tiedBefore =
        (amount - 2..amount - 1).any { end ->
            (end downTo end - LONGEST_TIE + 1).any { start ->
                word(start) != null && word(end) != null && TIED_BEFORE.at(text, start)?.last == end
            }
        }
    return !owed && (tiedBefore || word(amount + 1) in TIED_AFTER)
}

private fun isLabelledBefore(
    text: MessageText,
    amount: Int,
): Boolean {
    var end = amount - 1
    if (text.words.getOrNull(end)?.text in LABEL_LINKS) end--
    val sentence = text.words[amount].sentence
    return (end downTo end - LONGEST_LABEL + 1).any { start ->
        val label = OTHER_BEFORE.at(text, start)?.takeIf { it.last == end && text.words[start].sentence == sentence }
        label != null && !isAskedFor(text, start)
    }
}

private fun isAskedFor(
    text: MessageText,
    label: Int,
): Boolean {
    val before = text.words.getOrNull(label - 1)?.text
    val asks = text.words[label].text == "deposit" && before !in DEPOSIT_KINDS
    return asks || before in LEFT_OUT
}

private fun isLabelledAfter(
    text: MessageText,
    amount: Int,
): Boolean {
    val next = OTHER_AFTER.at(text, amount + 1) ?: return false
    return text.words[next.first].sentence == text.words[amount].sentence && text.between(amount, amount + 1).isBlank()
}

// The amount nearest a due word, a minimum only when there is no other.
internal fun billAmount(
    text: MessageText,
    dueWords: List<Match>,
): Pair<Int, Match>? {
    val notOwed =
        neverBillAmounts(text) +
            limitAmounts(text) +
            balanceAmounts(text).filterNot { isOwedBalance(text, it) }
    val amounts = text.words.indices.filter { text.words[it].amount != null && it !in notOwed }
    val whole = amounts.filterNot { isMinimum(text, it) }.ifEmpty { amounts }
    val dueAt = dueWords.sortedBy { it.first }
    return whole
        .map { index -> index to nearest(dueAt, index) }
        .minByOrNull { (index, due) -> wordsBetween(Match(index, index), due) }
}

private fun isOwedBalance(
    text: MessageText,
    amount: Int,
): Boolean =
    listOf(amount - BEFORE_LABEL, amount - BEFORE_LINKED_LABEL).any {
        val word = text.words.getOrNull(it)
        word != null && word.sentence == text.words[amount].sentence && word.text in OWING
    }

private fun isMinimum(
    text: MessageText,
    amount: Int,
): Boolean = (amount - MINIMUM_REACH until amount).any { text.words.getOrNull(it)?.text in MINIMUM }

// [sorted] is in text order and not empty, so only the neighbours of [index] need a look.
internal fun nearest(
    sorted: List<Match>,
    index: Int,
): Match {
    val found = sorted.binarySearchBy(index) { it.first }
    val after = if (found >= 0) found else -found - 1
    val around = listOfNotNull(sorted.getOrNull(after - 1), sorted.getOrNull(after))
    return around.minBy { wordsBetween(Match(index, index), it) }
}

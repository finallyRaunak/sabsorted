// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.wordsBetween

// Which of the amounts that may be asked for a bill states.

private const val MINIMUM_REACH = 2
private val MINIMUM = setOf("minimum", "min", "न्यूनतम")
private val AMOUNT_NAMES = setOf("amount", "amt")

// The word before the label, in `outstanding balance Rs 5` and `outstanding balance is Rs 5`.
private const val BEFORE_LABEL = 2
private const val BEFORE_LINKED_LABEL = 3

// `outstanding balance` is what is owed, not what the account holds.
private val OWING = setOf("outstanding", "due", "बकाया")

/** The amounts that may be what a bill asks for. */
internal fun billAmounts(text: MessageText): List<Int> {
    val notOwed =
        neverBillAmounts(text) +
            limitAmounts(text) +
            balanceAmounts(text).filterNot { isOwedBalance(text, it) }
    return text.words.indices.filter { text.words[it].amount != null && it !in notOwed }
}

// The amount nearest a due word, a minimum only when there is no other.
internal fun billAmount(
    text: MessageText,
    dueWords: List<Match>,
): Pair<Int, Match>? {
    val all = billAmounts(text)
    // What is overdue is asked for now, whatever else is outstanding.
    val amounts = all.filter { isOverdue(text, it) }.ifEmpty { all }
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

// `overdue amount of Rs 5`, `overdue: Rs 5`. An overdue of nothing says nothing.
private fun isOverdue(
    text: MessageText,
    amount: Int,
): Boolean {
    var at = amount - 1
    if (text.words.getOrNull(at)?.text in LABEL_LINKS) at--
    if (text.words.getOrNull(at)?.text in AMOUNT_NAMES) at--
    val word = text.words.getOrNull(at)
    val tied = word != null && word.text == "overdue" && word.sentence == text.words[amount].sentence
    return tied && (text.words[amount].amount?.paise ?: 0) > 0
}

private fun isMinimum(
    text: MessageText,
    amount: Int,
): Boolean = (amount - MINIMUM_REACH until amount).any { text.words.getOrNull(it)?.text in MINIMUM }

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.wordsBetween

// Which amount a bill asks for.

private const val MINIMUM_REACH = 2

// The word before the label, in `outstanding balance Rs 5` and `outstanding balance is Rs 5`.
private const val BEFORE_LABEL = 2
private const val BEFORE_LINKED_LABEL = 3

private val MINIMUM = setOf("minimum", "min", "न्यूनतम")

// `outstanding balance` is what is owed, not what the account holds.
private val OWING = setOf("outstanding", "due", "बकाया")

// The amount nearest a due word, a minimum only when there is no other.
internal fun billAmount(
    text: MessageText,
    dueWords: List<Match>,
): Pair<Int, Match>? {
    val notOwed =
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

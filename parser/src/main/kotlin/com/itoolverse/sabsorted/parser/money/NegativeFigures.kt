// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.MessageText

// Signs that put a balance below zero (RULE-35). Where one cannot be told from a separator, the figure
// is taken as below zero, so that no wrong balance is shown.

// The hyphens, the dashes and the minus signs.
private const val MINUS_SIGNS = "-‐‑‒–—―−﹣－"
private val SAID_IS = setOf("is", "hai", "है")

/** `-Rs 500`, `Rs -500`, `(-) 500`, `(Rs 500)` or an overdrawn `Rs 500 Dr`. */
internal fun isNegative(
    text: MessageText,
    amount: Int,
): Boolean {
    val word = text.words[amount]
    val figure = (word.start until word.end).firstOrNull { text.cased[it].isDigit() } ?: word.start
    val from = if (amount > 0) text.words[amount - 1].end else 0
    val marker = text.cased.substring(word.start, figure)
    return text.words.getOrNull(amount + 1)?.text == "dr" ||
        marker.any { it in MINUS_SIGNS } ||
        isInBrackets(text, amount) ||
        isSignedBefore(text, amount, text.cased.substring(from, word.start))
}

/** `(Rs 500)` or `Rs (500)`. */
internal fun isInBrackets(
    text: MessageText,
    amount: Int,
): Boolean {
    val word = text.words[amount]
    var at = word.start - 1
    while (at >= 0 && text.cased[at] in " ₹") at--
    val opened = text.cased.getOrNull(at) == '(' || '(' in text.cased.substring(word.start, word.end)
    var close = word.end
    while (close < text.cased.length && text.cased[close] == ' ') close++
    return opened && text.cased.getOrNull(close) == ')'
}

// [gap] is what stands between the word before the figure and the figure. A dash with a space on each
// side separates a label from its figure, unless `is`, `:` or `=` has already joined the two.
private fun isSignedBefore(
    text: MessageText,
    amount: Int,
    gap: String,
): Boolean {
    val sign = gap.indexOfLast { it in MINUS_SIGNS }
    if (sign < 0) return false
    val joined = gap.take(sign).any { it in ":=(" } || text.words.getOrNull(amount - 1)?.text in SAID_IS
    val apart = gap.getOrNull(sign - 1)?.isWhitespace() == true && gap.getOrNull(sign + 1)?.isWhitespace() == true
    return joined || !apart
}

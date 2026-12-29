// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.MessageText

// Signs that put a balance or a limit below zero (RULE-35). Where one cannot be told from a separator,
// the figure is taken as below zero, so that no wrong value is shown.

// The hyphens, the dashes and the minus signs.
private const val MINUS_SIGNS = "-‐‑‒–—―−﹣－"
private const val TRUE_MINUS = '−'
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
        marker.indices.any { isMinus(text, word.start + it) } ||
        isInBrackets(text, amount) ||
        isSignedBefore(text, amount, from)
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

// `:-`, with nothing between, is punctuation. A true minus sign is not typed for one.
private fun isMinus(
    text: MessageText,
    at: Int,
): Boolean {
    val sign = text.cased[at]
    return sign in MINUS_SIGNS && (sign == TRUE_MINUS || text.cased.getOrNull(at - 1) != ':')
}

// The sign between the word before the figure, which ends at [from], and the figure. A dash with a space
// on each side separates a label from its figure, unless `is`, `:` or `=` has already joined the two.
private fun isSignedBefore(
    text: MessageText,
    amount: Int,
    from: Int,
): Boolean {
    val end = text.words[amount].start
    val sign = (end - 1 downTo from).firstOrNull { isMinus(text, it) } ?: return false
    val joined =
        (from until sign).any { text.cased[it] in ":=(" } || text.words.getOrNull(amount - 1)?.text in SAID_IS
    val apart =
        text.cased.getOrNull(sign - 1)?.isWhitespace() == true &&
            text.cased.getOrNull(sign + 1)?.isWhitespace() == true
    return !isSeparator(text, amount, sign) && (joined || !apart)
}

// `Bal- Rs 500`: a dash glued to its label, with a space or the currency after it.
private fun isSeparator(
    text: MessageText,
    amount: Int,
    sign: Int,
): Boolean {
    val label = text.words.getOrNull(amount - 1) ?: return false
    // The point of `Bal.` is part of the label.
    val glued = text.cased.substring(label.end, sign).let { it.isEmpty() || it == "." }
    return glued && label.text !in SAID_IS && text.cased[sign] != TRUE_MINUS &&
        !text.cased[sign + 1].isDigit()
}

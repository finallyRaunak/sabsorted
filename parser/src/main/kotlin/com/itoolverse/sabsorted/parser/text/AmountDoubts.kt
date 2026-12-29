// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Numbers that stand where an amount would, but may not be that much money, or money at all.

package com.itoolverse.sabsorted.parser.text

import java.math.BigDecimal

private const val HUNDRED = 100L
private const val LARGE_DIGITS = 3
private val CRORE_DOUBT_BELOW = BigDecimal.valueOf(HUNDRED)
private val MONTHS =
    (
        "jan feb mar apr may jun jul aug sep sept oct nov dec january february march april june july august " +
            "september october november december जनवरी फरवरी मार्च अप्रैल मई जून जुलाई अगस्त सितंबर सितम्बर " +
            "अक्टूबर अक्तूबर नवंबर नवम्बर दिसंबर दिसम्बर"
    ).split(" ").toSet()

/**
 * `.50` is not 50 rupees. The point in `rs.50` follows the marker, not a space, and the one in
 * `₹.500` is too far from the digits to mean paise.
 */
internal fun startsWithPoint(
    text: String,
    numberStart: Int,
): Boolean {
    val before = text.getOrNull(numberStart - 2)
    val pointed = text.getOrNull(numberStart - 1) == '.' && before?.let { WordSplitter.isWordChar(it.code) } != true
    return pointed && !(before == '₹' && startsLargeNumber(text, numberStart))
}

// Three digits or more, or a comma group.
private fun startsLargeNumber(
    text: String,
    start: Int,
): Boolean {
    var at = start
    while (text.getOrNull(at)?.isDigit() == true) at++
    val grouped = text.getOrNull(at) == ',' && text.getOrNull(at + 1)?.isDigit() == true
    return grouped || at - start >= LARGE_DIGITS
}

/**
 * `₹2 Cr` may be two crore as well as a credit of two rupees, so it is no amount. [end] is where
 * the amount would end.
 */
internal fun mayBeCrore(
    text: String,
    end: Int,
    written: String,
    scale: Long,
): Boolean {
    var at = end
    while (at < text.length && text[at] == ' ') at++
    val crFollows = text.startsWith("cr", at) && text.getOrNull(at + 2)?.isLetter() != true
    val decimals = written.substringAfter('.', "").length
    val small = written.toBigDecimalOrNull()?.let { it < CRORE_DOUBT_BELOW } == true
    return crFollows && scale == 1L && decimals <= 1 && small
}

/** Whether the number is a day of a month or the start of a written date. */
internal fun isDate(
    text: String,
    end: Int,
    nextWord: String,
    written: String,
): Boolean {
    val dayOfMonth = written.length <= 2 && nextWord in MONTHS
    return dayOfMonth || joinedToDigits(text, end)
}

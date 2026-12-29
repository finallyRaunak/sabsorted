// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

// Numbers that are offered only when the message states them as the code: they stand directly
// after it, or directly before the code word.

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val LABELS =
    words(
        "parcel consignment shipment complaint request flat tower house plot room floor merchant store shop " +
            "outlet branch customer care employee policy flight train bus gate counter over above below under " +
            "upto पार्सल शिकायत फ्लैट",
    )
private val LABEL_PAIRS = listOf("up" to "to", "more" to "than")

private const val FIRST_YEAR = 1900
private const val LAST_YEAR = 2099
private const val YEAR_FIGURES = 4

/** Whether [digits] could be a year. */
internal fun isYearLike(digits: String): Boolean =
    digits.length == YEAR_FIGURES && digits.toIntOrNull() in FIRST_YEAR..LAST_YEAR

/** A year, or a number after a word such as `parcel` or `flat`. */
internal fun needsStatement(
    text: MessageText,
    code: Candidate,
): Boolean = isYearLike(code.value) || isLabelled(text, code.first)

private fun isLabelled(
    text: MessageText,
    first: Int,
): Boolean {
    var at = first
    while (first - at < LONGEST_ID && text.wordBefore(at) in ID_MARKERS) at--
    val word = text.wordBefore(at)
    return word in LABELS || (word != null && (text.wordBefore(at - 1) to word) in LABEL_PAIRS)
}

private const val LONGEST_ID = 2

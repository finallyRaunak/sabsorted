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
            "upto helpline पार्सल शिकायत फ्लैट",
    )
private val LABEL_PAIRS = listOf("up" to "to", "more" to "than")

private val ADDRESS_LABELS = words("flat tower house plot floor फ्लैट")
private val ACCOUNT_TALK = words("account a/c acct card खाता bal balance avl बैलेंस शेष")
private const val PIN_CODE_FIGURES = 6
private val BALANCE = words("bal balance बैलेंस शेष")

private const val FIRST_YEAR = 1900
private const val LAST_YEAR = 2099
private const val YEAR_FIGURES = 4

/** Whether [digits] could be a year. */
internal fun isYearLike(digits: String): Boolean =
    digits.length == YEAR_FIGURES && digits.toIntOrNull() in FIRST_YEAR..LAST_YEAR

/** A year, a number after a word such as `parcel` or `flat`, or what reads as a postal code. */
internal fun needsStatement(
    text: MessageText,
    code: Candidate,
): Boolean = isYearLike(code.value) || isLabelled(text, code.first) || isPostalCode(text, code)

/** Whether the words before [code] call it a balance, as in `avl bal: 12000`. */
internal fun isBalance(
    text: MessageText,
    code: Candidate,
): Boolean {
    var at = code.first
    while (code.first - at < LONGEST_ID && text.wordBefore(at) in LINK_WORDS) at--
    return text.wordBefore(at) in BALANCE
}

/** Whether the sentence of [code] speaks of an account or a balance. */
internal fun speaksOfAccount(
    text: MessageText,
    code: Candidate,
): Boolean {
    val sentence = text.words[code.first].sentence
    return text.words.any { it.sentence == sentence && it.text in ACCOUNT_TALK }
}

// Six digits in a sentence with a flat, tower, house, plot or floor number.
private fun isPostalCode(
    text: MessageText,
    code: Candidate,
): Boolean {
    if (code.value.length != PIN_CODE_FIGURES) return false
    val sentence = text.words[code.first].sentence
    return text.words.indices.any { at ->
        val word = text.words[at]
        word.sentence == sentence && at != code.first && word.text.any(Char::isDigit) && addressLabelled(text, at)
    }
}

private fun addressLabelled(
    text: MessageText,
    at: Int,
): Boolean {
    var label = at
    while (at - label < LONGEST_ID && text.wordBefore(label) in ID_MARKERS) label--
    return text.wordBefore(label) in ADDRESS_LABELS
}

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

private val BARE_PINS = listOf("pin", "पिन").map(TextFolding::fold).toSet()
private const val POSTAL_FIGURES = 6
private val TIME = words("time टाइम")

// With one of these before it in its sentence, a bare `PIN` closes an address even where a code is asked for.
private val ADDRESS_WORDS =
    words("road rd street marg nagar sector colony lane chowk market dist district tower near रोड नगर मार्ग")

internal fun closesAddress(
    text: MessageText,
    code: Candidate,
): Boolean {
    val sentence = text.words[code.first].sentence
    // `use PIN 482915` hands over a code wherever it is to be used.
    val handedOver = text.wordBefore(code.first - 1) in HANDS_OVER
    return isPostalPin(text, code) &&
        !handedOver &&
        (code.first - 1 downTo 0)
            .asSequence()
            .takeWhile { text.words[it].sentence == sentence }
            .take(ADDRESS_REACH)
            .any { text.words[it].text in ADDRESS_WORDS }
}

private const val ADDRESS_REACH = 6
private val HANDS_OVER = words("use enter your aapka आपका")

/** `PIN: 411001`, which closes an address. `one time pin` is a code. */
internal fun isPostalPin(
    text: MessageText,
    code: Candidate,
): Boolean {
    val bare = text.wordBefore(code.first) in BARE_PINS && text.wordBefore(code.first - 1) !in TIME
    return bare && code.value.length == POSTAL_FIGURES
}

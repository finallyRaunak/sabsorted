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

/** Whether the words before [code] call it a balance, as in `avl bal: 12000`. */
internal fun isBalance(
    text: MessageText,
    code: Candidate,
): Boolean {
    var at = code.first
    while (code.first - at < LONGEST_ID && text.wordBefore(at) in LINK_WORDS) at--
    return text.wordBefore(at) in BALANCE
}

/**
 * What a number is asked against the whole message for. It is read once, as every number asks and a
 * message may hold hundreds.
 */
internal class WeakNumbers(
    private val text: MessageText,
) {
    private val accountSentences by lazy {
        text.words.filter { it.text in ACCOUNT_TALK }.mapTo(HashSet()) { it.sentence }
    }

    // For each sentence, the words with a digit that an address label stands before.
    private val addressNumbers by lazy {
        text.words.indices
            .filter { text.words[it].text.any(Char::isDigit) && addressLabelled(text, it) }
            .groupBy { text.words[it].sentence }
    }

    /** A year, a number after a word such as `parcel` or `flat`, or what reads as a postal code. */
    fun needsStatement(code: Candidate): Boolean =
        isYearLike(code.value) || isLabelled(text, code.first) || isPostalCode(code)

    /** Whether the sentence of [code] speaks of an account or a balance. */
    fun speaksOfAccount(code: Candidate): Boolean = text.words[code.first].sentence in accountSentences

    // Six digits in a sentence with a flat, tower, house, plot or floor number.
    private fun isPostalCode(code: Candidate): Boolean {
        if (code.value.length != PIN_CODE_FIGURES) return false
        return addressNumbers[text.words[code.first].sentence].orEmpty().any { it != code.first }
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
private val NOT_AN_ADDRESS = words("time टाइम locker gate parcel pickup")

/** `PIN: 411001`, which closes an address. `one time pin` is a code. */
internal fun isPostalPin(
    text: MessageText,
    code: Candidate,
): Boolean {
    val bare = text.wordBefore(code.first) in BARE_PINS && text.wordBefore(code.first - 1) !in NOT_AN_ADDRESS
    return bare && code.value.length == POSTAL_FIGURES
}

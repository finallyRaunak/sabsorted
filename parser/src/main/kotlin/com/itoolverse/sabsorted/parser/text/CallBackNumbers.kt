// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

private const val PHONE_DIGITS = 10

// Shorter runs that start like a toll-free number are left alone, as they may be codes.
private const val TOLL_FREE_DIGITS = 8
private val TOLL_FREE = listOf("1800", "1860")
private const val RUN_GAP = " -+"

// Groups of these lengths may as well be codes, so a space alone does not join them.
private const val SHORTEST_CODE_LIKE = 6
private val CODE_LENGTHS = SHORTEST_CODE_LIKE until PHONE_DIGITS
private const val COUNTRY_CODE = "91"
private const val YEAR_DIGITS = 4
private val CENTURIES = listOf("19", "20")
private const val CALL_WORD_REACH = 3
private val CALL_WORDS =
    "call dial contact helpline phone mobile whatsapp कॉल फोन".split(" ").map(TextFolding::fold).toSet()

/** The word ranges of the call-back numbers of RULE-9. */
internal fun callBackNumbersIn(text: MessageText): List<IntRange> {
    val digits = digitWords(text)
    val found = ArrayList<IntRange>()
    var first = 0
    while (first < digits.size) {
        if (!digits[first]) {
            first++
            continue
        }
        var last = first
        var length = text.words[first].text.length
        val phoneLike = startsLikeAPhoneNumber(text, first)
        while (last + 1 < digits.size && digits[last + 1] && continues(text, last, phoneLike)) {
            last++
            length += text.words[last].text.length
        }
        val start = text.words[first].text
        val tollFree = length >= TOLL_FREE_DIGITS && TOLL_FREE.any(start::startsWith)
        if (length >= PHONE_DIGITS || tollFree) found.add(first..last)
        first = last + 1
    }
    return found
}

// Which words are digits and may be part of a number. The words of a date may not.
private fun digitWords(text: MessageText): BooleanArray {
    val digits = BooleanArray(text.words.size) { text.words[it].isNumber() }
    for (index in digits.indices) {
        val date = numericDate(text, index) ?: continue
        for (word in date.words) digits[word] = false
    }
    return digits
}

// A `+`, a leading 0, a toll-free start or a word such as `call` shortly before.
private fun startsLikeAPhoneNumber(
    text: MessageText,
    first: Int,
): Boolean {
    val start = text.words[first].text
    var before = text.words[first].start - 1
    while (before >= 0 && text.cased[before] == ' ') before--
    // Digits that begin like a toll-free number and stand before a year are a code, as in `180045 2026`.
    val tollFree = TOLL_FREE.any(start::startsWith) && !isYear(text.words.getOrNull(first + 1)?.text)
    val written = start.startsWith('0') || text.cased.getOrNull(before) == '+' || tollFree
    return written || (maxOf(first - CALL_WORD_REACH, 0) until first).any { text.words[it].text in CALL_WORDS }
}

private fun isYear(word: String?): Boolean =
    word != null && word.length == YEAR_DIGITS && CENTURIES.any(word::startsWith) && word.all { it in '0'..'9' }

// Whether the word after [left] belongs to the same number.
private fun continues(
    text: MessageText,
    left: Int,
    phoneLike: Boolean,
): Boolean {
    val gap = text.between(left, left + 1)
    val before = text.words[left].text
    val after = text.words[left + 1].text
    // A `+`, a toll-free start or a group that is a whole number each begin a number of their own.
    val whole = before.length >= PHONE_DIGITS || after.length >= PHONE_DIGITS
    val startsAnother = '+' in gap || after in TOLL_FREE || whole
    val maybeCode = ' ' in gap && (before.length in CODE_LENGTHS || after.length in CODE_LENGTHS)
    val apart = startsAnother || (maybeCode && !phoneLike && before != COUNTRY_CODE)
    return !apart && gap.all { it in RUN_GAP }
}

/** A word of digits only that is not an amount. */
internal fun Word.isNumber(): Boolean = amount == null && text.all { it in '0'..'9' }

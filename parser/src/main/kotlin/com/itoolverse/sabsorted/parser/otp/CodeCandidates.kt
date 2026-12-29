// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding
import com.itoolverse.sabsorted.parser.text.Word

internal enum class Shape {
    DIGITS,
    HALVES,
    PREFIXED,
    LETTERS,
    ;

    /** The other shapes also fit references and coupons, so they need more to be believed. */
    val plain: Boolean get() = this == DIGITS || this == HALVES
}

/** Something that has the shape of a code, in the words [first] to [last]. */
internal class Candidate(
    val first: Int,
    val last: Int,
    val value: String,
    val shape: Shape,
)

private const val SHORTEST_CODE = 4
private const val SHORTEST_LETTER_CODE = 5
private const val LONGEST_CODE = 8
internal val DIGIT_LENGTHS = SHORTEST_CODE..LONGEST_CODE
private val LETTER_LENGTHS = SHORTEST_LETTER_CODE..LONGEST_CODE
private const val MIN_DIGITS_AMONG_LETTERS = 2
private const val PREFIX_LENGTH = 3

// Capitals before a hyphen that name the number and are not part of a code.
private val NOT_PREFIXES =
    "OTP PIN PNR REF AWB TXN ID NO RS INR XX SMS TO".split(' ').toSet()

// Digits with a unit written against them, such as `10MINS`, are not a code of letters.
private val GLUED_UNITS = listOf("am", "pm", "min", "mins", "sec", "secs", "hrs", "days", "st", "nd", "rd", "th")

/** Every word or pair of words that has the shape of a code (RULE-19), in the order of the text. */
internal fun codeCandidates(text: MessageText): List<Candidate> {
    val found = ArrayList<Candidate>()
    val groups = CodeGroups(text)
    var at = 0
    while (at < text.words.size) {
        val paired = pairsOfFigures(text, at) ?: halves(text, groups, at)
        val candidate = paired ?: prefixed(text, groups, at) ?: single(text, groups, at)
        if (candidate != null) found.add(candidate)
        at = candidate?.let { it.last + 1 } ?: (at + 1)
    }
    return found
}

internal fun Word.isDigits(): Boolean = amount == null && text.all { it in '0'..'9' }

private fun halves(
    text: MessageText,
    groups: CodeGroups,
    at: Int,
): Candidate? {
    if (!groups.halves(at)) return null
    return Candidate(at, at + 1, text.words[at].text + text.words[at + 1].text, Shape.HALVES)
}

// `G-482915`: the code is the digits.
private fun prefixed(
    text: MessageText,
    groups: CodeGroups,
    at: Int,
): Candidate? {
    val prefix = text.words[at].cased
    val number = text.words.getOrNull(at + 1) ?: return null
    val capitals = prefix.length <= PREFIX_LENGTH && prefix.all { it in 'A'..'Z' } && prefix !in NOT_PREFIXES
    val joined = capitals && text.between(at, at + 1) == "-"
    val fits = joined && number.isDigits() && number.text.length in DIGIT_LENGTHS && !groups.grouped(at + 1)
    return if (fits) Candidate(at, at + 1, number.text, Shape.PREFIXED) else null
}

private fun single(
    text: MessageText,
    groups: CodeGroups,
    at: Int,
): Candidate? {
    val word = text.words[at]
    return when {
        word.amount != null -> {
            null
        }

        word.isDigits() -> {
            val alone = !groups.grouped(at - 1) && !groups.grouped(at) && !groups.isPart(at)
            Candidate(at, at, word.text, Shape.DIGITS).takeIf { alone && word.text.length in DIGIT_LENGTHS }
        }

        else -> {
            joinedToIs(text, at) ?: Candidate(at, at, word.cased, Shape.LETTERS).takeIf { isLetterCode(word.cased) }
        }
    }
}

private fun isLetterCode(cased: String): Boolean {
    if (cased.length !in LETTER_LENGTHS || !cased.all { it in 'A'..'Z' || it in '0'..'9' }) return false
    val digits = cased.count { it in '0'..'9' }
    val tail = TextFolding.lower(cased).trimStart { it in '0'..'9' }
    return digits >= MIN_DIGITS_AMONG_LETTERS && digits < cased.length && tail !in GLUED_UNITS
}

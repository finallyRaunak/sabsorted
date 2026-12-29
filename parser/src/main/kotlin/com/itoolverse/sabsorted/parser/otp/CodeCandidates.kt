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
private val DIGIT_LENGTHS = SHORTEST_CODE..LONGEST_CODE
private val HALF_LENGTHS = SHORTEST_CODE - 1..SHORTEST_CODE
private val LETTER_LENGTHS = SHORTEST_LETTER_CODE..LONGEST_CODE
private const val MIN_DIGITS_AMONG_LETTERS = 2
private const val PREFIX_LENGTH = 3
private val HALF_GAPS = setOf(" ", "-")
private const val PAIR = 2
private const val PAIRS = 3
private val ONE_TIME = listOf("otp", "ओटीपी").map(TextFolding::fold).toSet()
private val NAMED_BEFORE = ONE_TIME + listOf("code", "pin", "password", "passcode").map(TextFolding::fold)

// Capitals before a hyphen that name the number and are not part of a code.
private val NOT_PREFIXES =
    "OTP PIN PNR REF AWB TXN ID NO RS INR XX SMS TO".split(' ').toSet()

// Digits with a unit written against them, such as `10MINS`, are not a code of letters.
private val GLUED_UNITS = listOf("am", "pm", "min", "mins", "sec", "secs", "hrs", "days", "st", "nd", "rd", "th")

/** Every word or pair of words that has the shape of a code (RULE-19), in the order of the text. */
internal fun codeCandidates(text: MessageText): List<Candidate> {
    val found = ArrayList<Candidate>()
    var at = 0
    while (at < text.words.size) {
        val candidate = pairsOfFigures(text, at) ?: halves(text, at) ?: prefixed(text, at) ?: single(text, at)
        if (candidate != null) found.add(candidate)
        at = candidate?.let { it.last + 1 } ?: (at + 1)
    }
    return found
}

private fun Word.isDigits(): Boolean = amount == null && text.all { it in '0'..'9' }

// Whether the words at [left] and after it are numbers written as one group.
private fun grouped(
    text: MessageText,
    left: Int,
): Boolean =
    left >= 0 &&
        left + 1 < text.words.size &&
        text.words[left].isDigits() &&
        text.words[left + 1].isDigits() &&
        text.between(left, left + 1) == "-" &&
        !endsInYear(text, left)

// A code with a year after it is two numbers.
private fun endsInYear(
    text: MessageText,
    left: Int,
): Boolean {
    val first = text.words[left].text
    val second = text.words[left + 1].text
    return first.length == second.length && isYearLike(second)
}

private fun halves(
    text: MessageText,
    at: Int,
): Candidate? {
    val left = text.words[at]
    val right = text.words.getOrNull(at + 1)
    val length = left.text.length
    val equal = length in HALF_LENGTHS && right?.text?.length == length && left.isDigits() && right.isDigits()
    // Three or more groups are a card or an identity number.
    val pair =
        equal && text.between(at, at + 1) in HALF_GAPS && !endsInYear(text, at) &&
            !continues(text, at - 1, length) && !continues(text, at + 1, length)
    return if (pair) Candidate(at, at + 1, left.text + right?.text, Shape.HALVES) else null
}

private fun continues(
    text: MessageText,
    left: Int,
    length: Int,
): Boolean {
    if (left < 0 || left + 1 >= text.words.size || text.between(left, left + 1) !in HALF_GAPS) return false
    val first = text.words[left]
    val second = text.words[left + 1]
    return first.isDigits() && second.isDigits() && first.text.length == length && second.text.length == length
}

// `G-482915`: the code is the digits.
private fun prefixed(
    text: MessageText,
    at: Int,
): Candidate? {
    val prefix = text.words[at].cased
    val number = text.words.getOrNull(at + 1) ?: return null
    val capitals = prefix.length <= PREFIX_LENGTH && prefix.all { it in 'A'..'Z' } && prefix !in NOT_PREFIXES
    val joined = capitals && text.between(at, at + 1) == "-"
    val fits = joined && number.isDigits() && number.text.length in DIGIT_LENGTHS && !grouped(text, at + 1)
    return if (fits) Candidate(at, at + 1, number.text, Shape.PREFIXED) else null
}

// `OTP is 33 88 12`: three pairs of figures, only straight after the one time password is named.
private fun pairsOfFigures(
    text: MessageText,
    at: Int,
): Candidate? {
    val before = at - if (text.words.getOrNull(at - 1)?.text in LINK_WORDS) 2 else 1
    if (text.words.getOrNull(before)?.text !in ONE_TIME) return null

    fun pair(index: Int): String? {
        val word = text.words.getOrNull(index)?.takeIf { it.isDigits() && it.text.length == PAIR }
        return word?.text?.takeIf { index == at || text.between(index - 1, index) == " " }
    }
    val pairs = (at until at + PAIRS).mapNotNull(::pair)
    val whole = pairs.size == PAIRS && pair(at + PAIRS) == null
    return if (whole) Candidate(at, at + PAIRS - 1, pairs.joinToString(""), Shape.HALVES) else null
}

// `OTP is338812`, where the space was left out.
private fun joinedToIs(
    text: MessageText,
    at: Int,
): Candidate? {
    val word = text.words[at].text
    val figures = word.removePrefix("is")
    val joined = figures.length < word.length && figures.all { it in '0'..'9' } && figures.length in DIGIT_LENGTHS
    val named = joined && text.words.getOrNull(at - 1)?.text in NAMED_BEFORE
    return if (named) Candidate(at, at, figures, Shape.DIGITS) else null
}

private fun single(
    text: MessageText,
    at: Int,
): Candidate? {
    val word = text.words[at]
    return when {
        word.amount != null -> {
            null
        }

        word.isDigits() -> {
            val alone = !grouped(text, at - 1) && !grouped(text, at)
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

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

// Which numbers that stand beside each other are written as one (RULE-19). A part of a longer number
// is never offered.

private const val SHORTEST_HALF = 3
private const val LONGEST_HALF = 4
private val HALF_LENGTHS = SHORTEST_HALF..LONGEST_HALF
private val HYPHENS = "-‐‑–".map(Char::toString).toSet()

private val DATE_JOINS = HYPHENS + "/"
private const val DAY_OR_MONTH = 2

private val DIGIT_WORDS =
    listOf("digit", "digits", "ank", "anko", "ankon", "अंक", "अंकों").map(TextFolding::fold).toSet()

// A length is the code's only where one of these stands near it: an `8 digit customer number` is no code.
private val CODE_NOUNS =
    listOf("otp", "otps", "code", "passcode", "pin", "password", "ओटीपी", "कोड", "पिन", "पासवर्ड")
        .map(TextFolding::fold)
        .toSet()
private const val NOUN_REACH = 3

// `last 4 digits` names a card or an account, not the code.
private val OF_SOMETHING_ELSE =
    setOf("last", "aakhri", "akhri", "aakhiri", "आखिरी", "अंतिम").map(TextFolding::fold).toSet()

// Capitals that may follow a code and name nobody.
private val NOT_NAMES =
    setOf("is", "valid", "use", "do", "for", "please", "never", "it", "expires", "otp", "code", "this", "and")
private val BANK = setOf("bank", "बैंक").map(TextFolding::fold).toSet()
private val MONTHS =
    (
        "jan january feb february mar march apr april may jun june jul july aug august sep sept september " +
            "oct october nov november dec december"
    ).split(' ').toSet()

internal class CodeGroups(
    private val text: MessageText,
) {
    private val stated = statedLengths(text)

    /** Whether the numbers at [left] and after it are one number, so that neither is a code alone. */
    fun grouped(left: Int): Boolean = digitsAt(left) && text.between(left, left + 1) in HYPHENS && !staysApart(left)

    /** Whether the words at [at] and after it are the two halves of one code. */
    fun halves(at: Int): Boolean {
        val length = text.words[at].text.length
        val equal = length in HALF_LENGTHS && digitsAt(at) && text.words[at + 1].text.length == length
        // Three or more groups are a card or an identity number.
        return equal && joins(at) && !staysApart(at) && !continues(at - 1, length) && !continues(at + 1, length)
    }

    /** Whether the number at [at] is one unequal part of a number of the stated length. */
    fun isPart(at: Int): Boolean {
        val length = text.words[at].text.length
        if (stated.isEmpty() || length in stated) return false
        return listOf(at - 1, at).any { left ->
            digitsAt(left) && text.between(left, left + 1).trim().let { it.isEmpty() || it in HYPHENS } &&
                text.words[left].text.length + text.words[left + 1].text.length in stated
        }
    }

    private fun digitsAt(left: Int): Boolean =
        left >= 0 &&
            left + 1 < text.words.size &&
            text.words[left].isDigits() &&
            text.words[left + 1].isDigits()

    private fun sum(left: Int): Int = text.words[left].text.length + text.words[left + 1].text.length

    // A stated length also joins across a line break or a spaced hyphen.
    private fun joins(left: Int): Boolean {
        val gap = text.between(left, left + 1)
        val usual = gap == " " || gap in HYPHENS
        return usual || (sum(left) in stated && gap.trim().let { it.isEmpty() || it in HYPHENS })
    }

    // Whether the second number is a year after a code, and not the second half of one.
    private fun staysApart(left: Int): Boolean {
        val first = text.words[left].text
        val second = text.words[left + 1].text
        if (first.length != second.length || !isYearLike(second)) return false
        return when {
            startsDate(text, left + 1) -> true

            first.length in stated -> true

            sum(left) in stated -> false

            // `2025-2026` is a span of years, unless it is stated as the code.
            text.between(left, left + 1) in HYPHENS -> isYearLike(first) && !isStatedAt(left)

            else -> namedAfter(left + 1)
        }
    }

    private fun isStatedAt(at: Int): Boolean = text.isStated(Candidate(at, at, text.words[at].text, Shape.DIGITS))

    // A name or a month beside the year, as in `2026 Demo Bank`.
    private fun namedAfter(year: Int): Boolean {
        val next = text.words.getOrNull(year + 1) ?: return false
        val beside = text.between(year, year + 1).all { it in " ,-–|(" }
        val capital = next.cased.first().isUpperCase() && next.text !in NOT_NAMES
        val bank = next.text in BANK || text.words.getOrNull(year + 2)?.text in BANK
        return beside && (capital || bank || next.text in MONTHS)
    }

    private fun continues(
        left: Int,
        length: Int,
    ): Boolean {
        if (!digitsAt(left) || !text.between(left, left + 1).let { it == " " || it in HYPHENS }) return false
        return text.words[left].text.length == length && text.words[left + 1].text.length == length
    }
}

// `4417 2026-12-29` is a code and then a date.
private fun startsDate(
    text: MessageText,
    year: Int,
): Boolean {
    val next = text.words.getOrNull(year + 1) ?: return false
    return next.isDigits() && next.text.length <= DAY_OR_MONTH && text.between(year, year + 1) in DATE_JOINS
}

// The lengths a message states for a code, as in `8-digit`.
private fun statedLengths(text: MessageText): Set<Int> =
    text.words.indices
        .mapNotNullTo(HashSet()) { at ->
            val word = text.words[at].text
            val figure = word.takeWhile { it in '0'..'9' }
            val unit =
                word.substring(figure.length).ifEmpty {
                    text.words
                        .getOrNull(at + 1)
                        ?.text
                        .orEmpty()
                }
            val length = figure.takeIf { it.length == 1 }?.toInt()
            val own = text.words.getOrNull(at - 1)?.text !in OF_SOMETHING_ELSE
            length?.takeIf { it in DIGIT_LENGTHS && unit in DIGIT_WORDS && own && namesCode(text, at) }
        }

private fun namesCode(
    text: MessageText,
    at: Int,
): Boolean =
    (at - NOUN_REACH..at + NOUN_REACH + 1).any {
        val word = text.words.getOrNull(it)
        word != null && word.sentence == text.words[at].sentence && word.text in CODE_NOUNS
    }

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// How text is prepared for the search index, and typed words for a look-up in it. The `simple` tokenizer only
// splits at ASCII signs, so all else that is not part of a word is taken out here.

package com.itoolverse.sabsorted.data.search

import java.text.Normalizer
import java.util.Locale

private const val NUKTA = 0x093C
private const val ZERO_WIDTH_SPACE = 0x200B
private const val CHANDRABINDU = 0x0901
private const val ANUSVARA = 0x0902
private const val FIRST_SELECTOR = 0xFE00
private const val LAST_SELECTOR = 0xFE0F
private val VARIATION_SELECTORS = FIRST_SELECTOR..LAST_SELECTOR

// Digits with commas, taken for one number. Only the Indian and the thousands grouping are surely one.
private val COMMA_NUMBER = Regex("""(?<![\d,])\d{1,3}(?:,\d{2,3})*,\d{3}(?!\d)""")
private val INDIAN = Regex("""\d{1,2}(?:,\d{2})*,\d{3}""")
private val THOUSANDS = Regex("""\d{1,3}(?:,\d{3})+""")
private val EMPTY_PAISE = Regex("""(?<=\d)\.00(?!\.?\d)""")

// Digits that may be one number written with spaces, hyphens or brackets.
internal const val NUMBER_RUN = """[+(]*\d(?:[\d ()\-]*\d)?"""

private val TEXT_RUN = Regex(NUMBER_RUN)
private val BETWEEN_WORDS = Regex("""[^\p{L}\p{M}\p{Nd}]+""")
private val DIGITS_MEET_LETTERS = Regex("""(?<=\p{Nd})(?=[\p{L}\p{M}])|(?<=[\p{L}\p{M}])(?=\p{Nd})""")

internal const val SHORT_DIGITS = 10
internal const val LONGEST_NUMBER = 13
internal val PHONE_DIGITS = SHORT_DIGITS..LONGEST_NUMBER
private const val DECIMAL = 10

/** Folded text with its grouped numbers joined. [parts] are those of numbers that may also be a list. */
internal class Prepared(
    val text: String,
    val parts: List<String>,
)

/** The text of a message or sender as it goes into the index, with the other ways a person may type it. */
fun searchText(text: String): String {
    val words = indexWords(text)
    // A break that is not seen may part two words or stand inside one, so both readings are stored.
    val unseen = ZERO_WIDTH_SPACE.toChar().toString()
    val whole = if (unseen in text) indexWords(text.replace(unseen, "")) else words
    return (words + (whole - words.toSet()).distinct()).joinToString(" ")
}

private fun indexWords(text: String): List<String> {
    val prepared = prepare(text)
    val written = splitWords(prepared.text)
    // The digits and the letters of a word such as `rs500cr` or `5mar`, each on its own.
    val pieces =
        written
            .filter { DIGITS_MEET_LETTERS.containsMatchIn(it) }
            .flatMap { splitWords(it.replace(DIGITS_MEET_LETTERS, " ")) }
    val apart = prepared.text.replace(DIGITS_MEET_LETTERS, " ")
    val numbers = TEXT_RUN.findAll(apart).flatMap { joinedNumbers(splitWords(it.value)) }.toList()
    return written + (pieces + prepared.parts + numbers + monthsBesideNumbers(splitWords(apart))).distinct()
}

private fun monthsBesideNumbers(words: List<String>): List<String> {
    fun isNumber(at: Int) = words.getOrNull(at)?.first()?.isDigit() == true
    return words.indices.mapNotNull { at ->
        monthShortened(words[at])?.takeIf { isNumber(at - 1) || isNumber(at + 1) }
    }
}

/** The words of [text] as they are, prepared. */
internal fun preparedWords(text: String): List<String> = splitWords(prepare(text).text)

internal fun prepare(text: String): Prepared {
    val parts = mutableListOf<String>()
    val joined =
        fold(text).replace(COMMA_NUMBER) {
            if (!INDIAN.matches(it.value) && !THOUSANDS.matches(it.value)) parts += it.value.split(',')
            it.value.replace(",", "")
        }
    // A space, so that the words on both sides stay two.
    return Prepared(joined.replace(EMPTY_PAISE, " "), parts)
}

internal fun splitWords(text: String) = text.split(BETWEEN_WORDS).filter(String::isNotEmpty)

/**
 * Every stretch of [parts] next to each other that has as many digits as a phone number, joined, and its last
 * 10 digits. So a number is found whatever stands before or after it.
 */
private fun joinedNumbers(parts: List<String>): List<String> =
    parts.indices.flatMap { from ->
        parts
            .subList(from, parts.size)
            .asSequence()
            .runningReduce(String::plus)
            .takeWhile { it.length <= LONGEST_NUMBER }
            .flatMapIndexed { after, digits ->
                listOfNotNull(
                    digits.takeIf { after > 0 && it.length in PHONE_DIGITS },
                    digits.takeLast(SHORT_DIGITS).takeIf { digits.length > SHORT_DIGITS },
                )
            }.toList()
    }

// NFC, lower case, digits of any script as 0 to 9, without nukta, chandrabindu or unseen characters.
private fun fold(text: String): String {
    val apart = Normalizer.normalize(text, Normalizer.Form.NFD)
    val out = StringBuilder(apart.length)
    apart.codePoints().forEach { code ->
        val type = Character.getType(code)
        when {
            code == ZERO_WIDTH_SPACE -> out.append(' ')
            code == NUKTA || code in VARIATION_SELECTORS || type == Character.FORMAT.toInt() -> Unit
            Character.isWhitespace(code) || type == Character.CONTROL.toInt() -> out.append(' ')
            code == CHANDRABINDU -> out.appendCodePoint(ANUSVARA)
            type == Character.DECIMAL_DIGIT_NUMBER.toInt() -> out.append(Character.digit(code, DECIMAL))
            else -> out.appendCodePoint(code)
        }
    }
    return Normalizer.normalize(out, Normalizer.Form.NFC).lowercase(Locale.ROOT)
}

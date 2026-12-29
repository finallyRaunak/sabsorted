// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// How text is prepared for the search index, and typed words for a look-up in it. The `simple` tokenizer only
// splits at ASCII signs, so all else that is not part of a word is taken out here.

package com.itoolverse.sabsorted.data.search

import java.text.Normalizer
import java.util.Locale

private const val NUKTA = 0x093C
private const val CHANDRABINDU = 0x0901
private const val ANUSVARA = 0x0902
private const val FIRST_SELECTOR = 0xFE00
private const val LAST_SELECTOR = 0xFE0F
private val VARIATION_SELECTORS = FIRST_SELECTOR..LAST_SELECTOR

// `1,23,456` and `1,234,567`.
private val GROUPED_NUMBER = Regex("""(?<![\d,])\d{1,3}(?:,\d{2,3})*,\d{3}(?!\d)""")
private val EMPTY_PAISE = Regex("""(?<=\d)\.00(?!\.?\d)""")

// Digits that may be one number written with spaces, hyphens or brackets.
private val NUMBER_RUN = Regex("""(?<![\p{L}\p{M}\p{N}])[+(]*\d(?:[\d ()\-]*\d)?(?![\p{L}\p{M}\p{N}])""")
private val BETWEEN_WORDS = Regex("""[^\p{L}\p{M}\p{Nd}]+""")

// `XX1234`, `Rs500` and `500INR`.
private val MARKED_DIGITS = Regex("""(?:x+|rs|inr)(\d+)|(\d+)(?:rs|inr)""")

private const val SHORT_DIGITS = 10
private const val LONGEST_NUMBER = 13
private val PHONE_DIGITS = SHORT_DIGITS..LONGEST_NUMBER
private const val DECIMAL = 10

/**
 * [written] is each word as the text has it. [added] are other ways a person may type one of them. [typed] is
 * the form to look up, which every writing of the same thing holds.
 */
private class Words {
    val written = mutableListOf<String>()
    val added = mutableListOf<String>()
    val typed = mutableListOf<String>()
}

/** The text of a message or sender as it goes into the index. */
fun searchText(text: String): String {
    val words = wordsOf(text)
    return (words.written + words.added).joinToString(" ")
}

/** The words of [typed] text, each in the form to look up. Only letters, marks and digits are left in them. */
internal fun searchWords(typed: String): List<String> = wordsOf(typed).typed

private fun wordsOf(text: String): Words {
    val folded = fold(text).replace(GROUPED_NUMBER) { it.value.replace(",", "") }.replace(EMPTY_PAISE, "")
    val words = Words()
    var done = 0
    NUMBER_RUN.findAll(folded).forEach { run ->
        words.addPlain(folded.substring(done, run.range.first))
        words.addNumber(run.value)
        done = run.range.last + 1
    }
    words.addPlain(folded.substring(done))
    return words
}

private fun split(text: String) = text.split(BETWEEN_WORDS).filter(String::isNotEmpty)

private fun Words.addPlain(text: String) {
    split(text).forEach { word ->
        val digits = MARKED_DIGITS.matchEntire(word)?.destructured?.let { (after, before) -> after + before }
        written += word
        if (digits != null) added += digits
        typed += digits ?: word
    }
}

private fun Words.addNumber(run: String) {
    val parts = split(run)
    val digits = parts.joinToString("")
    written += parts
    if (digits.length !in PHONE_DIGITS) {
        typed += parts
        return
    }
    val short = digits.takeLast(SHORT_DIGITS)
    added += short
    // Only what is surely a phone number is cut: the start of another long number must still find it.
    if (isPhone(digits, hasPlus = '+' in run)) typed += short else typed += parts
}

private fun isPhone(
    digits: String,
    hasPlus: Boolean,
): Boolean {
    // Where a mobile number of India starts, after nothing, `0` or `91`.
    fun mobileAt(start: Int) = digits.length == start + SHORT_DIGITS && digits[start] in '6'..'9'
    return (hasPlus && digits.length > SHORT_DIGITS) ||
        mobileAt(0) ||
        (digits.startsWith("0") && mobileAt(1)) ||
        (digits.startsWith("91") && mobileAt(2))
}

// NFC, lower case, digits of any script as 0 to 9, without nukta, chandrabindu or unseen characters.
private fun fold(text: String): String {
    val apart = Normalizer.normalize(text, Normalizer.Form.NFD)
    val out = StringBuilder(apart.length)
    apart.codePoints().forEach { code ->
        val type = Character.getType(code)
        when {
            code == NUKTA || code in VARIATION_SELECTORS || type == Character.FORMAT.toInt() -> Unit
            Character.isWhitespace(code) || type == Character.CONTROL.toInt() -> out.append(' ')
            code == CHANDRABINDU -> out.appendCodePoint(ANUSVARA)
            type == Character.DECIMAL_DIGIT_NUMBER.toInt() -> out.append(Character.digit(code, DECIMAL))
            else -> out.appendCodePoint(code)
        }
    }
    return Normalizer.normalize(out, Normalizer.Form.NFC).lowercase(Locale.ROOT)
}

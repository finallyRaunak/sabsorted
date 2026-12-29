// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import java.time.Month

private const val FIRST_YEAR = 1900
private const val LAST_YEAR = 2100
private const val CENTURY = 2000
private const val SHORT_YEAR = 2
private const val LONG_YEAR_FIGURES = 4
private const val TRIPLE = 3
private val NAMES_DAY_MONTH = setOf("dt", "date", "dated")

/** A date in figures that starts at [index]: `27-12-2026`, `27/12/26`, `27.12.2026` or `2026-12-27`. */
internal fun numericDate(
    text: MessageText,
    index: Int,
): WrittenDate? {
    val word = text.words[index]
    return when {
        word.amount != null -> null
        '.' in word.text -> fromParts(index..index, word.text.split('.')) ?: dayAndMonth(text, index)
        else -> threeWords(text, index)?.let { fromParts(it, it.map { at -> text.words[at].text }) }
    }
}

// `due dt 27.12`: without the word before it, two numbers and a point are no date.
private fun dayAndMonth(
    text: MessageText,
    index: Int,
): WrittenDate? {
    val parts = text.words[index].text.split('.')
    val pair = parts.size == 2 && parts.all { part -> part.length == 2 && part.all { it in '0'..'9' } }
    if (!pair || text.words.getOrNull(index - 1)?.text !in NAMES_DAY_MONTH) return null
    val day = dayOf(parts[0])
    val month = dayOf(parts[1])
    val valid = day != null && month != null && month in 1..Month.entries.size
    return if (valid) WrittenDate(index..index, day!!, month!!, null) else null
}

// Three numbers joined by the same `-` or `/`, which are not three of a longer chain.
private fun threeWords(
    text: MessageText,
    index: Int,
): IntRange? {
    val words = index until index + TRIPLE
    if (words.last >= text.words.size) return null
    val separator = text.between(index, index + 1)
    val joined =
        (separator == "-" || separator == "/") &&
            text.between(index + 1, words.last) == separator &&
            words.all { text.words[it].isNumber() }
    val longer = joined && (chained(text, index - 1, separator) || chained(text, words.last, separator))
    return words.takeIf { joined && !longer }
}

private fun chained(
    text: MessageText,
    left: Int,
    separator: String,
): Boolean =
    left >= 0 &&
        left + 1 < text.words.size &&
        text.between(left, left + 1) == separator &&
        text.words[left].isNumber() &&
        text.words[left + 1].isNumber()

// Day first, unless the first part is a year of four figures.
private fun fromParts(
    words: IntRange,
    parts: List<String>,
): WrittenDate? {
    if (parts.size != TRIPLE || parts.any { part -> part.any { it !in '0'..'9' } }) return null
    val (first, middle, last) = parts
    val yearFirst = first.length == LONG_YEAR_FIGURES
    val day = dayOf(if (yearFirst) last else first)
    val month = dayOf(middle)
    val year = yearOf(if (yearFirst) first else last)
    val valid = day != null && month != null && month in 1..Month.entries.size && year != null
    return if (valid) WrittenDate(words, day!!, month!!, year) else null
}

internal fun dayOf(figures: String): Int? = figures.takeIf { it.length in 1..2 }?.toIntOrNull()

internal fun yearOf(figures: String): Int? {
    val value = figures.takeIf { part -> part.all { it in '0'..'9' } }?.toIntOrNull() ?: return null
    return when (figures.length) {
        SHORT_YEAR -> CENTURY + value
        LONG_YEAR_FIGURES -> value.takeIf { it in FIRST_YEAR..LAST_YEAR }
        else -> null
    }
}

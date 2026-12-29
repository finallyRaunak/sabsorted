// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import java.math.BigDecimal

// Where one of these stands beside a number that could be a code, a message with a code word keeps the number.
internal val LONGER_SPELLINGS =
    setOf("rupee", "rupye", "rupaiye", "rupaya", "rupiya", "rupiye", "रूपये", "रूपए", "रुपया", "रूपया", "रू", "rupay")

/** Markers that are words of their own, written after the number as often as before it. */
internal val SPELLED_MARKERS =
    listOf("rupees", "rupee", "rupaye", "rupye", "rupaiye", "rupaya", "rupiya", "rupiye") +
        listOf("रुपये", "रुपए", "रूपये", "रूपए", "रुपया", "रूपया")

internal val MARKERS = SPELLED_MARKERS + listOf("रु", "रू", "rs", "inr")

/** `Cr` and `Dr` after an amount say credit and debit. */
internal val DIRECTIONS = setOf("cr", "dr")

private const val LAKH = 100_000L
private const val CRORE = 10_000_000L

// Spelled as they are after folding, which removes the nukta.
internal val SCALES =
    mapOf(
        "lakh" to LAKH,
        "lakhs" to LAKH,
        "lac" to LAKH,
        "lacs" to LAKH,
        "लाख" to LAKH,
        "crore" to CRORE,
        "crores" to CRORE,
        "करोड" to CRORE,
    )

private val KNOWN_TAILS = MARKERS + SCALES.keys + DIRECTIONS

/** A word that holds a number, perhaps glued to a marker before it and a word after it. */
internal class NumberToken(
    val start: Int,
    val end: Int,
    val tail: String,
) {
    companion object {
        private const val MAX_DIGITS = 30
        private const val PAISE = 100L
        private const val LAST_GROUP = 3
        private const val INDIAN_GROUP = 2

        fun of(word: String): NumberToken? {
            val start = if (word.firstOrNull()?.isDigit() == true) 0 else gluedMarker(word) ?: return null
            var end = start
            while (end < word.length && (word[end].isDigit() || word[end] in ",.")) end++
            val tail = word.substring(end)
            val known = tail.isEmpty() || tail in KNOWN_TAILS
            return if (known) NumberToken(start, end, tail) else null
        }

        private fun gluedMarker(word: String): Int? =
            MARKERS
                .firstOrNull { word.startsWith(it) && word.getOrNull(it.length)?.isDigit() == true }
                ?.length

        /** Null for a number that is badly grouped, finer than a paisa or too large. */
        fun paise(
            number: String,
            scale: Long,
        ): Long? {
            val parts = number.split('.')
            if (parts.size > 2 || number.length > MAX_DIGITS || !wellGrouped(parts[0])) return null
            val value = BigDecimal(number.replace(",", "")).multiply(BigDecimal.valueOf(scale * PAISE))
            val fits = value.stripTrailingZeros().scale() <= 0 && value <= BigDecimal.valueOf(Long.MAX_VALUE)
            return if (fits) value.toLong() else null
        }

        // Plain digits, or three digits last and before them all threes, or all twos with at most two first.
        private fun wellGrouped(whole: String): Boolean {
            val groups = whole.split(',')
            if (groups.size == 1) return whole.isNotEmpty()
            val first = groups.first().length
            val middle = groups.subList(1, groups.size - 1)
            val international = first in 1..LAST_GROUP && middle.all { it.length == LAST_GROUP }
            val indian = first in 1..INDIAN_GROUP && middle.all { it.length == INDIAN_GROUP }
            return groups.last().length == LAST_GROUP && (international || indian)
        }
    }
}

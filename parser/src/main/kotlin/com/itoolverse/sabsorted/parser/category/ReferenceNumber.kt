// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// RULE-16.
private const val MINIMUM_LENGTH = 4
private const val MINIMUM_DIGITS = 3
private const val LABELS_AT_MOST = 2

private val NAMES = Phrases("order", "booking", "tracking", "awb", "pnr", "ऑर्डर")
private val LABELS = setOf("id", "no", "number")
private const val JOINERS = " #:.-"

internal fun hasReference(text: MessageText): Boolean = NAMES.all(text).any { referenceEnd(text, it.last) != null }

/** The last word of the reference that follows the word at [name], if one does. */
internal fun referenceEnd(
    text: MessageText,
    name: Int,
): Int? {
    var at = name + 1
    while (at <= name + LABELS_AT_MOST && text.words.getOrNull(at)?.text in LABELS) at++
    val word = text.words.getOrNull(at) ?: return null
    val joined =
        word.sentence == text.words[name].sentence &&
            (name until at).all { left -> text.between(left, left + 1).all { it in JOINERS } }
    // `405-1234567` is one number in two groups.
    val next = text.words.getOrNull(at + 1)?.takeIf { it.sentence == word.sentence && it.amount == null }
    val second = next?.takeIf { text.between(at, at + 1) == "-" }
    val number = word.text + second?.text.orEmpty()
    val isReference =
        joined &&
            word.amount == null &&
            number.length >= MINIMUM_LENGTH &&
            number.all { it.isLetterOrDigit() } &&
            number.count { it.isDigit() } >= MINIMUM_DIGITS
    return if (isReference) at + (if (second == null) 0 else 1) else null
}

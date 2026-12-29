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

internal fun hasReference(text: MessageText): Boolean = NAMES.all(text).any { referenceAfter(text, it.last) }

private fun referenceAfter(
    text: MessageText,
    name: Int,
): Boolean {
    var at = name + 1
    while (at <= name + LABELS_AT_MOST && text.words.getOrNull(at)?.text in LABELS) at++
    val word = text.words.getOrNull(at) ?: return false
    val joined =
        word.sentence == text.words[name].sentence &&
            (name until at).all { left -> text.between(left, left + 1).all { it in JOINERS } }
    return joined &&
        word.amount == null &&
        word.text.length >= MINIMUM_LENGTH &&
        word.text.all { it.isLetterOrDigit() } &&
        word.text.count { it.isDigit() } >= MINIMUM_DIGITS
}

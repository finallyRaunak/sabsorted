// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The scam patterns of RULE-40, one function for each row of its table, with the words of that row.

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.callBackNumbersIn

private const val NAME_WORDS = 4

/**
 * Whether a message from a phone number reads as a seller's and not a friend's: a name and a colon at the
 * start, an order number, or a number to call.
 */
internal fun showsSeller(text: MessageText): Boolean =
    startsWithName(text) || hasReference(text) || callBackNumbersIn(text).isNotEmpty()

// `Sharma Kirana: ...`. The colon of a time follows digits.
private fun startsWithName(text: MessageText): Boolean =
    (0 until minOf(NAME_WORDS, text.words.size - 1)).any { at ->
        ':' in text.between(at, at + 1) && !text.words[at].text.all { it.isDigit() }
    }

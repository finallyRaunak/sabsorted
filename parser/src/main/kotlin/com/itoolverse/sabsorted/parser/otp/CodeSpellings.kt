// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

// Codes that are written in an unusual way, and are taken only straight after the word that names them.

private const val PAIR = 2
private const val PAIRS = 3
private val ONE_TIME = listOf("otp", "ओटीपी").map(TextFolding::fold).toSet()
private val NAMED_BEFORE = ONE_TIME + listOf("code", "pin", "password", "passcode").map(TextFolding::fold)

// `OTP is 33 88 12`: three pairs of figures, only straight after the one time password is named.
internal fun pairsOfFigures(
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
internal fun joinedToIs(
    text: MessageText,
    at: Int,
): Candidate? {
    val word = text.words[at].text
    val figures = word.removePrefix("is")
    val joined = figures.length < word.length && figures.all { it in '0'..'9' } && figures.length in DIGIT_LENGTHS
    val named = joined && text.words.getOrNull(at - 1)?.text in NAMED_BEFORE
    return if (named) Candidate(at, at, figures, Shape.DIGITS) else null
}

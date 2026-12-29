// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

// One code word for two uses: `OTP for pickup is 4417 and for drop is 1180`. Both uses must be
// named, so that a helpline or a fare after `and` is not taken for a code.

private const val USE_REACH = 6

// `and` between the uses, and the `ke liye` that closes a use in Hindi and Hinglish.
private val ALSO: Set<String> = listOf("and", "aur", "और").map(TextFolding::fold).toSet()
private val FOR_AFTER: Set<String> = listOf("liye", "लिए").map(TextFolding::fold).toSet()

/** The number of a second use named after [code] among [startingAt], keyed by first word, or null. */
internal fun MessageText.secondUse(
    code: Candidate,
    startingAt: Map<Int, Candidate>,
): Candidate? {
    var joiner = code.last + 1
    if (words.getOrNull(joiner)?.text in LINK_WORDS) joiner++
    val joined = words.getOrNull(joiner)?.text in ALSO && sameSentence(code.last, joiner)
    val second =
        (joiner + 2..joiner + USE_REACH)
            .firstNotNullOfOrNull { at -> startingAt[at]?.takeIf { sameSentence(joiner, at) } }
    return second?.takeIf {
        val told = isStated(it) || words[it.first - 1].text in FOR_AFTER
        joined && told && namesAUse(code.first - USE_REACH until code.first, code) &&
            namesAUse(joiner + 1 until it.first, it)
    }
}

private fun MessageText.namesAUse(
    range: IntRange,
    code: Candidate,
): Boolean =
    range.any {
        val word = words.getOrNull(it)?.text
        (word == "for" || word in FOR_AFTER) && sameSentence(code.first, it)
    }

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

// Numbers that count something, or name a room or a year, beside words that are also a code's.

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val COUNTED = words("merchants branches members customers users log शाखाओं सदस्य लोग")

// `482915 log in` is an instruction, not a count of people.
private val AFTER_LOG = words("in into on karein karne kare करें")

/** `25000 merchants` says how many there are of something. */
internal fun countsSomething(
    text: MessageText,
    code: Candidate,
): Boolean {
    val next = text.words.getOrNull(code.last + 1) ?: return false
    val instruction = next.text == "log" && text.words.getOrNull(code.last + 2)?.text in AFTER_LOG
    return next.sentence == text.words[code.last].sentence && next.text in COUNTED && !instruction
}

private val PLACES = words("hall room meeting report flat")

/** `DAC meeting at 4482 hall` and `DAC 2026` speak of a committee or a course. */
internal fun isPlaceOrYear(
    text: MessageText,
    code: Candidate,
): Boolean {
    val beside = listOfNotNull(text.words.getOrNull(code.first - 1), text.words.getOrNull(code.last + 1))
    val sentence = text.words[code.first].sentence
    return isYearLike(code.value) || beside.any { it.sentence == sentence && it.text in PLACES }
}

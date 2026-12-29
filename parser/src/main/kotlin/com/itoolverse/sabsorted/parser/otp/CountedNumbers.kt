// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding

// Numbers that count something, or stand at a meeting, beside words that are also a code's. A code taken
// away is far worse than a number offered, so each rule here asks for every sign of the other reading.

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

// These speak of a service or of rules of behaviour, and state no code by themselves.
private val DESCRIBING = Phrases("otp based", "ओटीपी बेस्ड", "ओटीपी से लॉगिन", "code of conduct")

// What leads to a count: `live for 25000 merchants`, `अब 5000 शाखाओं में`.
private val LEADS_TO_COUNT = words("for at by over now than across अब conduct")
private val COUNTED = words("merchants branches members customers users log शाखाओं सदस्य लोग")

private val AFTER_LOG = words("in into on karein karne kare करें")

/** `25000 merchants` says how many there are of something. */
internal fun countsSomething(
    text: MessageText,
    code: Candidate,
): Boolean {
    val next = text.words.getOrNull(code.last + 1)
    val before = text.words.getOrNull(code.first - 1)?.text
    return next != null && before in LEADS_TO_COUNT && next.text in COUNTED &&
        next.sentence == text.words[code.last].sentence && DESCRIBING.isIn(text) &&
        // `482915 log in` is an instruction, and after any word but `conduct` a colon states a code.
        !(next.text == "log" && text.words.getOrNull(code.last + 2)?.text in AFTER_LOG) &&
        !(before != "conduct" && ':' in text.between(code.first - 1, code.first))
}

private val EVENTS = words("meeting hall report")
private const val EVENT_REACH = 2
private val DELIVERY = Phrases("delivery", "deliver", "refill", "cylinder", "gas", "lpg", "डिलीवरी", "सिलेंडर", "गैस")

/** `DAC meeting at 4482 hall` speaks of a committee: nothing states the number and nothing is delivered. */
internal fun isAtEvent(
    text: MessageText,
    code: Candidate,
): Boolean {
    val sentence = text.words[code.first].sentence
    val near =
        (code.first - EVENT_REACH..code.last + EVENT_REACH).any { at ->
            val word = text.words.getOrNull(at)
            word != null && word.sentence == sentence && word.text in EVENTS && isBeside(text, code, at)
        }
    return near && !text.isStated(code) && !DELIVERY.isIn(text)
}

// No comma parts the two, and `report` after the number ends its sentence: `report any delay` is a request.
private fun isBeside(
    text: MessageText,
    code: Candidate,
    at: Int,
): Boolean {
    val after = at > code.last
    val parted = (if (after) code.last until at else at until code.first).any { ',' in text.between(it, it + 1) }
    val asks =
        after && text.words[at].text == "report" &&
            text.words.getOrNull(at + 1)?.sentence == text.words[at].sentence
    return !parted && !asks
}

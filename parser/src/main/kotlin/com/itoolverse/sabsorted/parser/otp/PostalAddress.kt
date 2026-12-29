// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private const val ADDRESS_REACH = 6

// An address ends `..., MG Road, Pune PIN 400069`: nothing follows the number.
private val ADDRESS_WORDS =
    words("road rd street marg nagar sector colony lane chowk market dist district tower near रोड नगर मार्ग")

// A `PIN` for one of these opens it, and one said to be for a purpose is a code.
private val OPENED = words("locker gate parcel pickup")
private val PURPOSE_OF_PIN = words("login your use enter the visitor guest entry access delivery aapka आपका")

// Only a message that asks for some other code has a postal one to tell apart: a lone `PIN` is the code.
internal fun closesAddress(
    text: MessageText,
    code: Candidate,
    codeWords: CodeWords,
): Boolean {
    val sentence = text.words[code.first].sentence
    val ends = text.words.getOrNull(code.last + 1)?.sentence != sentence
    val another = codeWords.all.any { it.strong && code.first - 1 !in it.match.first..it.match.last }
    return another && isPostalPin(text, code) && ends && followsAddress(text, code.first - 1) &&
        text.words.none { it.text in OPENED }
}

// `pin` is at [at]: a comma or a dash leads to it, or an address word stands just before the city's name.
private fun followsAddress(
    text: MessageText,
    at: Int,
): Boolean {
    val sentence = text.words[at].sentence

    fun word(index: Int) =
        text.words
            .getOrNull(index)
            ?.takeIf { it.sentence == sentence }
            ?.text
    val led = word(at - 1) != null && text.between(at - 1, at).any { it == ',' || it == '-' }
    val named = word(at - 1) in ADDRESS_WORDS || word(at - 2) in ADDRESS_WORDS
    val addressed = (at - 1 downTo at - ADDRESS_REACH).any { word(it) in ADDRESS_WORDS }
    return addressed && (led || named) && word(at - 1) !in PURPOSE_OF_PIN
}

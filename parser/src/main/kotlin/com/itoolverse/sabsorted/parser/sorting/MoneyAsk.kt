// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A phone number that asks a person for money speaks of no bill of theirs (step 15). The words are few:
// a notice read as talk is the worse mistake.

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

private val ASKING =
    Phrases(
        "send me",
        "give me",
        "lend me",
        "can you send",
        "can you pay",
        "could you pay",
        "transfer kar do",
        "bhej do",
        "de do",
        "भेज दो",
        "दे दो",
    )

// `mujhe Rs 500 bhej`: what is to be sent stands between.
private val TO_ME = Phrases("mujhe", "मुझे")
private val SEND = Phrases("bhej~", "भेज~")
private const val BETWEEN = 3

private val OPENINGS = setOf("dear", "customer")
private val CONTACT_US = Phrases("call", "contact")

// The longest name read before the colon that opens a notice.
private const val NAME_WORDS = 4

/** [hasNumber] is whether the message holds a number to call back. */
internal fun asksForMoney(
    text: MessageText,
    hasNumber: Boolean,
): Boolean {
    val asks = ASKING.isIn(text) || asksToBeSent(text)
    return asks && !isNotice(text, hasNumber)
}

private fun asksToBeSent(text: MessageText): Boolean {
    val sends = SEND.all(text).map { it.first }
    return TO_ME.all(text).any { me ->
        sends.any { it - me.last in 1..BETWEEN + 1 && text.words[it].sentence == text.words[me.first].sentence }
    }
}

private fun isNotice(
    text: MessageText,
    hasNumber: Boolean,
): Boolean = text.words.firstOrNull()?.text in OPENINGS || namesItself(text) || (hasNumber && CONTACT_US.isIn(text))

// `Demo Studio: ...`. A colon inside a time follows digits and names nobody.
private fun namesItself(text: MessageText): Boolean =
    (0 until minOf(NAME_WORDS, text.words.size - 1)).any { at ->
        ':' in text.between(at, at + 1) && text.words.take(at + 1).none { word -> word.text.any(Char::isDigit) }
    }

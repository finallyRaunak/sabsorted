// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText

// Due words that ask for nothing.

internal fun isDenied(
    text: MessageText,
    due: Match,
): Boolean {
    val denying = due.last + 1
    if (text.words[due.first].text !in DENIED_AFTER || text.words.getOrNull(denying)?.text !in DENYING) return false
    // `बकाया नहीं भरने पर` says that it is not yet paid.
    return (denying + 1..denying + PAYING_REACH).none { at ->
        val word = text.words.getOrNull(at)
        word != null && word.sentence == text.words[denying].sentence && isPaying(word.text) &&
            ',' !in text.between(denying, at)
    }
}

// A friend's `bakaya`, and `Pay before you fly!`, ask for no bill.
internal fun isSaidInPassing(
    text: MessageText,
    due: Match,
    sender: SenderKind,
): Boolean {
    val word = text.words[due.first].text
    val friend = sender == SenderKind.PHONE_NUMBER && word in FRIENDS_OWE
    return friend || (word == "pay" && text.words.getOrNull(due.last + 1)?.text in YOU)
}

internal fun isUpTo(
    text: MessageText,
    index: Int,
): Boolean = text.words[index].text in UNTIL && text.words.getOrNull(index - 1)?.amount != null

// `भर` as a word of its own, so that `भरोसा` pays nothing.
private fun isPaying(word: String): Boolean = word in PAYING_WORDS || PAYING_STEMS.any(word::startsWith)

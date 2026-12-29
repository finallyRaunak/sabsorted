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
): Boolean = isDeniedBefore(text, due.first) || isDeniedDue(text, due) || isDeniedAfter(text, due)

// `no payment is due`: only words about what is owed, and no punctuation, stand between.
private fun isDeniedBefore(
    text: MessageText,
    due: Int,
): Boolean {
    var at = due

    fun joined() =
        at > 0 &&
            due - at < DENIED_DUE_REACH &&
            text.words[at - 1].sentence == text.words[due].sentence &&
            text.between(at - 1, at).isBlank()

    while (joined()) {
        val word = text.words[--at].text
        if (word in DENIERS) return !isNumberSign(text, at)
        if (word !in DENIED_WITH) break
    }
    return false
}

// `Loan no amount due`, with no colon between.
private fun isNumberSign(
    text: MessageText,
    at: Int,
): Boolean = text.words.getOrNull(at - 1)?.text in NUMBERED && text.between(at - 1, at).isBlank()

// `payment due nahi hai`. `due nahi kiya to` still asks.
private fun isDeniedDue(
    text: MessageText,
    due: Match,
): Boolean {
    val denying = due.last + 1
    val word = text.words.getOrNull(denying)
    if (word == null || text.words[due.first].text !in DUE_DENIED_AFTER || word.text !in DENYING) return false
    val next = text.words.getOrNull(denying + 1)
    val ends = next == null || next.sentence != word.sentence || next.text in SAID_OF_IT
    return ends && text.between(due.last, denying).isBlank()
}

private fun isDeniedAfter(
    text: MessageText,
    due: Match,
): Boolean {
    var denying = due.last + 1
    val asked = (due.first - 2 until due.first).any { text.words.getOrNull(it)?.text in ANY }
    if (asked && text.words.getOrNull(denying)?.text in OWED_NOUNS) denying++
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

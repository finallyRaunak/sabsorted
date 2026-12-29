// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.Word

// The words of RULE-27 and RULE-35 that are about an account and what it holds.

private val ACCOUNT_WORDS =
    Phrases(
        "a/c",
        "acct",
        "account",
        "card",
        "bank",
        "atm",
        "upi",
        "wallet",
        "खाता",
        "खाते",
        "कार्ड",
        "वॉलेट",
        "khata",
        "khate",
        "khaata",
        "khaate",
    )
private val BALANCE_LABELS = Phrases("balance", "bal", "avl bal", "बैलेंस", "शेष")
private val LIMIT_LABELS = Phrases("available limit", "avl lmt", "avl limit", "उपलब्ध सीमा")

// What may stand between a label and its amount: `balance is Rs 5`.
private val LINKS = setOf("is", "of", "hai", "है")

/** An account word, or a masked or last-digits number. */
internal fun hasAccountWord(text: MessageText): Boolean =
    ACCOUNT_WORDS.isIn(text) || text.words.indices.any { isMaskedNumber(text.words, it) }

internal fun isMaskedNumber(
    words: List<Word>,
    index: Int,
): Boolean {
    val word = words[index].text
    val next = words.getOrNull(index + 1)?.text
    val named = (word == "ending" || (word.length > 1 && word.all { it == 'x' })) && next?.first()?.isDigit() == true
    val stars = word.startsWith("**")
    return named || stars || (word.startsWith("xx") && word.last().isDigit())
}

/** The indices of amounts that a balance or limit label stands directly before. */
internal fun balanceAmounts(text: MessageText): Set<Int> = labelled(text, BALANCE_LABELS)

internal fun limitAmounts(text: MessageText): Set<Int> = labelled(text, LIMIT_LABELS)

private fun labelled(
    text: MessageText,
    labels: Phrases,
): Set<Int> {
    val found = HashSet<Int>()
    for (label in labels.all(text)) {
        var at = label.last + 1
        if (text.words.getOrNull(at)?.text in LINKS) at++
        if (text.words.getOrNull(at)?.amount != null) found.add(at)
    }
    return found
}

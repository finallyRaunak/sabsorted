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
        "अकाउंट",
        "एकाउंट",
        "बैंक",
        "एटीएम",
        "यूपीआई",
        "khata",
        "khate",
        "khaata",
        "khaate",
    )
private val BALANCE_LABELS = Phrases("balance", "bal", "avl bal", "बैलेंस", "शेष")
private val LIMIT_LABELS =
    Phrases(
        "available limit",
        "avl lmt",
        "avl limit",
        "available lmt",
        "उपलब्ध सीमा",
        "उपलब्ध लिमिट",
        "available credit limit",
        "limit available",
    )

// A cash limit is the limit only when no other is stated.
private val CASH_LIMIT = Phrases("available for cash")

// `available limit on your card XX4821 is`.
private val OF_A_CARD = setOf("on", "for")
private val CARD_WORDS = setOf("your", "credit", "card", "no", "ending", "a/c")
private const val CARD_PHRASE = 5

// The fewest digits that name an account by its end.
private const val LAST_DIGITS = 3

private val NUMBERED_NAMES = setOf("card", "a/c", "account", "acct", "ac", "कार्ड", "खाता", "अकाउंट", "khata")
private val NUMBER_WORDS = setOf("no", "number")

// What may stand between a label and its amount: `balance is Rs 5`.
private val LINKS = setOf("is", "of", "hai", "है", "राशि", "rashi")

/** The sentences with an account word, or a masked or last-digits number. */
internal fun accountSentences(text: MessageText): Set<Int> {
    val named = ACCOUNT_WORDS.all(text).map { it.first }
    val numbered = text.words.indices.filter { isAccountNumber(text.words, it) }
    return (named + numbered).map { text.words[it].sentence }.toSet()
}

// `XX4821`, `**4821`, `ending 4821`, and `AC 0032`: alone, `ac` is as likely an air conditioner.
internal fun isAccountNumber(
    words: List<Word>,
    index: Int,
): Boolean {
    val word = words[index].text
    val next = words.getOrNull(index + 1)?.text.orEmpty()
    val digits = next.firstOrNull()?.isDigit() == true
    val longEnough = digits && next.count { it.isDigit() } >= LAST_DIGITS
    val named =
        (word == "ending" && longEnough) ||
            (word == "ac" && longEnough) ||
            (word.length > 1 && word.all { it == 'x' } && digits)
    return named || word.startsWith("**") || (word.startsWith("xx") && word.last().isDigit())
}

/** The sentences that name one card or account by its number: an alert does, an advert says `your card`. */
internal fun numberedSentences(text: MessageText): Set<Int> =
    text.words.indices
        .filter { isAccountNumber(text.words, it) || isNumberAfterName(text.words, it) }
        .map { text.words[it].sentence }
        .toSet()

// `a/c 0032`, `card no. 4821`.
private fun isNumberAfterName(
    words: List<Word>,
    index: Int,
): Boolean {
    val word = words[index].text
    if (word.length < LAST_DIGITS || !word.all { it.isDigit() }) return false
    val before = words.getOrNull(index - 1)?.text
    val name = if (before in NUMBER_WORDS) words.getOrNull(index - 2)?.text else before
    return name in NUMBERED_NAMES
}

/** The indices of amounts that a balance or limit label stands directly before. */
internal fun balanceAmounts(text: MessageText): Set<Int> = labelled(text, BALANCE_LABELS) { _, at -> at }

// The word after `on card XX4821`, or [at] when no card is named there.
private fun pastCard(
    words: List<Word>,
    at: Int,
): Int {
    if (words.getOrNull(at)?.text !in OF_A_CARD) return at
    return (at + 1..at + CARD_PHRASE).firstOrNull {
        val word = words.getOrNull(it)?.text.orEmpty()
        word !in CARD_WORDS && !(word.any(Char::isDigit) && words.getOrNull(it)?.amount == null)
    } ?: at
}

internal fun limitAmounts(text: MessageText): Set<Int> = statedLimits(text) + cashLimits(text)

internal fun statedLimits(text: MessageText): Set<Int> = labelled(text, LIMIT_LABELS, ::pastCard)

internal fun cashLimits(text: MessageText): Set<Int> = labelled(text, CASH_LIMIT) { _, at -> at }

private fun labelled(
    text: MessageText,
    labels: Phrases,
    skip: (List<Word>, Int) -> Int,
): Set<Int> {
    val found = HashSet<Int>()
    for (label in labels.all(text)) {
        var at = skip(text.words, label.last + 1)
        if (text.words.getOrNull(at)?.text in LINKS) at++
        if (text.words.getOrNull(at)?.amount != null) found.add(at)
    }
    return found
}

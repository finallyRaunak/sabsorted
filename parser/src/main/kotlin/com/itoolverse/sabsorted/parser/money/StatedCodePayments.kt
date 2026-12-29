// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.otp.CodeWord
import com.itoolverse.sabsorted.parser.text.MessageText

// `445566 is your OTP. Purchase of Rs 500 at KARTLY.`: a code is stated, and nothing in the other sentence
// says that the payment went through (RULE-27).

private const val SHORTEST_CODE = 4
private const val LONGEST_CODE = 8

// A code word stands for a code of this message when a number like one is this near.
private const val NUMBER_REACH = 3

// Payments that may still be only asked for when `of` or `for` leads to their amount. `डेबिट` alone tells
// of one that was made.
internal val OPEN_NOUNS =
    setOf("purchase", "txn", "transaction", "trxn", "withdrawal", "wdl", "transfer", "payment")
private val LEADS_TO_AMOUNT = setOf("of", "for")

// Beside a code, these say that it was used, and beside a payment that it was made.
private val ALSO_PAST =
    setOf("made", "processed", "was", "used", "gone", "went", "complete", "confirmed", "authorised", "authorized")

// A balance stated with a payment comes after it.
private val BALANCES = setOf("avl", "available", "bal", "balance", "शेष", "बैलेंस")

/** Whether the word at [index] has the digits of a code and is no amount. */
internal fun MessageText.isCodeLike(index: Int): Boolean {
    val word = words.getOrNull(index) ?: return false
    val digits = word.text.length in SHORTEST_CODE..LONGEST_CODE && word.text.all(Char::isDigit)
    return word.amount == null && digits
}

/** Whether such a number stands within a few words of [word], in its sentence. */
internal fun MessageText.hasNumberNear(word: CodeWord): Boolean =
    (word.match.first - NUMBER_REACH..word.match.last + NUMBER_REACH).any {
        isCodeLike(it) && words[it].sentence == words[word.match.first].sentence
    }

/**
 * The sentences with a payment that is still open, because a strong one of [codeWords] states a number in
 * another sentence. [finished] and [happened] are the words that tell of something done.
 */
internal fun statedCodePayments(
    text: MessageText,
    codeWords: List<CodeWord>,
    finished: Set<String>,
    happened: Set<String>,
): Set<Int> {
    val past = sentencesOf(text, finished + ALSO_PAST)
    val numbered =
        text.words.indices
            .filter(text::isCodeLike)
            .map { text.words[it].sentence }
            .toSet()
    val stated =
        codeWords
            .filter { it.strong }
            .map { text.words[it.match.first].sentence }
            .filter { it in numbered && it !in past }
            .toSet()
    if (stated.isEmpty() || sentencesOf(text, BALANCES).isNotEmpty()) return emptySet()
    val moved =
        listOf(DEBIT_WORDS, BANK_DEBIT_WORDS, CREDIT_WORDS)
            .flatMap { it.all(text) }
            .map { text.words[it.first].sentence }
            .toSet()
    val open =
        text.words.indices
            .filter { text.words[it].text in OPEN_NOUNS }
            .filter { text.words.getOrNull(it + 1)?.text in LEADS_TO_AMOUNT }
            .map { text.words[it].sentence }
            .toSet()
    return (open - past - moved - sentencesOf(text, happened))
        .filter { sentence -> stated.any { it != sentence } }
        .toSet()
}

private fun sentencesOf(
    text: MessageText,
    any: Set<String>,
): Set<Int> =
    text.words
        .filter { it.text in any }
        .map { it.sentence }
        .toSet()

// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// A bill that asks for nothing: its own amount is 0, or the message is the receipt for it (RULE-28).

private val PAID_THANKS = Phrases("thank you for paying", "thanks for paying")

// A receipt that only may come, or has not: `ignore if payment is received`.
private val NOT_A_RECEIPT = setOf("if", "not", "yet", "once", "after", "when", "unless", "will", "नहीं")
private val CLEARED_AFTER = setOf("is", "was", "been")
private val PAST = setOf("was", "था", "थी")
private val NEXT = setOf("next", "agli", "अगली")
private val TOWARDS = setOf("against", "towards")

/** [owed] are the amounts a bill could ask for. */
internal fun asksNothing(
    text: MessageText,
    dueWords: List<Match>,
    chosen: Int?,
    owed: List<Int>,
): Boolean {
    val positive = owed.filter { (text.words[it].amount?.paise ?: 0) > 0 }
    val empty =
        chosen != null && text.words[chosen].amount?.paise == 0L &&
            positive.none { amount -> dueWords.any { sentence(text, it.first) == sentence(text, amount) } }
    return empty || isReceipted(text, dueWords, positive)
}

private fun isReceipted(
    text: MessageText,
    dueWords: List<Match>,
    positive: List<Int>,
): Boolean {
    val receipts = receiptSentences(text)
    if (receipts.isEmpty()) return false
    val past =
        text.words
            .filter { it.text in PAST }
            .map { it.sentence }
            .toSet()
    val sameBill =
        dueWords.all { due ->
            val own = sentence(text, due.first)
            (own in receipts || own in past) && text.words.getOrNull(due.first - 1)?.text !in NEXT
        }
    val paid = positive.all { sentence(text, it) in receipts }
    return sameBill && paid && positive.map { text.words[it].amount?.paise }.distinct().size <= 1
}

private fun sentence(
    text: MessageText,
    word: Int,
): Int = text.words[word].sentence

private fun receiptSentences(text: MessageText): Set<Int> {
    val words = text.words
    val doubted = words.filter { it.text in NOT_A_RECEIPT }.map { it.sentence }.toSet()
    val paying = words.filter { it.text == "payment" }.map { it.sentence }.toSet()
    val billed =
        BILL_WORDS
            .flatMap { it.second.all(text) }
            .map { words[it.first].sentence }
            .toSet()
    val told =
        words.indices.filter { at ->
            val own = words[at].sentence
            when (words[at].text) {
                "received" -> own in paying || (words.getOrNull(at + 1)?.amount != null && isAgainst(text, at + 2))
                "successful" -> own in paying
                "cleared" -> own in billed && words.getOrNull(at - 1)?.text in CLEARED_AFTER
                else -> false
            }
        }
    val thanked = PAID_THANKS.all(text).map { it.first }
    return (told + thanked).map { words[it].sentence }.toSet() - doubted
}

private fun isAgainst(
    text: MessageText,
    at: Int,
): Boolean = text.words.getOrNull(at)?.text in TOWARDS

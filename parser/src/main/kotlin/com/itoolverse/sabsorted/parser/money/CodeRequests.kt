// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.otp.CodeWords
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// `OTP for purchase of Rs 500`: the code is asked for, and the money has not moved (RULE-27).

// The names of a payment. A past form, such as `debited`, tells of one that was made.
private val CARD_WORDS = setOf("card", "कार्ड")
private val PAYMENT_NOUNS =
    setOf("purchase", "txn", "transaction", "trxn", "withdrawal", "wdl", "transfer", "payment", "debit", "credit")
private val TIES = setOf("for", "to", "of")
private const val TIE_REACH = 3

// `to authorise`, `confirm the payment`, `approve karne ke liye`. A past form, such as `approved`, asks nothing.
private val ASKS =
    Phrases(
        "approve",
        "authorise",
        "authorize",
        "confirm",
        "complete",
        "to pay",
        "to make",
        "पुष्टि",
        "मंजूरी",
        "पूरा करने",
        "pura karne",
        "poora karne",
    )

// `payment confirm ho gaya` tells what happened.
private val HAPPENED = setOf("ho", "hua", "हो", "हुआ", "किया", "kiya", "gaya", "गया", "kar", "कर")

// The movement words that are not past forms of their own.
private val NOT_PAST = PAYMENT_NOUNS + setOf("using", "kharch", "kharcha", "खर्च", "डेबिट", "क्रेडिट")
private val WITH_A_CARD = setOf("using", "via")
private val FINISHED =
    setOf("successful", "successfully", "completed", "done", "verified", "authenticated", "approved", "सफल")

internal class CodeRequests(
    private val text: MessageText,
) {
    private val codeWords = CodeWords(text).unwarned

    // Where the first code word of each sentence ends.
    private val firstCodeEnds =
        codeWords
            .groupBy { text.words[it.match.first].sentence }
            .mapValues { (_, words) -> words.minOf { it.match.last } }

    // Sentences that ask for a payment to be approved.
    private val asking by lazy {
        ASKS
            .all(text)
            .filter { codeWords.isNotEmpty() && text.words.getOrNull(it.last + 1)?.text !in HAPPENED }
            .map { text.words[it.first].sentence }
            .toSet()
    }

    // Sentences with a code that pays `using` or `via` a card, and do not say that it went through.
    private val byCard by lazy {
        val cards = sentencesOf { it in CARD_WORDS }
        firstCodeEnds.keys intersect cards intersect sentencesOf { it in WITH_A_CARD } subtract
            sentencesOf { it in FINISHED }
    }

    /** The sentences in which a payment is only asked for, so that no date there is the day of one. */
    val sentences: Set<Int> by lazy {
        asking + byCard +
            text.words.indices
                .filter { isTied(Match(it, it)) }
                .map { text.words[it].sentence }
    }

    /** Whether the movement [word] names a payment that a code asks to approve. */
    fun isAsked(word: Match): Boolean {
        val here = text.words[word.first]
        val after = text.words.getOrNull(word.last + 1)?.text
        val open = here.text in NOT_PAST && after !in HAPPENED
        return isTied(word) || (open && (here.sentence in asking || here.sentence in byCard))
    }

    // `OTP for purchase of`: the code word stands first, and `for`, `to` or `of` ties the payment to it.
    private fun isTied(word: Match): Boolean {
        val code = firstCodeEnds[text.words[word.first].sentence]
        if (code == null || text.words[word.first].text !in PAYMENT_NOUNS) return false
        return (maxOf(code + 1, word.first - TIE_REACH) until word.first).any { text.words[it].text in TIES }
    }

    private fun sentencesOf(test: (String) -> Boolean): Set<Int> =
        text.words
            .filter { test(it.text) }
            .map { it.sentence }
            .toSet()
}

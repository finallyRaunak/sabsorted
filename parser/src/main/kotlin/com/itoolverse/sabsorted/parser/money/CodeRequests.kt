// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.otp.CodeWords
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText

// `OTP for purchase of Rs 500`: the code is asked for, and the money has not moved (RULE-27).

// The names of a payment. A past form, such as `debited`, tells of one that was made.
private val PAYMENT_NOUNS =
    setOf("purchase", "txn", "transaction", "trxn", "withdrawal", "wdl", "transfer", "payment", "debit", "credit")
private val TIES = setOf("for", "to", "of")
private const val TIE_REACH = 3

internal class CodeRequests(
    private val text: MessageText,
) {
    private val codeWords = CodeWords(text).unwarned

    /** Whether the movement [word] names a payment that a code earlier in its sentence is for. */
    fun isAsked(word: Match): Boolean {
        if (text.words[word.first].text !in PAYMENT_NOUNS) return false
        val sentence = text.words[word.first].sentence
        return codeWords.any { code ->
            text.words[code.match.first].sentence == sentence &&
                (maxOf(code.match.last + 1, word.first - TIE_REACH) until word.first).any {
                    text.words[it].text in TIES
                }
        }
    }
}

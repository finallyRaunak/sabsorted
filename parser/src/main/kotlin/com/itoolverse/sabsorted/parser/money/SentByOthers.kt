// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// `Imran ne ... bheje`: someone else sent it. `aap ne bheje` is the reader's own.

private val SENDING = Phrases("भेज{past}", "bhej{past}")
private val BY = setOf("ne", "ने")
private val READER = setOf("aap", "आप")
private val YOURS = setOf("aapke", "aapka", "आपके", "आपका", "your")
private val ACCOUNTS =
    setOf("account", "a/c", "acct", "ac", "bank", "wallet", "khata", "khate", "khaata", "khaate", "खाता", "खाते")
private const val NAME_REACH = 8

// `your bank account`: one word may stand between.
private const val OWNED_REACH = 2

internal class SentByOthers(
    private val text: MessageText,
) {
    private val words = text.words

    // The sentences that speak of the reader's own account.
    private val toReader =
        words.indices
            .filter { index -> words[index].text in YOURS && ownsAccount(index) }
            .map { words[it].sentence }
            .toSet()

    /** The way the money went for the reader; null when it went between others. */
    fun direction(candidate: Candidate): MoneyDirection? {
        val at = candidate.word.first
        return when {
            SENDING.at(text, at) == null || !isByAnother(at) -> candidate.direction
            words[at].sentence in toReader -> MoneyDirection.CREDIT
            else -> null
        }
    }

    private fun isByAnother(at: Int): Boolean =
        (at - NAME_REACH - 1 until at).any { index ->
            val word = words.getOrNull(index)
            word != null &&
                word.text in BY &&
                word.sentence == words[at].sentence &&
                words.getOrNull(index - 1)?.text !in READER
        }

    private fun ownsAccount(index: Int): Boolean =
        (index + 1..index + OWNED_REACH).any { words.getOrNull(it)?.text in ACCOUNTS }
}

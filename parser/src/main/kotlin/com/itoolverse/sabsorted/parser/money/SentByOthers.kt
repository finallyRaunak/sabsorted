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
private val YOURS = setOf("aapke", "aapka", "apke", "apka", "आपके", "आपका", "your")
private val ACCOUNTS =
    setOf("account", "a/c", "acct", "ac", "bank", "wallet") +
        setOf("khata", "khate", "khaata", "khaate", "खाता", "खाते", "अकाउंट")
private val FROM = setOf("se", "से")
private const val NAME_REACH = 8

// `your bank account`: one word may stand between.
private const val OWNED_REACH = 2

internal class SentByOthers(
    private val text: MessageText,
) {
    private val words = text.words

    // The sentences that speak of the reader's own account, and those where the money left it.
    private val toReader = HashSet<Int>()
    private val fromReader = HashSet<Int>()

    init {
        for (index in words.indices) {
            val account = if (words[index].text in YOURS) ownedAccount(index) else null
            if (account != null) {
                val left = words.getOrNull(index - 1)?.text == "from" || isLeftBy(account)
                (if (left) fromReader else toReader).add(words[index].sentence)
            }
        }
    }

    /** The way the money went for the reader; null when it went between others. */
    fun direction(candidate: Candidate): MoneyDirection? {
        val at = candidate.word.first
        return when {
            SENDING.at(text, at) == null || !isByAnother(at) -> candidate.direction
            words[at].sentence in fromReader -> MoneyDirection.DEBIT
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

    // The last account word after `your`: `your bank account`.
    private fun ownedAccount(index: Int): Int? =
        (index + OWNED_REACH downTo index + 1).firstOrNull { words.getOrNull(it)?.text in ACCOUNTS }

    // `account se`, or `account XX4821 se`.
    private fun isLeftBy(account: Int): Boolean {
        val next = words.getOrNull(account + 1)?.text.orEmpty()
        val numbered = next.startsWith("xx") || next.firstOrNull()?.isDigit() == true
        return next in FROM || (numbered && words.getOrNull(account + 2)?.text in FROM)
    }
}

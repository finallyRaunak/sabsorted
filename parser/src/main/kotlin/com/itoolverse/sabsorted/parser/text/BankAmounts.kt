// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

// Bank alerts that write no currency: the amount stands directly after a label and has its paise.

private val LABELS = setOf("dr", "cr", "wdl", "pos", "bal", "lmt", "dues", "limit", "balance")
private val SHORT_LABELS = setOf("bal", "lmt")
private const val PAISE_DIGITS = 2

// Under this, `Dr 10.30` is more likely a doctor's time than money.
private const val SMALL_PAISE = 10_000L

internal class BankAmounts(
    private val text: String,
    private val spans: List<Span>,
) {
    // The sentences that name an account by `ac`, `a/c` or a masked number. Worked out once, and only if asked for.
    private val accountSentences: Set<Int> by lazy {
        var sentence = 0
        val found = HashSet<Int>()
        for (index in spans.indices) {
            if (index > 0 && sentenceStarts(index)) sentence++
            if (namesAccount(index)) found.add(sentence)
            sentenceAt[index] = sentence
        }
        found
    }
    private val sentenceAt = IntArray(spans.size)

    /** Whether the number [written] in the word at [index] is money without a marker. */
    fun follows(
        index: Int,
        written: String,
    ): Boolean {
        val label = word(index - 1)
        if (label !in LABELS || word(index) != written || !hasPaise(written)) return false
        val allowed = if (label in SHORT_LABELS) " .:" else " :"
        val direct = (spans[index - 1].end until spans[index].start).all { text[it] in allowed }
        val paise = if (direct) NumberToken.paise(written, 1) else null
        return paise != null && (paise >= SMALL_PAISE || inAccountSentence(index))
    }

    private fun inAccountSentence(index: Int): Boolean {
        val found = accountSentences
        return sentenceAt[index] in found
    }

    private fun word(index: Int): String = spans.getOrNull(index)?.let { text.substring(it.start, it.end) }.orEmpty()

    private fun hasPaise(number: String): Boolean =
        number.length > PAISE_DIGITS + 1 && number[number.length - PAISE_DIGITS - 1] == '.'

    private fun sentenceStarts(index: Int): Boolean =
        MessageText.sentenceEnds(text, spans[index - 1].end, spans[index].start, word(index - 1))

    private fun namesAccount(index: Int): Boolean {
        val word = word(index)
        val next = word(index + 1)
        val numbered = next.firstOrNull()?.isDigit() == true
        return word == "a/c" ||
            word.startsWith("**") ||
            (word.startsWith("xx") && word.last().isDigit()) ||
            (numbered && (word == "ac" || word == "ending" || (word.length > 1 && word.all { it == 'x' })))
    }
}
